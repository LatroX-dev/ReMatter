package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.PipeDistribution.MAX_EXTRACT_CANDIDATES;
import static dev.latrox.rematter.content.PipeDistribution.PRIORITY_BUCKETS;
import static dev.latrox.rematter.content.PipeDistribution.enter;
import static dev.latrox.rematter.content.PipeDistribution.exit;
import static dev.latrox.rematter.content.PipeDistribution.orderSinksByDistribution;
import static dev.latrox.rematter.content.PipeDistribution.priorityBucket;
import static dev.latrox.rematter.content.PipeDistribution.routing;
import static dev.latrox.rematter.content.PipeNetwork.chunkLoaded;

import dev.latrox.rematter.content.PipeNetwork.AccessContext;
import dev.latrox.rematter.content.PipeRouting.Target;
import java.lang.ref.WeakReference;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.resource.Resource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * One transaction path for native item and fluid handlers. Endpoint policy, filter IDs and
 * the committed visual differ by medium. Gas uses a separate substance journal.
 */
abstract class ResourcePipeTransfers<R extends Resource> {
    private static final int MAX_SLOT_PROBES = 64;
    private final PipeMedium medium;
    private final R empty;

    ResourcePipeTransfers(PipeMedium medium, R empty) {
        this.medium = medium;
        this.empty = empty;
    }

    abstract Identifier id(R resource);
    abstract void show(Target route, R resource);
    abstract @Nullable ResourceHandler<R> resolveSource(ServerLevel level, BlockPos pos, Direction face,
                                                        AccessContext originCtx);
    abstract @Nullable ResourceHandler<R> resolveSink(ServerLevel level, BlockPos pos, Direction face,
                                                      AccessContext originCtx, AccessContext lastEdgeCtx);

    final boolean tickExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        if (!extractor.networkLive() || routing()) return false;
        enter();
        boolean movedAny = false;
        try {
            long gameTick = level.getGameTime();
            if (extractor.remainingBudget(gameTick) <= 0L) return false;
            AccessContext originCtx = new AccessContext(extractor.owner(), extractor.securityMode());

            Direction[] dirs = Direction.values();
            int sideStart = extractor.peekExtractSideIndex();
            for (int dIdx = 0; dIdx < dirs.length; dIdx++) {
                int sideIdx = (sideStart + dIdx) % dirs.length;
                Direction dir = dirs[sideIdx];
                long pipeBudget = extractor.remainingBudget(gameTick);
                if (pipeBudget <= 0L) break;
                if (extractor.sideOverride(dir) != PipeSideOverride.EXTRACT) continue;
                if (!extractor.connectorRedstoneAllows(level, dir)) continue;
                BlockPos srcPos = extractor.getBlockPos().relative(dir);
                if (!chunkLoaded(level, srcPos)) continue;
                Direction srcFace = dir.getOpposite();
                ResourceHandler<R> source = resolveSource(level, srcPos, srcFace, originCtx);
                if (source == null) continue;

                List<R> candidates = collectCandidates(source, pipeBudget, extractor.extractCandidateOffset(dir));
                if (candidates.isEmpty()) {
                    if (source.size() > MAX_SLOT_PROBES) extractor.advanceExtractCandidateOffset(dir, MAX_SLOT_PROBES);
                    continue;
                }

                PipeDistributionMode distMode = extractor.connectorConfig(dir).distribution();
                var search = new PipeRouting(level, extractor.getBlockPos(), dir, medium, originCtx, srcPos, srcFace);
                boolean deliveredAny = false;
                for (R candidate : candidates) {
                    pipeBudget = extractor.remainingBudget(gameTick);
                    if (pipeBudget <= 0L) break;
                    Identifier resourceId = id(candidate);
                    if (!extractor.connectorAllowsResource(dir, resourceId, null)) continue;
                    List<Target> sinks = search.receivers(resourceId, null);
                    if (sinks.isEmpty()) continue;

                    for (var ord : orderSinksByDistribution(sinks, distMode,
                            (prio, len) -> extractor.peekRoundRobinIndex(dir, prio, len))) {
                        Target route = ord.route();
                        long routeCap = Math.min(route.rateHint(), extractor.remainingBudget(gameTick));
                        if (routeCap <= 0L) break;
                        ResourceHandler<R> sink = resolveSink(level, route.endpointPos(), route.endpointFace(), originCtx, route.lastEdgeCtx());
                        if (sink == null) continue;
                        int cap = (int) Math.min(Integer.MAX_VALUE, routeCap);
                        int moved = transferAtomic(source, sink, candidate, cap, route, gameTick,
                                extractor, dir, route.priority(), ord.nextCursor(), ord.tierSize(), sideIdx, originCtx.mode() == SecurityMode.PUBLIC);
                        if (moved > 0) {
                            search.afterTransfer();
                            deliveredAny = true;
                            movedAny = true;
                        }
                    }
                    // A fluid pipe serves a single fluid type per side per tick.
                    // Item pipes can continue with the remaining distinct stacks.
                    if (deliveredAny && medium == PipeMedium.FLUID) break;
                }
                extractor.advanceExtractCandidateOffset(dir, deliveredAny ? 1 : candidates.size());
            }
            return movedAny;
        } finally {
            exit();
        }
    }

    private List<R> collectCandidates(ResourceHandler<R> source, long maxBudget, int offset) {
        int slots = source.size();
        if (slots <= 0 || maxBudget <= 0L) return List.of();
        int probeAmt = (int) Math.min(Integer.MAX_VALUE, maxBudget);
        var unique = new LinkedHashSet<R>();
        int start = Math.floorMod(offset, slots);
        int limit = Math.min(slots, MAX_SLOT_PROBES);
        for (int i = 0; i < limit && unique.size() < MAX_EXTRACT_CANDIDATES; i++) {
            int slot = (start + i) % slots;
            R res = source.getResource(slot);
            if (res.isEmpty() || source.getAmountAsLong(slot) <= 0L || unique.contains(res)) continue;
            try (var sim = Transaction.openRoot()) {
                if (source.extract(res, probeAmt, sim) > 0) unique.add(res);
            }
        }
        return List.copyOf(unique);
    }

    private int transferAtomic(ResourceHandler<R> source, ResourceHandler<R> sink,
                               R resource, int maxAmount, Target route, long gameTick,
                               TransportPipeBlockEntity extractor, Direction entrySide, int priority,
                               int nextRoundRobinIdx, int sinkCount,
                               int servedSideIdx, boolean publicDisplay) {
        int simExtracted;
        try (var sim = Transaction.openRoot()) {
            simExtracted = source.extract(resource, maxAmount, sim);
        }
        if (simExtracted <= 0) return 0;
        int simInserted;
        try (var sim = Transaction.openRoot()) {
            simInserted = sink.insert(resource, simExtracted, sim);
        }
        if (simInserted <= 0) return 0;
        // A full sink needs no path walk. Recheck the shared path after every successful probe.
        simInserted = (int) Math.min(simInserted, route.remainingBudget(gameTick));
        if (simInserted <= 0) return 0;
        try (var tx = Transaction.openRoot()) {
            int extracted = source.extract(resource, simInserted, tx);
            if (extracted <= 0) return 0;
            int inserted = sink.insert(resource, extracted, tx);
            if (inserted == extracted) {
                route.reserve(gameTick, inserted, tx);
                if (sinkCount > 1) {
                    extractor.setRoundRobinNextIndex(entrySide, priority, nextRoundRobinIdx, sinkCount, tx);
                }
                extractor.setExtractSideNextIndex((servedSideIdx + 1) % Direction.values().length, tx);
                if (publicDisplay) {
                    attachDisplayCommit(route, resource, tx);
                }
                tx.commit();
                return inserted;
            }
        }
        return 0;
    }

    private void attachDisplayCommit(Target route, R resource, TransactionContext tx) {
        if (resource.isEmpty()) return;
        var visualHook = new SnapshotJournal<Boolean>() {
            @Override protected Boolean createSnapshot() { return Boolean.FALSE; }
            @Override protected void revertToSnapshot(Boolean snapshot) {}
            @Override protected void onRootCommit(Boolean originalState) {
                show(route, resource);
            }
        };
        visualHook.updateSnapshots(tx);
    }

    final ResourceHandler<R> pipeHandler(TransportPipeBlockEntity pipe, Direction enteredFace) {
        return new PipePushHandler(new WeakReference<>(pipe), enteredFace);
    }

    final ResourceHandler<R> valveHandler(PipeValveBlockEntity valve, Direction enteredFace) {
        return new ValvePushHandler(new WeakReference<>(valve), enteredFace);
    }

    private final class PipePushHandler implements ResourceHandler<R> {
        private final WeakReference<TransportPipeBlockEntity> hostRef;
        private final Direction enteredFace;

        PipePushHandler(WeakReference<TransportPipeBlockEntity> hostRef, Direction enteredFace) {
            this.hostRef = hostRef;
            this.enteredFace = enteredFace;
        }

        private @Nullable TransportPipeBlockEntity liveHost() {
            TransportPipeBlockEntity host = hostRef.get();
            if (host == null || !host.networkLive() || host.medium() != medium) return null;
            if (host.securityMode() != SecurityMode.PUBLIC || host.sideOverride(enteredFace) == PipeSideOverride.DISABLED) {
                return null;
            }
            return host;
        }

        @Override public int size() { return 1; }
        @Override public R getResource(int index) { return empty; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, R resource) {
            if (index != 0) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0L;
            return host.remainingBudget(sl.getGameTime());
        }
        @Override public boolean isValid(int index, R resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return false;
            if (!host.connectorRedstoneAllows(sl, enteredFace)) return false;
            return host.connectorAllowsResource(enteredFace, id(resource), null);
        }
        @Override public int extract(int index, R resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, R resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || routing()) return 0;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0;
            int cap = (int) Math.min(amount, host.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return push(sl, host.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    private final class ValvePushHandler implements ResourceHandler<R> {
        private final WeakReference<PipeValveBlockEntity> hostRef;
        private final Direction enteredFace;

        ValvePushHandler(WeakReference<PipeValveBlockEntity> hostRef, Direction enteredFace) {
            this.hostRef = hostRef;
            this.enteredFace = enteredFace;
        }

        private @Nullable PipeValveBlockEntity liveValve() {
            PipeValveBlockEntity valve = hostRef.get();
            if (valve == null || !valve.networkLive() || valve.locked() || valve.securityMode() != SecurityMode.PUBLIC) {
                return null;
            }
            if (!PipeValveBlock.connectsSide(valve.getBlockState(), enteredFace)) return null;
            return valve;
        }

        @Override public int size() { return 1; }
        @Override public R getResource(int index) { return empty; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, R resource) {
            if (index != 0) return 0L;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())
                    || !(valve.getLevel() instanceof ServerLevel sl)) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            long rem = valve.remainingBudget(sl.getGameTime());
            return Math.min(rem, PipeValveBlockEntity.MAX_RATE_LIMIT);
        }
        @Override public boolean isValid(int index, R resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return false;
            return valve.allowsResource(medium, id(resource), null);
        }
        @Override public int extract(int index, R resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, R resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || routing()) return 0;
            var valve = liveValve();
            if (valve == null || !(valve.getLevel() instanceof ServerLevel sl)) return 0;
            if (!valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return 0;
            int cap = (int) Math.min(amount, valve.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return push(sl, valve.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    /** Push from a pipe or valve inside {@code tx}. */
    final int push(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                   AccessContext originCtx, R resource, int amount,
                   TransactionContext tx) {
        if (amount <= 0 || resource.isEmpty() || routing()) return 0;
        enter();
        try {
            BlockPos srcPos = hostPos.relative(enteredFace);
            Direction srcFace = enteredFace.getOpposite();
            Identifier resourceId = id(resource);
            List<Target> sinks = new PipeRouting(level, hostPos, enteredFace, medium,
                    originCtx, srcPos, srcFace).receivers(resourceId, null);
            if (sinks.isEmpty()) return 0;

            long gameTick = level.getGameTime();
            int remaining = amount;
            int totalMoved = 0;
            BlockEntity hostBe = level.getBlockEntity(hostPos);
            TransportPipeBlockEntity startPipe = hostBe instanceof TransportPipeBlockEntity p ? p : null;
            PipeValveBlockEntity startValve = hostBe instanceof PipeValveBlockEntity v ? v : null;
            PipeDistributionMode distMode = startPipe != null && enteredFace != null
                    ? startPipe.connectorConfig(enteredFace).distribution() : PipeDistributionMode.ROUND_ROBIN;
            int[] nextRrByPrio = new int[PRIORITY_BUCKETS];
            int[] modRrByPrio = new int[PRIORITY_BUCKETS];
            java.util.Arrays.fill(nextRrByPrio, -1);

            for (var ord : orderSinksByDistribution(sinks, distMode,
                    (prio, len) -> startPipe != null ? startPipe.peekRoundRobinIndex(enteredFace, prio, len)
                            : (startValve != null ? startValve.peekRoundRobinIndex(enteredFace, prio, len) : 0))) {
                if (remaining <= 0) break;
                Target route = ord.route();
                long routeBudget = route.remainingBudget(gameTick);
                int cap = (int) Math.min(remaining, routeBudget);
                if (cap <= 0) continue;
                ResourceHandler<R> sink = resolveSink(level, route.endpointPos(), route.endpointFace(), originCtx, route.lastEdgeCtx());
                if (sink == null) continue;
                int inserted = sink.insert(resource, cap, tx);
                if (inserted > 0) {
                    remaining -= inserted;
                    totalMoved += inserted;
                    if (ord.tierSize() > 1) {
                        int b = priorityBucket(route.priority());
                        nextRrByPrio[b] = ord.nextCursor();
                        modRrByPrio[b] = ord.tierSize();
                    }
                    route.reserve(gameTick, inserted, tx);
                    if (originCtx.mode() == SecurityMode.PUBLIC) {
                        attachDisplayCommit(route, resource, tx);
                    }
                }
            }
            for (int b = 0; b < PRIORITY_BUCKETS; b++) {
                if (nextRrByPrio[b] >= 0 && modRrByPrio[b] > 1) {
                    int prio = PipeConnectorConfig.MIN_PRIORITY + b;
                    if (startPipe != null) startPipe.setRoundRobinNextIndex(enteredFace, prio, nextRrByPrio[b], modRrByPrio[b], tx);
                    else if (startValve != null) startValve.setRoundRobinNextIndex(enteredFace, prio, nextRrByPrio[b], modRrByPrio[b], tx);
                }
            }
            return totalMoved;
        } finally {
            exit();
        }
    }

    final int autoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                        AccessContext originCtx,
                        ResourceHandler<R> source, int sourceSlot,
                        R resource, int requested,
                        @Nullable SnapshotJournal<?> commitHook,
                        java.util.function.BooleanSupplier sourceValid) {
        if (requested <= 0 || resource.isEmpty() || routing() || !sourceValid.getAsBoolean()) return 0;
        BlockPos targetPos = sourcePos.relative(worldDir);
        if (!chunkLoaded(server, targetPos)) return 0;
        BlockEntity sourceBe = server.getBlockEntity(sourcePos);
        if (sourceBe == null || sourceBe.isRemoved()) return 0;
        Direction targetFace = worldDir.getOpposite();
        BlockState targetState = server.getBlockState(targetPos);
        BlockEntity adjBe = server.getBlockEntity(targetPos);

        // Preserve the source security context on both pipes and valves.
        if (adjBe instanceof TransportPipeBlockEntity pipe) {
            if (pipe.medium() != medium || !pipe.networkLive()
                    || pipe.sideOverride(targetFace) == PipeSideOverride.DISABLED
                    || !originCtx.allowsConduitLink(server, pipe.owner(), pipe.securityMode())) {
                return 0;
            }
            try (var tx = Transaction.openRoot()) {
                int pushed = push(server, targetPos, targetFace, originCtx, resource, requested, tx);
                if (pushed > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()
                        && source.extract(sourceSlot, resource, pushed, tx) == pushed
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()) {
                    if (commitHook != null) commitHook.updateSnapshots(tx);
                    tx.commit();
                    return pushed;
                }
            }
            return 0;
        }
        if (adjBe instanceof PipeValveBlockEntity valve) {
            if (!PipeValveBlock.connectsSide(targetState, targetFace) || !valve.networkLive() || valve.locked()
                    || !originCtx.allowsConduitLink(server, valve.owner(), valve.securityMode())) {
                return 0;
            }
            try (var tx = Transaction.openRoot()) {
                int pushed = push(server, targetPos, targetFace, originCtx, resource, requested, tx);
                if (pushed > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()
                        && source.extract(sourceSlot, resource, pushed, tx) == pushed
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()) {
                    if (commitHook != null) commitHook.updateSnapshots(tx);
                    tx.commit();
                    return pushed;
                }
            }
            return 0;
        }

        // Check direct endpoints again after simulation.
        ResourceHandler<R> target = resolveSink(server, targetPos, targetFace, originCtx, originCtx);
        if (target == null) return 0;
        int simAccepted;
        try (var sim = Transaction.openRoot()) {
            simAccepted = target.insert(resource, requested, sim);
        }
        if (simAccepted <= 0 || sourceBe.isRemoved() || server.getBlockEntity(sourcePos) != sourceBe || !sourceValid.getAsBoolean()) {
            return 0;
        }
        target = resolveSink(server, targetPos, targetFace, originCtx, originCtx);
        if (target == null) return 0;
        int retry = 0;
        try (var tx = Transaction.openRoot()) {
            int taken = source.extract(sourceSlot, resource, simAccepted, tx);
            if (taken > 0) {
                int inserted = target.insert(resource, taken, tx);
                if (inserted == taken && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
                    if (commitHook != null) commitHook.updateSnapshots(tx);
                    tx.commit();
                    return inserted;
                }
                if (inserted > 0 && inserted < taken) retry = inserted;
            }
        }
        if (retry > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
            target = resolveSink(server, targetPos, targetFace, originCtx, originCtx);
            if (target == null) return 0;
            try (var tx = Transaction.openRoot()) {
                int taken = source.extract(sourceSlot, resource, retry, tx);
                if (taken == retry && target.insert(resource, taken, tx) == taken
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
                    if (commitHook != null) commitHook.updateSnapshots(tx);
                    tx.commit();
                    return taken;
                }
            }
        }
        return 0;
    }
}
