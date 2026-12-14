package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Chunk-safe, security-enforcing, transactional, valve-aware BFS router for ReMatter Fluid Pipes,
 * Gas Pipes, Pipe Valves, and Fluid/Gas Level Emitters.
 * Guarantees exact conservation (zero duplication/loss), strict Fluid/Gas separation,
 * shared per-node transactional tick budgets, transactional round-robin cursors, O(N) predecessor
 * path reconstruction, and end-to-end access control across every traversed edge and endpoint.
 */
public final class PipeNetwork {
    public static final int MAX_VISITED_NODES = 1_024;
    private static final int MAX_EXTRACT_CANDIDATES = 16;
    private static final ThreadLocal<Boolean> ROUTING = ThreadLocal.withInitial(() -> false);

    private PipeNetwork() {}

    /** Security origin propagated across every conduit hop, endpoint check, and sensor query. */
    public record AccessContext(@Nullable UUID owner, SecurityMode mode) {
        public static final AccessContext ANONYMOUS_PUBLIC = new AccessContext(null, SecurityMode.PUBLIC);

        public boolean allowsTransit(ServerLevel level, @Nullable UUID nodeOwner, SecurityMode nodeMode) {
            return MachineMatterNetwork.visible(mode, nodeMode)
                    && MachineAccess.canLinkCable(level, owner, mode, nodeOwner, nodeMode);
        }

        /** Symmetric conduit-to-conduit link check (prevents PRIVATE/TRUSTED pipes routing through PUBLIC conduits). */
        public boolean allowsConduitLink(ServerLevel level, @Nullable UUID nodeOwner, SecurityMode nodeMode) {
            return mode == nodeMode && MachineAccess.canLinkCable(level, owner, mode, nodeOwner, nodeMode);
        }

        public boolean allowsEndpoint(ServerLevel level, @Nullable UUID endpointOwner, SecurityMode endpointMode) {
            return MachineMatterNetwork.visible(mode, endpointMode)
                    && MachineAccess.canConnectCableToDevice(level, owner, mode, endpointOwner, endpointMode);
        }
    }

    public record PipeFlowHop(TransportPipeBlockEntity pipe, @Nullable Direction fromDir,
                              @Nullable Direction toDir, int hopIndex) {}

    public record SinkRoute(BlockPos endpointPos, Direction endpointFace, long pathRate,
                            int priority, AccessContext lastEdgeCtx,
                            List<TransportPipeBlockEntity> pipes, List<PipeValveBlockEntity> valves,
                            List<PipeFlowHop> pipeHops) {}

    private record OrderedSink(SinkRoute route, int nextCursor, int tierSize) {}

    private static List<OrderedSink> orderSinksByDistribution(
            List<SinkRoute> sinks, PipeDistributionMode mode, java.util.function.BiFunction<Integer, Integer, Integer> cursorByPriorityAndLen) {
        if (sinks.isEmpty()) return List.of();
        var out = new ArrayList<OrderedSink>(sinks.size());
        int i = 0;
        while (i < sinks.size()) {
            int prio = sinks.get(i).priority();
            int j = i + 1;
            while (j < sinks.size() && sinks.get(j).priority() == prio) j++;
            int len = j - i;
            switch (mode) {
                case NEAREST_FIRST -> {
                    for (int k = 0; k < len; k++) {
                        out.add(new OrderedSink(sinks.get(i + k), 0, 0));
                    }
                }
                case FARTHEST_FIRST -> {
                    for (int k = len - 1; k >= 0; k--) {
                        out.add(new OrderedSink(sinks.get(i + k), 0, 0));
                    }
                }
                case ROUND_ROBIN -> {
                    int start = Math.floorMod(cursorByPriorityAndLen.apply(prio, len), len);
                    for (int k = 0; k < len; k++) {
                        int localIdx = (start + k) % len;
                        out.add(new OrderedSink(sinks.get(i + localIdx), (localIdx + 1) % len, len));
                    }
                }
            }
            i = j;
        }
        return out;
    }

    private static int priorityBucket(int priority) {
        return Math.clamp(priority, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY)
                - PipeConnectorConfig.MIN_PRIORITY;
    }

    private static final int PRIORITY_BUCKETS = PipeConnectorConfig.MAX_PRIORITY - PipeConnectorConfig.MIN_PRIORITY + 1;

    private record BfsNode(BlockPos pos, @Nullable Direction enteredFace, long minRate,
                           @Nullable TransportPipeBlockEntity pipe, @Nullable PipeValveBlockEntity valve,
                           @Nullable UUID nodeOwner, SecurityMode nodeMode,
                           @Nullable BfsNode parent) {}

    private static boolean chunkLoaded(ServerLevel level, BlockPos pos) {
        return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
    }

    /** Chunk-safe check for read-only external capability targets (guards both halves of double ChestBlocks against sync loads). */
    public static boolean isExternalBlockChunkSafe(ServerLevel level, BlockPos pos) {
        return MatterMonitorBlockEntity.isExternalTargetChunkSafe(level, pos);
    }

    /**
     * Chunk-safe write check for external Vanilla/modded containers & tanks whose {@code setChanged()} invokes
     * {@code Level.updateNeighbourForOutputSignal} up to 2 blocks out through solid conductors (including both halves of a double chest).
     */
    public static boolean isExternalWriteRegionSafe(ServerLevel level, BlockPos pos) {
        if (!isExternalBlockChunkSafe(level, pos) || !FluidPumpBlockEntity.isUpdateRegionLoaded(level, pos)) {
            return false;
        }
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && state.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                && state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE)
                != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
            BlockPos partner = pos.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(state));
            return FluidPumpBlockEntity.isUpdateRegionLoaded(level, partner);
        }
        return true;
    }

    private static @Nullable Direction directionBetween(BlockPos from, BlockPos to) {
        int dx = to.getX() - from.getX();
        int dy = to.getY() - from.getY();
        int dz = to.getZ() - from.getZ();
        if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) return null;
        if (dx > 0) return Direction.EAST;
        if (dx < 0) return Direction.WEST;
        if (dy > 0) return Direction.UP;
        if (dy < 0) return Direction.DOWN;
        return dz > 0 ? Direction.SOUTH : Direction.NORTH;
    }

    private static SinkRoute buildRoute(BlockPos endpointPos, Direction endpointFace, BfsNode tail, int priority) {
        var nodes = new ArrayList<BfsNode>();
        var pipes = new ArrayList<TransportPipeBlockEntity>();
        var valves = new ArrayList<PipeValveBlockEntity>();
        for (BfsNode cur = tail; cur != null; cur = cur.parent) {
            nodes.add(cur);
            if (cur.pipe != null) pipes.add(cur.pipe);
            if (cur.valve != null) valves.add(cur.valve);
        }
        Collections.reverse(nodes);
        Collections.reverse(pipes);
        Collections.reverse(valves);
        var pipeHops = new ArrayList<PipeFlowHop>(pipes.size());
        for (int i = 0; i < nodes.size(); i++) {
            BfsNode node = nodes.get(i);
            if (node.pipe == null) continue;
            Direction fromDir = node.enteredFace;
            if (fromDir == null && i > 0) {
                fromDir = directionBetween(node.pos, nodes.get(i - 1).pos);
            }
            Direction toDir = i + 1 < nodes.size()
                    ? directionBetween(node.pos, nodes.get(i + 1).pos)
                    : directionBetween(node.pos, endpointPos);
            if (toDir == null && i + 1 == nodes.size() && endpointFace != null) {
                toDir = endpointFace.getOpposite();
            }
            pipeHops.add(new PipeFlowHop(node.pipe, fromDir, toDir, i));
        }
        return new SinkRoute(endpointPos, endpointFace, tail.minRate, priority,
                new AccessContext(tail.nodeOwner, tail.nodeMode), List.copyOf(pipes), List.copyOf(valves),
                List.copyOf(pipeHops));
    }

    private static long routeRemainingBudget(SinkRoute route, long gameTick) {
        long cap = Long.MAX_VALUE;
        for (var p : route.pipes) {
            cap = Math.min(cap, p.remainingBudget(gameTick));
            if (cap <= 0L) return 0L;
        }
        for (var v : route.valves) {
            cap = Math.min(cap, v.remainingBudget(gameTick));
            if (cap <= 0L) return 0L;
        }
        return cap;
    }

    private static void reserveRouteBudget(SinkRoute route, long gameTick, long amount, TransactionContext tx) {
        if (amount <= 0L) return;
        for (var p : route.pipes) p.reserveBudget(gameTick, amount, tx);
        for (var v : route.valves) v.reserveBudget(gameTick, amount, tx);
    }

    /**
     * Discovers all reachable, access-permitted endpoint receivers of {@code medium} starting from {@code startPos},
     * using O(1) predecessor parent chains and reconstructing path lists only for discovered sink endpoints.
     */
    public static List<SinkRoute> findReceivers(
            ServerLevel level,
            BlockPos startPos,
            @Nullable Direction startEnteredFace,
            PipeMedium medium,
            AccessContext originCtx,
            @Nullable BlockPos excludePos,
            @Nullable Direction excludeFace,
            @Nullable Identifier primaryResourceId,
            @Nullable Identifier secondaryResourceId) {
        var routes = new ArrayList<SinkRoute>();
        if (!chunkLoaded(level, startPos)) return routes;

        long gameTick = level.getGameTime();
        var visited = new HashSet<Long>();
        var seenEndpoints = new HashSet<String>();
        var queue = new ArrayDeque<BfsNode>();

        BlockState startState = level.getBlockState(startPos);
        if (startState.getBlock() instanceof TransportPipeBlock startPipeBlock) {
            if (startPipeBlock.medium() != medium) return routes;
            if (!(level.getBlockEntity(startPos) instanceof TransportPipeBlockEntity startBe)
                    || !startBe.networkLive()) return routes;
            if (startEnteredFace != null) {
                if (startBe.sideOverride(startEnteredFace) == PipeSideOverride.DISABLED) return routes;
                if (!startBe.connectorRedstoneAllows(level, startEnteredFace)) return routes;
                if (!startBe.connectorAllowsResource(startEnteredFace, primaryResourceId, secondaryResourceId)) return routes;
            }
            if (!originCtx.allowsConduitLink(level, startBe.owner(), startBe.securityMode())) return routes;
            long budget = startBe.remainingBudget(gameTick);
            if (budget <= 0L) return routes;
            visited.add(startPos.asLong());
            queue.add(new BfsNode(startPos, startEnteredFace, budget, startBe, null,
                    startBe.owner(), startBe.securityMode(), null));
        } else if (startState.getBlock() instanceof PipeValveBlock && startEnteredFace != null) {
            if (!PipeValveBlock.connectsSide(startState, startEnteredFace)) return routes;
            if (!(level.getBlockEntity(startPos) instanceof PipeValveBlockEntity valve)
                    || !valve.networkLive() || valve.locked()) return routes;
            if (!originCtx.allowsConduitLink(level, valve.owner(), valve.securityMode())) return routes;
            Direction exitFace = startEnteredFace.getOpposite();
            if (!valve.allowsDirection(startEnteredFace, exitFace)
                    || !valve.allowsResource(medium, primaryResourceId, secondaryResourceId)) return routes;
            long budget = valve.remainingBudget(gameTick);
            if (budget <= 0L) return routes;
            visited.add(startPos.asLong());
            queue.add(new BfsNode(startPos, startEnteredFace, budget, null, valve,
                    valve.owner(), valve.securityMode(), null));
        } else {
            return routes;
        }

        // Pre-resolve composite source identity (double-chest partner & multiblock controller) to block self-loops (A02).
        BlockPos excludePartnerPos = null;
        MachineBlockEntity excludeController = null;
        if (excludePos != null && chunkLoaded(level, excludePos)) {
            BlockState srcState = level.getBlockState(excludePos);
            if (srcState.getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                    && srcState.hasProperty(net.minecraft.world.level.block.ChestBlock.TYPE)
                    && srcState.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
                excludePartnerPos = excludePos.relative(net.minecraft.world.level.block.ChestBlock.getConnectedDirection(srcState));
            } else if (srcState.getBlock() instanceof MachinePortBlock
                    && level.getBlockEntity(excludePos) instanceof MachinePortBlockEntity srcPort) {
                excludeController = excludeFace != null ? srcPort.controller(excludeFace) : srcPort.controller(null);
            }
        }

        while (!queue.isEmpty() && visited.size() < MAX_VISITED_NODES) {
            BfsNode cur = queue.poll();
            BlockState curState = level.getBlockState(cur.pos);

            // Case A: Standing on a PipeValve — exits ONLY through its opposite axial face!
            if (curState.getBlock() instanceof PipeValveBlock) {
                if (cur.enteredFace == null || cur.valve == null || !cur.valve.networkLive() || cur.valve.locked()) continue;
                AccessContext curCtx = new AccessContext(cur.nodeOwner, cur.nodeMode);
                Direction exitDir = cur.enteredFace.getOpposite();
                BlockPos nextPos = cur.pos.relative(exitDir);
                if (!chunkLoaded(level, nextPos)) continue;
                Direction faceOnNext = exitDir.getOpposite();
                BlockState nextState = level.getBlockState(nextPos);
                if (nextState.getBlock() instanceof TransportPipeBlock nextPipeBlock) {
                    if (nextPipeBlock.medium() != medium) continue;
                    if (level.getBlockEntity(nextPos) instanceof TransportPipeBlockEntity nextBe
                            && nextBe.networkLive()
                            && nextBe.sideOverride(faceOnNext) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, nextBe.owner(), nextBe.securityMode())
                            && originCtx.allowsTransit(level, nextBe.owner(), nextBe.securityMode())) {
                        long budget = nextBe.remainingBudget(gameTick);
                        if (budget > 0L && visited.add(nextPos.asLong())) {
                            queue.add(new BfsNode(nextPos, faceOnNext, Math.min(cur.minRate, budget),
                                    nextBe, null, nextBe.owner(), nextBe.securityMode(), cur));
                        }
                    }
                } else if (nextState.getBlock() instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(nextState, faceOnNext)
                            && level.getBlockEntity(nextPos) instanceof PipeValveBlockEntity nextValve
                            && nextValve.networkLive() && !nextValve.locked()
                            && curCtx.allowsConduitLink(level, nextValve.owner(), nextValve.securityMode())
                            && originCtx.allowsTransit(level, nextValve.owner(), nextValve.securityMode())
                            && nextValve.allowsDirection(faceOnNext, faceOnNext.getOpposite())
                            && nextValve.allowsResource(medium, primaryResourceId, secondaryResourceId)) {
                        long budget = nextValve.remainingBudget(gameTick);
                        if (budget > 0L && visited.add(nextPos.asLong())) {
                            queue.add(new BfsNode(nextPos, faceOnNext, Math.min(cur.minRate, budget),
                                    null, nextValve, nextValve.owner(), nextValve.securityMode(), cur));
                        }
                    }
                } else if (isReachableSinkEndpoint(level, nextPos, nextState, faceOnNext, medium, originCtx, curCtx,
                        excludePos, excludeFace, excludePartnerPos, excludeController)) {
                    String key = nextPos.asLong() + ":" + faceOnNext.ordinal();
                    if (seenEndpoints.add(key)) {
                        routes.add(buildRoute(nextPos, faceOnNext, cur, 0));
                    }
                }
                continue;
            }

            // Case B: Standing on a TransportPipeBlock — live-validate every side override and neighbor!
            if (cur.pipe == null || !cur.pipe.networkLive()
                    || !(curState.getBlock() instanceof TransportPipeBlock curPipeBlock)
                    || curPipeBlock.medium() != medium) continue;
            AccessContext curCtx = new AccessContext(cur.nodeOwner, cur.nodeMode);

            for (Direction dir : Direction.values()) {
                PipeSideOverride override = cur.pipe.sideOverride(dir);
                if (override == PipeSideOverride.DISABLED) continue;
                BlockPos nextPos = cur.pos.relative(dir);
                if (!chunkLoaded(level, nextPos)) continue;
                Direction faceOnNext = dir.getOpposite();
                BlockState nextState = level.getBlockState(nextPos);
                Block nextBlock = nextState.getBlock();

                if (nextBlock instanceof TransportPipeBlock nextPipeBlock) {
                    if (nextPipeBlock.medium() != medium) continue;
                    if (level.getBlockEntity(nextPos) instanceof TransportPipeBlockEntity nextBe
                            && nextBe.networkLive()
                            && nextBe.sideOverride(faceOnNext) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, nextBe.owner(), nextBe.securityMode())
                            && originCtx.allowsTransit(level, nextBe.owner(), nextBe.securityMode())) {
                        long budget = nextBe.remainingBudget(gameTick);
                        if (budget > 0L && visited.add(nextPos.asLong())) {
                            queue.add(new BfsNode(nextPos, faceOnNext, Math.min(cur.minRate, budget),
                                    nextBe, null, nextBe.owner(), nextBe.securityMode(), cur));
                        }
                    }
                } else if (nextBlock instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(nextState, faceOnNext)
                            && level.getBlockEntity(nextPos) instanceof PipeValveBlockEntity nextValve
                            && nextValve.networkLive() && !nextValve.locked()
                            && curCtx.allowsConduitLink(level, nextValve.owner(), nextValve.securityMode())
                            && originCtx.allowsTransit(level, nextValve.owner(), nextValve.securityMode())
                            && nextValve.allowsDirection(faceOnNext, faceOnNext.getOpposite())
                            && nextValve.allowsResource(medium, primaryResourceId, secondaryResourceId)) {
                        long budget = nextValve.remainingBudget(gameTick);
                        if (budget > 0L && visited.add(nextPos.asLong())) {
                            queue.add(new BfsNode(nextPos, faceOnNext, Math.min(cur.minRate, budget),
                                    null, nextValve, nextValve.owner(), nextValve.securityMode(), cur));
                        }
                    }
                } else if (override != PipeSideOverride.EXTRACT
                        && cur.pipe.connectorRedstoneAllows(level, dir)
                        && cur.pipe.connectorAllowsResource(dir, primaryResourceId, secondaryResourceId)
                        && isReachableSinkEndpoint(level, nextPos, nextState, faceOnNext, medium, originCtx, curCtx,
                        excludePos, excludeFace, excludePartnerPos, excludeController)) {
                    String key = nextPos.asLong() + ":" + faceOnNext.ordinal();
                    if (seenEndpoints.add(key)) {
                        routes.add(buildRoute(nextPos, faceOnNext, cur, cur.pipe.connectorConfig(dir).priority()));
                    }
                }
            }
        }
        // Stable sort by destination connector priority descending (preserving exact BFS distance order within each tier).
        routes.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
        return routes;
    }

    private static boolean isReachableSinkEndpoint(ServerLevel level, BlockPos pos, BlockState state, Direction face,
                                                   PipeMedium medium, AccessContext originCtx, AccessContext lastEdgeCtx,
                                                   @Nullable BlockPos excludePos, @Nullable Direction excludeFace,
                                                   @Nullable BlockPos excludePartnerPos,
                                                   @Nullable MachineBlockEntity excludeController) {
        if (pos.equals(excludePos) && (medium == PipeMedium.ITEM || face == excludeFace)) return false;
        if (medium == PipeMedium.ITEM && excludePartnerPos != null && pos.equals(excludePartnerPos)) return false;
        Block block = state.getBlock();
        if (state.isAir()
                || block instanceof TransportPipeBlock
                || block instanceof PipeValveBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterCableBlock
                || block instanceof MatterCableRelayBlock) {
            return false;
        }
        if (block instanceof MatterVoidBlock) {
            if (!(level.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv)) return false;
            return mv.allowsPipeInput(face, medium, originCtx) && mv.allowsPipeInput(face, medium, lastEdgeCtx);
        }
        if (block instanceof ChemicalTankBlock) {
            if (medium == PipeMedium.ITEM) return false;
            if (pos.equals(excludePos)) return false;
            if (!ChemicalTankBlock.connectsSide(state, face)) return false;
            if (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)) return false;
            return medium == PipeMedium.FLUID
                    ? tank.allowsFluidInput(face, originCtx) && tank.allowsFluidInput(face, lastEdgeCtx)
                    : tank.allowsChemicalInput(face, originCtx) && tank.allowsChemicalInput(face, lastEdgeCtx);
        }
        if (block instanceof MachineBlock) {
            if (!(level.getBlockEntity(pos) instanceof MachineBlockEntity machine)) return false;
            return switch (medium) {
                case FLUID -> machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                        && machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                        && machine.allowsPort(face, MachinePortMode.FLUID_INPUT);
                case GAS -> machine.allowsGasPipeAccess(face, originCtx.owner(), originCtx.mode())
                        && machine.allowsGasPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode());
                case ITEM -> machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                        && machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                        && machine.allowsPort(face, MachinePortMode.ITEM_INPUT);
            };
        }
        if (block instanceof MachinePortBlock) {
            if (!(level.getBlockEntity(pos) instanceof MachinePortBlockEntity port)) return false;
            var controller = port.controller(face);
            if (controller == null || !controller.automation()) return false;
            if (medium == PipeMedium.ITEM && excludeController != null && controller == excludeController) return false;
            if (!originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) return false;
            return switch (medium) {
                case FLUID -> port.mode().allows(MachinePortMode.FLUID_INPUT);
                case GAS -> port.mode().allows(MachinePortMode.CHEMICAL) && controller.chemicalAutomationAllowed();
                case ITEM -> port.mode().allows(MachinePortMode.ITEM_INPUT);
            };
        }
        if (medium == PipeMedium.ITEM && block instanceof StorageBinBlock) {
            if (!(level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)) return false;
            return bin.allowsPipeInsert(face, originCtx) && bin.allowsPipeInsert(face, lastEdgeCtx);
        }
        if (medium == PipeMedium.ITEM && block instanceof ChargingPadBlock) {
            if (!(level.getBlockEntity(pos) instanceof ChargingPadBlockEntity pad)) return false;
            return pad.allowsPipeAccess(face, originCtx) && pad.allowsPipeAccess(face, lastEdgeCtx)
                    && pad.worldPortMode(face).allows(MachinePortMode.ITEM_INPUT);
        }
        if (medium == PipeMedium.ITEM && block instanceof dev.latrox.rematter.energy.EnergyCubeBlock) {
            if (!(level.getBlockEntity(pos) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) || cube.locked()) return false;
            return originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    && lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    && cube.sidedItems(face) != null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC) {
            return false;
        }
        return switch (medium) {
            case FLUID -> isExternalWriteRegionSafe(level, pos)
                    && level.getCapability(Capabilities.Fluid.BLOCK, pos, face) != null;
            case GAS -> isExternalWriteRegionSafe(level, pos)
                    && GasExternalBridge.hasExternalEndpoint(level, pos, face);
            case ITEM -> isExternalWriteRegionSafe(level, pos)
                    && level.getCapability(Capabilities.Item.BLOCK, pos, face) != null;
        };
    }

    // -------------------------------------------------------------------------------------------------
    // Fluid Endpoint Resolution (respecting live AccessContext on ReMatter Tanks / Machines / Ports!)
    // -------------------------------------------------------------------------------------------------

    private static @Nullable ResourceHandler<FluidResource> resolveFluidSource(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof FluidPumpBlockEntity pump) {
            return pump.allowsFluidPipeOutput(face, originCtx) ? pump.pipeFluidBridge(face, originCtx) : null;
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            return tank.allowsFluidOutput(face, originCtx) ? tank.internalFluidBridge() : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.FLUID_OUTPUT)) return null;
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.FLUID_OUTPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
    }

    static @Nullable ResourceHandler<FluidResource> resolveFluidSink(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx, AccessContext lastEdgeCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MatterVoidBlockEntity mv) {
            return mv.allowsPipeInput(face, PipeMedium.FLUID, originCtx) && mv.allowsPipeInput(face, PipeMedium.FLUID, lastEdgeCtx)
                    ? mv.pipeFluidBridge(face, originCtx) : null;
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            return tank.allowsFluidInput(face, originCtx) && tank.allowsFluidInput(face, lastEdgeCtx)
                    ? tank.internalFluidBridge() : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.FLUID_INPUT)) return null;
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.FLUID_INPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC
                || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
    }

    // -------------------------------------------------------------------------------------------------
    // Active Fluid Extraction (Fluid Pipe serverTick — fair multi-candidate + shared budget!)
    // -------------------------------------------------------------------------------------------------

    private static final int MAX_SLOT_PROBES = 64;

    public static boolean tickFluidExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        if (!extractor.networkLive() || Boolean.TRUE.equals(ROUTING.get())) return false;
        ROUTING.set(true);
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
                ResourceHandler<FluidResource> source = resolveFluidSource(level, srcPos, srcFace, originCtx);
                if (source == null) continue;

                List<FluidResource> candidates = collectExtractableFluids(source, pipeBudget, extractor.extractCandidateOffset(dir));
                if (candidates.isEmpty()) {
                    if (source.size() > MAX_SLOT_PROBES) extractor.advanceExtractCandidateOffset(dir, MAX_SLOT_PROBES);
                    continue;
                }

                PipeDistributionMode distMode = extractor.connectorConfig(dir).distribution();
                boolean deliveredAny = false;
                for (FluidResource candidate : candidates) {
                    pipeBudget = extractor.remainingBudget(gameTick);
                    if (pipeBudget <= 0L) break;
                    Identifier fluidId = BuiltInRegistries.FLUID.getKey(candidate.getFluid());
                    if (!extractor.connectorAllowsResource(dir, fluidId, null)) continue;
                    List<SinkRoute> sinks = findReceivers(level, extractor.getBlockPos(), dir, PipeMedium.FLUID,
                            originCtx, srcPos, srcFace, fluidId, null);
                    if (sinks.isEmpty()) continue;

                    for (var ord : orderSinksByDistribution(sinks, distMode,
                            (prio, len) -> extractor.peekRoundRobinIndex(dir, prio, len))) {
                        SinkRoute route = ord.route();
                        long routeCap = routeRemainingBudget(route, gameTick);
                        if (routeCap <= 0L) continue;
                        ResourceHandler<FluidResource> sink = resolveFluidSink(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx);
                        if (sink == null) continue;
                        int cap = (int) Math.min(Integer.MAX_VALUE, routeCap);
                        int moved = transferFluidAtomic(source, sink, candidate, cap, route, gameTick,
                                extractor, dir, route.priority(), ord.nextCursor(), ord.tierSize(), sideIdx, originCtx.mode() == SecurityMode.PUBLIC);
                        if (moved > 0) {
                            deliveredAny = true;
                            movedAny = true;
                        }
                    }
                    if (deliveredAny) break;
                }
                extractor.advanceExtractCandidateOffset(dir, deliveredAny ? 1 : candidates.size());
            }
            return movedAny;
        } finally {
            ROUTING.set(false);
        }
    }

    private static List<FluidResource> collectExtractableFluids(ResourceHandler<FluidResource> source, long maxBudget, int offset) {
        int slots = source.size();
        if (slots <= 0 || maxBudget <= 0L) return List.of();
        int probeAmt = (int) Math.min(Integer.MAX_VALUE, maxBudget);
        var unique = new LinkedHashSet<FluidResource>();
        int start = Math.floorMod(offset, slots);
        int limit = Math.min(slots, MAX_SLOT_PROBES);
        for (int i = 0; i < limit && unique.size() < MAX_EXTRACT_CANDIDATES; i++) {
            int slot = (start + i) % slots;
            FluidResource res = source.getResource(slot);
            if (res.isEmpty() || source.getAmountAsLong(slot) <= 0L || unique.contains(res)) continue;
            try (var sim = Transaction.openRoot()) {
                if (source.extract(res, probeAmt, sim) > 0) unique.add(res);
            }
        }
        return List.copyOf(unique);
    }

    private static int transferFluidAtomic(ResourceHandler<FluidResource> source, ResourceHandler<FluidResource> sink,
                                           FluidResource resource, int maxAmount, SinkRoute route, long gameTick,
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
        try (var tx = Transaction.openRoot()) {
            int extracted = source.extract(resource, simInserted, tx);
            if (extracted <= 0) return 0;
            int inserted = sink.insert(resource, extracted, tx);
            if (inserted == extracted) {
                reserveRouteBudget(route, gameTick, inserted, tx);
                if (sinkCount > 1) {
                    extractor.setRoundRobinNextIndex(entrySide, priority, nextRoundRobinIdx, sinkCount, tx);
                }
                extractor.setExtractSideNextIndex((servedSideIdx + 1) % Direction.values().length, tx);
                if (publicDisplay) {
                    attachFluidDisplayCommit(route.pipes, resource, tx);
                }
                tx.commit();
                return inserted;
            }
        }
        return 0;
    }

    private static void attachFluidDisplayCommit(List<TransportPipeBlockEntity> pipes, FluidResource resource, TransactionContext tx) {
        if (pipes.isEmpty() || resource.isEmpty()) return;
        var visualHook = new SnapshotJournal<Boolean>() {
            @Override protected Boolean createSnapshot() { return Boolean.FALSE; }
            @Override protected void revertToSnapshot(Boolean snapshot) {}
            @Override protected void onRootCommit(Boolean originalState) {
                for (var p : pipes) {
                    if (p.networkLive()) p.markFluidFlow(resource);
                }
            }
        };
        visualHook.updateSnapshots(tx);
    }

    // -------------------------------------------------------------------------------------------------
    // Passive Fluid Push-In (Fluid Pipe & Pipe Valve Capabilities.Fluid.BLOCK — live-validated!)
    // -------------------------------------------------------------------------------------------------

    public static ResourceHandler<FluidResource> pipeFluidPushHandler(TransportPipeBlockEntity pipe, Direction enteredFace) {
        return new PipePushFluidHandler(new WeakReference<>(pipe), enteredFace);
    }

    public static ResourceHandler<FluidResource> valveFluidHandler(PipeValveBlockEntity valve, Direction enteredFace) {
        return new ValvePushFluidHandler(new WeakReference<>(valve), enteredFace);
    }

    private static final class PipePushFluidHandler implements ResourceHandler<FluidResource> {
        private final WeakReference<TransportPipeBlockEntity> hostRef;
        private final Direction enteredFace;

        PipePushFluidHandler(WeakReference<TransportPipeBlockEntity> hostRef, Direction enteredFace) {
            this.hostRef = hostRef;
            this.enteredFace = enteredFace;
        }

        private @Nullable TransportPipeBlockEntity liveHost() {
            TransportPipeBlockEntity host = hostRef.get();
            if (host == null || !host.networkLive() || host.medium() != PipeMedium.FLUID) return null;
            if (host.securityMode() != SecurityMode.PUBLIC || host.sideOverride(enteredFace) == PipeSideOverride.DISABLED) {
                return null;
            }
            return host;
        }

        @Override public int size() { return 1; }
        @Override public FluidResource getResource(int index) { return FluidResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, FluidResource resource) {
            if (index != 0) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0L;
            return host.remainingBudget(sl.getGameTime());
        }
        @Override public boolean isValid(int index, FluidResource resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return false;
            if (!host.connectorRedstoneAllows(sl, enteredFace)) return false;
            return host.connectorAllowsResource(enteredFace, BuiltInRegistries.FLUID.getKey(resource.getFluid()), null);
        }
        @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || Boolean.TRUE.equals(ROUTING.get())) return 0;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0;
            int cap = (int) Math.min(amount, host.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return pushFluidTransactional(sl, host.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    private static final class ValvePushFluidHandler implements ResourceHandler<FluidResource> {
        private final WeakReference<PipeValveBlockEntity> hostRef;
        private final Direction enteredFace;

        ValvePushFluidHandler(WeakReference<PipeValveBlockEntity> hostRef, Direction enteredFace) {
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
        @Override public FluidResource getResource(int index) { return FluidResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, FluidResource resource) {
            if (index != 0) return 0L;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())
                    || !(valve.getLevel() instanceof ServerLevel sl)) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            long rem = valve.remainingBudget(sl.getGameTime());
            return Math.min(rem, PipeValveBlockEntity.MAX_RATE_LIMIT);
        }
        @Override public boolean isValid(int index, FluidResource resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return false;
            Identifier id = BuiltInRegistries.FLUID.getKey(resource.getFluid());
            return valve.allowsResource(PipeMedium.FLUID, id, null);
        }
        @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || Boolean.TRUE.equals(ROUTING.get())) return 0;
            var valve = liveValve();
            if (valve == null || !(valve.getLevel() instanceof ServerLevel sl)) return 0;
            if (!valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return 0;
            int cap = (int) Math.min(amount, valve.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return pushFluidTransactional(sl, valve.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    /** Push fluid starting at either a Fluid Pipe or a Pipe Valve cleanly inside {@code tx}. */
    public static int pushFluidTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                             AccessContext originCtx, FluidResource resource, int amount,
                                             TransactionContext tx) {
        if (amount <= 0 || resource.isEmpty() || Boolean.TRUE.equals(ROUTING.get())) return 0;
        ROUTING.set(true);
        try {
            BlockPos srcPos = hostPos.relative(enteredFace);
            Direction srcFace = enteredFace.getOpposite();
            Identifier fluidId = BuiltInRegistries.FLUID.getKey(resource.getFluid());
            List<SinkRoute> sinks = findReceivers(level, hostPos, enteredFace, PipeMedium.FLUID,
                    originCtx, srcPos, srcFace, fluidId, null);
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
                SinkRoute route = ord.route();
                long routeBudget = routeRemainingBudget(route, gameTick);
                int cap = (int) Math.min(remaining, routeBudget);
                if (cap <= 0) continue;
                ResourceHandler<FluidResource> sink = resolveFluidSink(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx);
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
                    reserveRouteBudget(route, gameTick, inserted, tx);
                    if (originCtx.mode() == SecurityMode.PUBLIC) {
                        attachFluidDisplayCommit(route.pipes, resource, tx);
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
            ROUTING.set(false);
        }
    }

    // -------------------------------------------------------------------------------------------------
    // Item Endpoint Resolution, Active Extraction & Passive Push-In (PipeMedium.ITEM — transactional!)
    // -------------------------------------------------------------------------------------------------

    private static @Nullable ResourceHandler<ItemResource> resolveItemSource(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock
                || state.getBlock() instanceof ChemicalTankBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof StorageBinBlockEntity bin) {
            return bin.allowsPipeExtract(face, originCtx) ? bin.pipeItemBridge(face) : null;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            return pad.allowsPipeAccess(face, originCtx) && pad.worldPortMode(face).allows(MachinePortMode.ITEM_OUTPUT)
                    ? pad.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.ITEM_OUTPUT)) return null;
            return machine.sidedItems(face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.ITEM_OUTPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Item.BLOCK, pos, face);
        }
        if (be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked() || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return null;
            return cube.sidedItems(face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Item.BLOCK, pos, face);
    }

    static @Nullable ResourceHandler<ItemResource> resolveItemSink(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx, AccessContext lastEdgeCtx) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof TransportPipeBlock || state.getBlock() instanceof PipeValveBlock
                || state.getBlock() instanceof ChemicalTankBlock) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof StorageBinBlockEntity bin) {
            return bin.allowsPipeInsert(face, originCtx) && bin.allowsPipeInsert(face, lastEdgeCtx)
                    ? bin.pipeItemBridge(face) : null;
        }
        if (be instanceof MatterVoidBlockEntity mv) {
            return mv.allowsPipeInput(face, PipeMedium.ITEM, originCtx) && mv.allowsPipeInput(face, PipeMedium.ITEM, lastEdgeCtx)
                    ? mv.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            return pad.allowsPipeAccess(face, originCtx) && pad.allowsPipeAccess(face, lastEdgeCtx)
                    && pad.worldPortMode(face).allows(MachinePortMode.ITEM_INPUT)
                    ? pad.pipeItemBridge(face, originCtx) : null;
        }
        if (be instanceof MachineBlockEntity machine) {
            if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())
                    || !machine.allowsPort(face, MachinePortMode.ITEM_INPUT)) return null;
            return machine.sidedItems(face);
        }
        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation() || !port.mode().allows(MachinePortMode.ITEM_INPUT)
                    || !originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return null;
            }
            return level.getCapability(Capabilities.Item.BLOCK, pos, face);
        }
        if (be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked()
                    || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return null;
            return cube.sidedItems(face);
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC
                || !isExternalWriteRegionSafe(level, pos)) return null;
        return level.getCapability(Capabilities.Item.BLOCK, pos, face);
    }

    public static boolean tickItemExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        if (!extractor.networkLive() || Boolean.TRUE.equals(ROUTING.get())) return false;
        ROUTING.set(true);
        boolean movedAny = false;
        try {
            long gameTick = level.getGameTime();
            if (extractor.remainingBudget(gameTick) <= 0L) return false;
            AccessContext originCtx = new AccessContext(extractor.owner(), extractor.securityMode());
            Direction[] dirs = Direction.values();
            int sideStart = extractor.peekExtractSideIndex();

            for (int dStep = 0; dStep < dirs.length; dStep++) {
                int sideIdx = (sideStart + dStep) % dirs.length;
                Direction dir = dirs[sideIdx];
                long pipeBudget = extractor.remainingBudget(gameTick);
                if (pipeBudget <= 0L) break;
                if (extractor.sideOverride(dir) != PipeSideOverride.EXTRACT) continue;
                if (!extractor.connectorRedstoneAllows(level, dir)) continue;
                BlockPos srcPos = extractor.getBlockPos().relative(dir);
                if (!chunkLoaded(level, srcPos)) continue;
                Direction srcFace = dir.getOpposite();
                ResourceHandler<ItemResource> source = resolveItemSource(level, srcPos, srcFace, originCtx);
                if (source == null) continue;

                List<ItemResource> candidates = collectExtractableItems(source, pipeBudget, extractor.extractCandidateOffset(dir));
                if (candidates.isEmpty()) {
                    if (source.size() > MAX_SLOT_PROBES) extractor.advanceExtractCandidateOffset(dir, MAX_SLOT_PROBES);
                    continue;
                }

                PipeDistributionMode distMode = extractor.connectorConfig(dir).distribution();
                boolean deliveredAny = false;
                for (ItemResource candidate : candidates) {
                    pipeBudget = extractor.remainingBudget(gameTick);
                    if (pipeBudget <= 0L) break;
                    Identifier itemId = BuiltInRegistries.ITEM.getKey(candidate.getItem());
                    if (!extractor.connectorAllowsResource(dir, itemId, null)) continue;
                    List<SinkRoute> sinks = findReceivers(level, extractor.getBlockPos(), dir, PipeMedium.ITEM,
                            originCtx, srcPos, srcFace, itemId, null);
                    if (sinks.isEmpty()) continue;

                    for (var ord : orderSinksByDistribution(sinks, distMode,
                            (prio, len) -> extractor.peekRoundRobinIndex(dir, prio, len))) {
                        SinkRoute route = ord.route();
                        long routeCap = routeRemainingBudget(route, gameTick);
                        if (routeCap <= 0L) continue;
                        ResourceHandler<ItemResource> sink = resolveItemSink(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx);
                        if (sink == null) continue;
                        int cap = (int) Math.min(Integer.MAX_VALUE, routeCap);
                        int moved = transferItemAtomic(source, sink, candidate, cap, route, gameTick,
                                extractor, originCtx.mode(), dir, route.priority(), ord.tierSize(), ord.nextCursor(), sideIdx);
                        if (moved > 0) {
                            deliveredAny = true;
                            movedAny = true;
                        }
                    }
                }
                extractor.advanceExtractCandidateOffset(dir, deliveredAny ? 1 : candidates.size());
            }
            return movedAny;
        } finally {
            ROUTING.set(false);
        }
    }

    private static List<ItemResource> collectExtractableItems(ResourceHandler<ItemResource> source, long maxBudget, int offset) {
        int slots = source.size();
        if (slots <= 0 || maxBudget <= 0L) return List.of();
        int probeAmt = (int) Math.min(Integer.MAX_VALUE, maxBudget);
        var unique = new LinkedHashSet<ItemResource>();
        int start = Math.floorMod(offset, slots);
        int limit = Math.min(slots, MAX_SLOT_PROBES);
        for (int i = 0; i < limit && unique.size() < MAX_EXTRACT_CANDIDATES; i++) {
            int slot = (start + i) % slots;
            ItemResource res = source.getResource(slot);
            if (res.isEmpty() || source.getAmountAsLong(slot) <= 0L || unique.contains(res)) continue;
            try (var sim = Transaction.openRoot()) {
                if (source.extract(res, probeAmt, sim) > 0) unique.add(res);
            }
        }
        return List.copyOf(unique);
    }

    private static int transferItemAtomic(ResourceHandler<ItemResource> source, ResourceHandler<ItemResource> sink,
                                          ItemResource resource, int maxAmount, SinkRoute route, long gameTick,
                                          TransportPipeBlockEntity extractor, SecurityMode originMode,
                                          Direction entrySide, int priority,
                                          int sinkCount, int nextRoundRobinIdx, int servedSideIdx) {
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
        try (var tx = Transaction.openRoot()) {
            int extracted = source.extract(resource, simInserted, tx);
            if (extracted <= 0) return 0;
            int inserted = sink.insert(resource, extracted, tx);
            if (inserted == extracted) {
                reserveRouteBudget(route, gameTick, inserted, tx);
                if (sinkCount > 1) {
                    extractor.setRoundRobinNextIndex(entrySide, priority, nextRoundRobinIdx, sinkCount, tx);
                }
                extractor.setExtractSideNextIndex((servedSideIdx + 1) % Direction.values().length, tx);
                if (originMode == SecurityMode.PUBLIC) {
                    attachItemDisplayCommit(route.pipeHops, resource, tx);
                }
                tx.commit();
                return inserted;
            }
        }
        return 0;
    }

    private static void attachItemDisplayCommit(List<PipeFlowHop> pipeHops, ItemResource resource, TransactionContext tx) {
        if (pipeHops.isEmpty() || resource.isEmpty()) return;
        var visualHook = new SnapshotJournal<Boolean>() {
            @Override protected Boolean createSnapshot() { return Boolean.FALSE; }
            @Override protected void revertToSnapshot(Boolean snapshot) {}
            @Override protected void onRootCommit(Boolean originalState) {
                for (var hop : pipeHops) {
                    if (hop.pipe().networkLive()) {
                        hop.pipe().markItemFlow(resource, hop.fromDir(), hop.toDir(), hop.hopIndex());
                    }
                }
            }
        };
        visualHook.updateSnapshots(tx);
    }

    public static ResourceHandler<ItemResource> pipeItemPushHandler(TransportPipeBlockEntity pipe, Direction enteredFace) {
        return new PipePushItemHandler(new WeakReference<>(pipe), enteredFace);
    }

    public static ResourceHandler<ItemResource> valveItemHandler(PipeValveBlockEntity valve, Direction enteredFace) {
        return new ValvePushItemHandler(new WeakReference<>(valve), enteredFace);
    }

    private static final class PipePushItemHandler implements ResourceHandler<ItemResource> {
        private final WeakReference<TransportPipeBlockEntity> hostRef;
        private final Direction enteredFace;

        PipePushItemHandler(WeakReference<TransportPipeBlockEntity> hostRef, Direction enteredFace) {
            this.hostRef = hostRef;
            this.enteredFace = enteredFace;
        }

        private @Nullable TransportPipeBlockEntity liveHost() {
            TransportPipeBlockEntity host = hostRef.get();
            if (host == null || !host.networkLive() || host.medium() != PipeMedium.ITEM) return null;
            if (host.securityMode() != SecurityMode.PUBLIC || host.sideOverride(enteredFace) == PipeSideOverride.DISABLED) {
                return null;
            }
            return host;
        }

        @Override public int size() { return 1; }
        @Override public ItemResource getResource(int index) { return ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, ItemResource resource) {
            if (index != 0) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0L;
            return host.remainingBudget(sl.getGameTime());
        }
        @Override public boolean isValid(int index, ItemResource resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return false;
            if (!host.connectorRedstoneAllows(sl, enteredFace)) return false;
            return host.connectorAllowsResource(enteredFace, BuiltInRegistries.ITEM.getKey(resource.getItem()), null);
        }
        @Override public int extract(int index, ItemResource resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, ItemResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || Boolean.TRUE.equals(ROUTING.get())) return 0;
            var host = liveHost();
            if (host == null || !(host.getLevel() instanceof ServerLevel sl)) return 0;
            int cap = (int) Math.min(amount, host.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return pushItemTransactional(sl, host.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    private static final class ValvePushItemHandler implements ResourceHandler<ItemResource> {
        private final WeakReference<PipeValveBlockEntity> hostRef;
        private final Direction enteredFace;

        ValvePushItemHandler(WeakReference<PipeValveBlockEntity> hostRef, Direction enteredFace) {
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
        @Override public ItemResource getResource(int index) { return ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return 0L; }
        @Override public long getCapacityAsLong(int index, ItemResource resource) {
            if (index != 0) return 0L;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())
                    || !(valve.getLevel() instanceof ServerLevel sl)) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            long rem = valve.remainingBudget(sl.getGameTime());
            return Math.min(rem, PipeValveBlockEntity.MAX_RATE_LIMIT);
        }
        @Override public boolean isValid(int index, ItemResource resource) {
            if (index != 0 || resource.isEmpty()) return false;
            var valve = liveValve();
            if (valve == null || !valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return false;
            Identifier id = BuiltInRegistries.ITEM.getKey(resource.getItem());
            return valve.allowsResource(PipeMedium.ITEM, id, null);
        }
        @Override public int extract(int index, ItemResource resource, int amount, TransactionContext tx) { return 0; }

        @Override public int insert(int index, ItemResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || Boolean.TRUE.equals(ROUTING.get())) return 0;
            var valve = liveValve();
            if (valve == null || !(valve.getLevel() instanceof ServerLevel sl)) return 0;
            if (!valve.allowsDirection(enteredFace, enteredFace.getOpposite())) return 0;
            int cap = (int) Math.min(amount, valve.remainingBudget(sl.getGameTime()));
            if (cap <= 0) return 0;
            return pushItemTransactional(sl, valve.getBlockPos(), enteredFace,
                    AccessContext.ANONYMOUS_PUBLIC, resource, cap, tx);
        }
    }

    /** Push items starting at either an Item Pipe or a Pipe Valve cleanly inside {@code tx}. */
    public static int pushItemTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                            AccessContext originCtx, ItemResource resource, int amount,
                                            TransactionContext tx) {
        if (amount <= 0 || resource.isEmpty() || Boolean.TRUE.equals(ROUTING.get())) return 0;
        ROUTING.set(true);
        try {
            BlockPos srcPos = hostPos.relative(enteredFace);
            Direction srcFace = enteredFace.getOpposite();
            Identifier itemId = BuiltInRegistries.ITEM.getKey(resource.getItem());
            List<SinkRoute> sinks = findReceivers(level, hostPos, enteredFace, PipeMedium.ITEM,
                    originCtx, srcPos, srcFace, itemId, null);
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
                SinkRoute route = ord.route();
                long routeBudget = routeRemainingBudget(route, gameTick);
                int cap = (int) Math.min(remaining, routeBudget);
                if (cap <= 0) continue;
                ResourceHandler<ItemResource> sink = resolveItemSink(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx);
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
                    reserveRouteBudget(route, gameTick, inserted, tx);
                    if (originCtx.mode() == SecurityMode.PUBLIC) {
                        attachItemDisplayCommit(route.pipeHops, resource, tx);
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
            ROUTING.set(false);
        }
    }

    /**
     * Unified, security-preserving auto-eject helper for ReMatter item sources (Storage Bins & Machines).
     * Routes directly into matching-security Item Pipes & Pipe Valves with real {@code originCtx},
     * authorizes adjacent ReMatter endpoints explicitly, and restricts external containers strictly to PUBLIC + chunk-safe.
     */
    public static int pushItemAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                        AccessContext originCtx,
                                        ResourceHandler<ItemResource> source, int sourceSlot,
                                        ItemResource resource, int requested,
                                        @Nullable SnapshotJournal<?> commitHook) {
        return pushItemAutoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot, resource, requested, commitHook, () -> true);
    }

    public static int pushItemAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                        AccessContext originCtx,
                                        ResourceHandler<ItemResource> source, int sourceSlot,
                                        ItemResource resource, int requested,
                                        @Nullable SnapshotJournal<?> commitHook,
                                        java.util.function.BooleanSupplier sourceValid) {
        if (requested <= 0 || resource.isEmpty() || Boolean.TRUE.equals(ROUTING.get()) || !sourceValid.getAsBoolean()) return 0;
        BlockPos targetPos = sourcePos.relative(worldDir);
        if (!chunkLoaded(server, targetPos)) return 0;
        BlockEntity sourceBe = server.getBlockEntity(sourcePos);
        if (sourceBe == null || sourceBe.isRemoved()) return 0;
        Direction targetFace = worldDir.getOpposite();
        BlockState targetState = server.getBlockState(targetPos);
        BlockEntity adjBe = server.getBlockEntity(targetPos);

        // 1. Direct Item Pipe or axial Pipe Valve: strictly preserve originCtx & conduit security match!
        if (adjBe instanceof TransportPipeBlockEntity pipe) {
            if (pipe.medium() != PipeMedium.ITEM || !pipe.networkLive()
                    || pipe.sideOverride(targetFace) == PipeSideOverride.DISABLED
                    || !originCtx.allowsConduitLink(server, pipe.owner(), pipe.securityMode())) {
                return 0;
            }
            try (var tx = Transaction.openRoot()) {
                int pushed = pushItemTransactional(server, targetPos, targetFace, originCtx, resource, requested, tx);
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
                int pushed = pushItemTransactional(server, targetPos, targetFace, originCtx, resource, requested, tx);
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

        // 2. Direct ReMatter device or PUBLIC chunk-safe external container: unified sink resolution + re-check!
        ResourceHandler<ItemResource> target = resolveItemSink(server, targetPos, targetFace, originCtx, originCtx);
        if (target == null) return 0;
        int simAccepted;
        try (var sim = Transaction.openRoot()) {
            simAccepted = target.insert(resource, requested, sim);
        }
        if (simAccepted <= 0 || sourceBe.isRemoved() || server.getBlockEntity(sourcePos) != sourceBe || !sourceValid.getAsBoolean()) {
            return 0;
        }
        // Re-verify target authorization & chunk safety after simulation!
        target = resolveItemSink(server, targetPos, targetFace, originCtx, originCtx);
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
            target = resolveItemSink(server, targetPos, targetFace, originCtx, originCtx);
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

    /**
     * Unified, security-preserving auto-eject helper for ReMatter fluid sources (Fluid Pump & Machines).
     * Routes directly into matching-security Fluid Pipes & Pipe Valves with real {@code originCtx},
     * authorizes adjacent ReMatter endpoints explicitly, and restricts external targets strictly to PUBLIC.
     */
    public static int pushFluidAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                         AccessContext originCtx,
                                         ResourceHandler<FluidResource> source, int sourceSlot,
                                         FluidResource resource, int requested) {
        return pushFluidAutoEject(server, sourcePos, worldDir, originCtx, source, sourceSlot, resource, requested, () -> true);
    }

    public static int pushFluidAutoEject(ServerLevel server, BlockPos sourcePos, Direction worldDir,
                                         AccessContext originCtx,
                                         ResourceHandler<FluidResource> source, int sourceSlot,
                                         FluidResource resource, int requested,
                                         java.util.function.BooleanSupplier sourceValid) {
        if (requested <= 0 || resource.isEmpty() || Boolean.TRUE.equals(ROUTING.get()) || !sourceValid.getAsBoolean()) return 0;
        BlockPos targetPos = sourcePos.relative(worldDir);
        if (!chunkLoaded(server, targetPos)) return 0;
        BlockEntity sourceBe = server.getBlockEntity(sourcePos);
        if (sourceBe == null || sourceBe.isRemoved()) return 0;
        Direction targetFace = worldDir.getOpposite();
        BlockState targetState = server.getBlockState(targetPos);
        BlockEntity adjBe = server.getBlockEntity(targetPos);

        if (adjBe instanceof TransportPipeBlockEntity pipe) {
            if (pipe.medium() != PipeMedium.FLUID || !pipe.networkLive()
                    || pipe.sideOverride(targetFace) == PipeSideOverride.DISABLED
                    || !originCtx.allowsConduitLink(server, pipe.owner(), pipe.securityMode())) {
                return 0;
            }
            try (var tx = Transaction.openRoot()) {
                int pushed = pushFluidTransactional(server, targetPos, targetFace, originCtx, resource, requested, tx);
                if (pushed > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()
                        && source.extract(sourceSlot, resource, pushed, tx) == pushed
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()) {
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
                int pushed = pushFluidTransactional(server, targetPos, targetFace, originCtx, resource, requested, tx);
                if (pushed > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()
                        && source.extract(sourceSlot, resource, pushed, tx) == pushed
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe
                        && sourceValid.getAsBoolean()) {
                    tx.commit();
                    return pushed;
                }
            }
            return 0;
        }

        ResourceHandler<FluidResource> target = resolveFluidSink(server, targetPos, targetFace, originCtx, originCtx);
        if (target == null) return 0;
        int simAccepted;
        try (var sim = Transaction.openRoot()) {
            simAccepted = target.insert(resource, requested, sim);
        }
        if (simAccepted <= 0 || sourceBe.isRemoved() || server.getBlockEntity(sourcePos) != sourceBe || !sourceValid.getAsBoolean()) {
            return 0;
        }
        target = resolveFluidSink(server, targetPos, targetFace, originCtx, originCtx);
        if (target == null) return 0;
        int retry = 0;
        try (var tx = Transaction.openRoot()) {
            int taken = source.extract(sourceSlot, resource, simAccepted, tx);
            if (taken > 0) {
                int inserted = target.insert(resource, taken, tx);
                if (inserted == taken && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
                    tx.commit();
                    return inserted;
                }
                if (inserted > 0 && inserted < taken) retry = inserted;
            }
        }
        if (retry > 0 && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
            target = resolveFluidSink(server, targetPos, targetFace, originCtx, originCtx);
            if (target == null) return 0;
            try (var tx = Transaction.openRoot()) {
                int taken = source.extract(sourceSlot, resource, retry, tx);
                if (taken == retry && target.insert(resource, taken, tx) == taken
                        && !sourceBe.isRemoved() && server.getBlockEntity(sourcePos) == sourceBe && sourceValid.getAsBoolean()) {
                    tx.commit();
                    return taken;
                }
            }
        }
        return 0;
    }

    // -------------------------------------------------------------------------------------------------
    // Active Gas Extraction (Gas Pipe serverTick — GAS-only, shared Drive journal, fair multi-candidate!)
    // -------------------------------------------------------------------------------------------------

    public static boolean tickGasExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
        if (!extractor.networkLive() || Boolean.TRUE.equals(ROUTING.get())) return false;
        ROUTING.set(true);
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

                List<GasExternalBridge.ExtractedGas> candidates = listGasCandidates(
                        level, srcPos, srcFace, originCtx, pipeBudget, extractor.extractCandidateOffset(dir));
                if (candidates.isEmpty()) continue;

                PipeDistributionMode distMode = extractor.connectorConfig(dir).distribution();
                boolean deliveredAny = false;
                for (var candidate : candidates) {
                    pipeBudget = extractor.remainingBudget(gameTick);
                    if (pipeBudget <= 0L) break;
                    Identifier primaryId = candidate.matterKey() != null
                            ? Identifier.tryParse(candidate.matterKey().id().toString())
                            : candidate.externalId();
                    Identifier secondaryId = (candidate.matterKey() != null && candidate.externalId() != null)
                            ? candidate.externalId()
                            : GasExternalBridge.companionId(primaryId);
                    if (!extractor.connectorAllowsResource(dir, primaryId, secondaryId)) continue;

                    List<SinkRoute> sinks = findReceivers(level, extractor.getBlockPos(), dir, PipeMedium.GAS,
                            originCtx, srcPos, srcFace, primaryId, secondaryId);
                    if (sinks.isEmpty()) continue;

                    for (var ord : orderSinksByDistribution(sinks, distMode,
                            (prio, len) -> extractor.peekRoundRobinIndex(dir, prio, len))) {
                        SinkRoute route = ord.route();
                        long routeCap = routeRemainingBudget(route, gameTick);
                        if (routeCap <= 0L) continue;
                        long moved = transferGasAtomic(level, srcPos, srcFace, route, originCtx,
                                candidate.matterKey(), candidate.externalId(), routeCap, gameTick,
                                extractor, dir, route.priority(), ord.nextCursor(), ord.tierSize(), sideIdx);
                        if (moved > 0L) {
                            deliveredAny = true;
                            movedAny = true;
                        }
                    }
                    if (deliveredAny) break;
                }
                extractor.advanceExtractCandidateOffset(dir, deliveredAny ? 1 : candidates.size());
            }
            return movedAny;
        } finally {
            ROUTING.set(false);
        }
    }

    private static List<GasExternalBridge.ExtractedGas> listGasCandidates(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx, long maxAmount, int offset) {
        if (maxAmount <= 0L) return List.of();
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (!tank.allowsChemicalOutput(face, originCtx) || tank.storedAmount() <= 0L) return List.of();
            SubstanceKey sub = tank.storedSubstance();
            if (sub != null) {
                if (sub.phase() != Phase.GAS || ReservedSubstances.reserved(sub)) return List.of();
                Identifier subId = Identifier.tryParse(sub.id().toString());
                return List.of(new GasExternalBridge.ExtractedGas(sub, GasExternalBridge.companionId(subId),
                        Math.min(maxAmount, tank.storedAmount())));
            }
            Identifier extId = tank.storedExternalChemical();
            if (extId != null && GasExternalBridge.isValidExternalChemical(extId)) {
                long scale = GasExternalBridge.unitsPerExternalChemical(extId);
                long maxExtUnits = maxAmount / scale;
                if (maxExtUnits <= 0L) return List.of();
                return List.of(new GasExternalBridge.ExtractedGas(null, extId, Math.min(maxExtUnits, tank.storedAmount())));
            }
            return List.of();
        }
        MachineBlockEntity drive = resolveAccessibleGasDrive(level, pos, face, originCtx);
        if (drive != null) {
            MatterStore store = drive.matterStoreJournal().currentInventory();
            if (store == null) return List.of();
            var gasEntries = new TreeMap<String, SubstanceKey>();
            for (var entry : store.contents().entrySet()) {
                if (entry.getValue() > 0L && entry.getKey().phase() == Phase.GAS && !ReservedSubstances.reserved(entry.getKey())) {
                    gasEntries.put(entry.getKey().id().toString(), entry.getKey());
                }
            }
            if (gasEntries.isEmpty()) return List.of();
            var keys = new ArrayList<>(gasEntries.values());
            int start = Math.floorMod(offset, keys.size());
            var out = new ArrayList<GasExternalBridge.ExtractedGas>(Math.min(keys.size(), MAX_EXTRACT_CANDIDATES));
            for (int i = 0; i < keys.size() && out.size() < MAX_EXTRACT_CANDIDATES; i++) {
                SubstanceKey k = keys.get((start + i) % keys.size());
                long avail = store.amount(k);
                if (avail > 0L) {
                    Identifier subId = Identifier.tryParse(k.id().toString());
                    out.add(new GasExternalBridge.ExtractedGas(k, GasExternalBridge.companionId(subId), Math.min(maxAmount, avail)));
                }
            }
            return out;
        }
        if (be instanceof MachineBlockEntity || be instanceof MachinePortBlockEntity
                || originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) {
            return List.of();
        }
        GasExternalBridge.Adapter ext = GasExternalBridge.get();
        return ext != null ? ext.listExtractable(level, pos, face, maxAmount, offset, MAX_EXTRACT_CANDIDATES) : List.of();
    }

    private static @Nullable MachineBlockEntity resolveAccessibleGasDrive(
            ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine) {
            return machine.allowsGasPipeAccess(face, originCtx.owner(), originCtx.mode()) ? machine : null;
        }
        if (be instanceof MachinePortBlockEntity port && port.mode().allows(MachinePortMode.CHEMICAL)) {
            var controller = port.controller(face);
            if (controller != null && controller.chemicalAutomationAllowed()
                    && originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) {
                return controller;
            }
        }
        return null;
    }

    private static long extractGasFromEndpoint(ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx,
                                               @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                               long amount, TransactionContext tx) {
        if (amount <= 0L) return 0L;
        if (matterKey != null && (matterKey.phase() != Phase.GAS || ReservedSubstances.reserved(matterKey))) return 0L;
        if (matterKey == null && (extId == null || !GasExternalBridge.isValidExternalChemical(extId))) return 0L;

        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (!tank.allowsChemicalOutput(face, originCtx)) return 0L;
            if (matterKey != null) return tank.extractSubstance(matterKey, amount, tx);
            return tank.extractExternalChemical(extId, amount, tx);
        }
        MachineBlockEntity drive = resolveAccessibleGasDrive(level, pos, face, originCtx);
        if (drive != null) {
            if (matterKey == null) return 0L;
            return drive.matterStoreJournal().extract(matterKey, amount, tx);
        }
        if (be instanceof MachineBlockEntity || be instanceof MachinePortBlockEntity
                || originCtx.mode() != SecurityMode.PUBLIC || !isExternalWriteRegionSafe(level, pos)) return 0L;
        GasExternalBridge.Adapter ext = GasExternalBridge.get();
        return ext != null ? ext.extractExternal(level, pos, face, matterKey, extId, amount, tx) : 0L;
    }

    public static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx,
                                             @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                             long amount, TransactionContext tx) {
        return insertGasIntoEndpoint(level, pos, face, originCtx, originCtx, matterKey, extId, amount, tx);
    }

    public static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face,
                                             AccessContext originCtx, AccessContext lastEdgeCtx,
                                             @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                             long amount, TransactionContext tx) {
        if (amount <= 0L) return 0L;
        if (matterKey != null && (matterKey.phase() != Phase.GAS || ReservedSubstances.reserved(matterKey))) return 0L;
        if (matterKey == null && (extId == null || !GasExternalBridge.isValidExternalChemical(extId))) return 0L;

        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MatterVoidBlockEntity mv) {
            if (!mv.allowsPipeInput(face, PipeMedium.GAS, originCtx) || !mv.allowsPipeInput(face, PipeMedium.GAS, lastEdgeCtx)) return 0L;
            Identifier primaryId = matterKey != null ? Identifier.tryParse(matterKey.id().toString()) : extId;
            Identifier secondaryId = (matterKey != null && extId != null) ? extId : GasExternalBridge.companionId(primaryId);
            return mv.voidGasTransactional(face, primaryId, secondaryId, amount, tx);
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (!tank.allowsChemicalInput(face, originCtx) || !tank.allowsChemicalInput(face, lastEdgeCtx)) return 0L;
            if (matterKey != null) return tank.insertSubstance(matterKey, amount, tx);
            return tank.insertExternalChemical(extId, amount, tx);
        }
        MachineBlockEntity drive = resolveAccessibleGasDrive(level, pos, face, originCtx);
        if (drive != null) {
            if (matterKey == null || resolveAccessibleGasDrive(level, pos, face, lastEdgeCtx) != drive) return 0L;
            return drive.matterStoreJournal().insert(matterKey, amount, tx);
        }
        if (be instanceof MachineBlockEntity || be instanceof MachinePortBlockEntity
                || originCtx.mode() != SecurityMode.PUBLIC || lastEdgeCtx.mode() != SecurityMode.PUBLIC
                || !isExternalWriteRegionSafe(level, pos)) return 0L;
        GasExternalBridge.Adapter ext = GasExternalBridge.get();
        return ext != null ? ext.insertExternal(level, pos, face, matterKey, extId, amount, tx) : 0L;
    }

    private static long transferGasAtomic(ServerLevel level, BlockPos srcPos, Direction srcFace,
                                          SinkRoute route, AccessContext originCtx,
                                          @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                          long maxBudgetU, long gameTick,
                                          TransportPipeBlockEntity extractor, Direction entrySide, int priority,
                                          int nextRoundRobinIdx, int sinkCount,
                                          int servedSideIdx) {
        long unitScale = matterKey != null ? 1L : GasExternalBridge.unitsPerExternalChemical(extId);
        long maxAmount = maxBudgetU / unitScale;
        if (maxAmount <= 0L) return 0L;
        long simExtracted;
        try (var sim = Transaction.openRoot()) {
            simExtracted = extractGasFromEndpoint(level, srcPos, srcFace, originCtx, matterKey, extId, maxAmount, sim);
        }
        if (simExtracted <= 0L) return 0L;
        long simInserted;
        try (var sim = Transaction.openRoot()) {
            simInserted = insertGasIntoEndpoint(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx,
                    matterKey, extId, simExtracted, sim);
        }
        if (simInserted <= 0L) return 0L;
        try (var tx = Transaction.openRoot()) {
            long extracted = extractGasFromEndpoint(level, srcPos, srcFace, originCtx, matterKey, extId, simInserted, tx);
            if (extracted <= 0L) return 0L;
            long inserted = insertGasIntoEndpoint(level, route.endpointPos, route.endpointFace, originCtx, route.lastEdgeCtx,
                    matterKey, extId, extracted, tx);
            if (inserted == extracted) {
                long budgetCostU = GasExternalBridge.saturatingMultiply(inserted, unitScale);
                reserveRouteBudget(route, gameTick, budgetCostU, tx);
                if (sinkCount > 1) {
                    extractor.setRoundRobinNextIndex(entrySide, priority, nextRoundRobinIdx, sinkCount, tx);
                }
                extractor.setExtractSideNextIndex((servedSideIdx + 1) % Direction.values().length, tx);
                tx.commit();
                return inserted;
            }
        }
        return 0L;
    }

    /** Passive gas push-in from external Mekanism tubes/machines entering a Gas Pipe or Pipe Valve. */
    public static long pushGasTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                            AccessContext originCtx,
                                            @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                            long amount, TransactionContext tx) {
        if (amount <= 0L || (matterKey == null && extId == null) || Boolean.TRUE.equals(ROUTING.get())) return 0L;
        if (matterKey != null && (matterKey.phase() != Phase.GAS || ReservedSubstances.reserved(matterKey))) return 0L;
        if (matterKey == null && !GasExternalBridge.isValidExternalChemical(extId)) return 0L;
        ROUTING.set(true);
        try {
            BlockPos srcPos = hostPos.relative(enteredFace);
            Direction srcFace = enteredFace.getOpposite();
            Identifier primaryId = matterKey != null ? Identifier.tryParse(matterKey.id().toString()) : extId;
            Identifier secondaryId = (matterKey != null && extId != null) ? extId : GasExternalBridge.companionId(primaryId);
            List<SinkRoute> sinks = findReceivers(level, hostPos, enteredFace, PipeMedium.GAS,
                    originCtx, srcPos, srcFace, primaryId, secondaryId);
            if (sinks.isEmpty()) return 0L;

            long gameTick = level.getGameTime();
            long unitScale = matterKey != null ? 1L : GasExternalBridge.unitsPerExternalChemical(extId);
            long remaining = amount;
            long totalMoved = 0L;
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
                if (remaining <= 0L) break;
                SinkRoute route = ord.route();
                long cap = Math.min(remaining, routeRemainingBudget(route, gameTick) / unitScale);
                if (cap <= 0L) continue;
                long inserted = insertGasIntoEndpoint(level, route.endpointPos, route.endpointFace,
                        originCtx, route.lastEdgeCtx, matterKey, extId, cap, tx);
                if (inserted > 0L) {
                    remaining -= inserted;
                    totalMoved += inserted;
                    if (ord.tierSize() > 1) {
                        int b = priorityBucket(route.priority());
                        nextRrByPrio[b] = ord.nextCursor();
                        modRrByPrio[b] = ord.tierSize();
                    }
                    reserveRouteBudget(route, gameTick, GasExternalBridge.saturatingMultiply(inserted, unitScale), tx);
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
            ROUTING.set(false);
        }
    }

    // -------------------------------------------------------------------------------------------------
    // Network Aggregate Measurement (for Matter Level Emitter FLUID_LEVEL / GAS_LEVEL sensor modes!)
    //
    // Sensor traversal policy:
    //   - Traverses same-medium Transport Pipes and arbitrarily chained open Pipe Valves axially.
    //   - Sensing is read-only: open One-Way valves may be read across either axial direction
    //     (matching Matter Cable Relay telemetry), while closed, locked, or access-denied valves sever measurement.
    //   - If a specific resource filter is set on the Emitter, valves blocking that filter sever traversal.
    //   - Unloaded chunks along connected arms or exceeding MAX_VISITED_NODES mark complete=false so the
    //     Emitter fails safe instead of reporting a truncated partial sum as true zero!
    // -------------------------------------------------------------------------------------------------

    public record Measurement(boolean connected, long amount, boolean complete) {
        public boolean ready() { return connected && complete; }
    }

    private record MeasureNode(BlockPos pos, @Nullable Direction enteredFace,
                               @Nullable UUID nodeOwner, SecurityMode nodeMode) {}

    public static Measurement measureFluidFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                    AccessContext originCtx, @Nullable Identifier fluidFilter) {
        return measureFromSides(level, origin, sides, PipeMedium.FLUID, originCtx, fluidFilter);
    }

    public static Measurement measureGasFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                  AccessContext originCtx, @Nullable Identifier gasFilter) {
        return measureFromSides(level, origin, sides, PipeMedium.GAS, originCtx, gasFilter);
    }

    public static Measurement measureItemFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                   AccessContext originCtx, @Nullable Identifier itemFilter) {
        return measureFromSides(level, origin, sides, PipeMedium.ITEM, originCtx, itemFilter);
    }

    private static Measurement measureFromSides(ServerLevel level, BlockPos origin, List<Direction> sides,
                                                PipeMedium medium, AccessContext originCtx, @Nullable Identifier filter) {
        var visitedConduits = new HashSet<Long>();
        var measuredChannels = new HashSet<String>();
        var queue = new ArrayDeque<MeasureNode>();
        boolean connected = false;
        boolean complete = true;
        long total = 0L;
        Identifier companionFilter = medium == PipeMedium.GAS ? GasExternalBridge.companionId(filter) : null;

        for (Direction d : sides) {
            BlockPos adj = origin.relative(d);
            if (!chunkLoaded(level, adj)) {
                complete = false;
                continue;
            }
            BlockState adjState = level.getBlockState(adj);
            Direction faceOnAdj = d.getOpposite();
            Block adjBlock = adjState.getBlock();

            if (adjBlock instanceof TransportPipeBlock pipe && pipe.medium() == medium) {
                if (level.getBlockEntity(adj) instanceof TransportPipeBlockEntity pipeBe
                        && pipeBe.networkLive()
                        && pipeBe.sideOverride(faceOnAdj) != PipeSideOverride.DISABLED
                        && originCtx.allowsTransit(level, pipeBe.owner(), pipeBe.securityMode())) {
                    connected = true;
                    if (visitedConduits.add(adj.asLong())) {
                        queue.add(new MeasureNode(adj, faceOnAdj, pipeBe.owner(), pipeBe.securityMode()));
                    }
                }
            } else if (adjBlock instanceof PipeValveBlock) {
                if (PipeValveBlock.connectsSide(adjState, faceOnAdj)
                        && level.getBlockEntity(adj) instanceof PipeValveBlockEntity valve
                        && valve.networkLive() && !valve.locked()
                        && originCtx.allowsTransit(level, valve.owner(), valve.securityMode())
                        && valve.isOpen()
                        && (filter == null || valve.allowsResource(medium, filter, companionFilter))) {
                    connected = true;
                    if (visitedConduits.add(adj.asLong())) {
                        queue.add(new MeasureNode(adj, faceOnAdj, valve.owner(), valve.securityMode()));
                    }
                }
            } else {
                MeasureEndpoint ep = measureSingleEndpoint(level, adj, adjState, faceOnAdj, medium, originCtx, originCtx, filter, measuredChannels);
                if (ep.connectable) {
                    connected = true;
                    total = GasExternalBridge.saturatingAdd(total, ep.amount);
                }
            }
        }

        while (!queue.isEmpty()) {
            if (visitedConduits.size() >= MAX_VISITED_NODES) {
                complete = false;
                break;
            }
            MeasureNode cur = queue.poll();
            AccessContext curCtx = new AccessContext(cur.nodeOwner, cur.nodeMode);
            BlockState curState = level.getBlockState(cur.pos);

            if (curState.getBlock() instanceof PipeValveBlock) {
                if (cur.enteredFace == null) continue;
                Direction exitDir = cur.enteredFace.getOpposite();
                BlockPos nextPos = cur.pos.relative(exitDir);
                if (!chunkLoaded(level, nextPos)) {
                    complete = false;
                    continue;
                }
                Direction faceOnNext = exitDir.getOpposite();
                BlockState nextState = level.getBlockState(nextPos);
                Block nextBlock = nextState.getBlock();
                if (nextBlock instanceof TransportPipeBlock nextPipe && nextPipe.medium() == medium) {
                    if (level.getBlockEntity(nextPos) instanceof TransportPipeBlockEntity nextBe
                            && nextBe.networkLive()
                            && nextBe.sideOverride(faceOnNext) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, nextBe.owner(), nextBe.securityMode())
                            && originCtx.allowsTransit(level, nextBe.owner(), nextBe.securityMode())) {
                        if (visitedConduits.add(nextPos.asLong())) {
                            queue.add(new MeasureNode(nextPos, faceOnNext, nextBe.owner(), nextBe.securityMode()));
                        }
                    }
                } else if (nextBlock instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(nextState, faceOnNext)
                            && level.getBlockEntity(nextPos) instanceof PipeValveBlockEntity nextValve
                            && nextValve.networkLive() && !nextValve.locked()
                            && curCtx.allowsConduitLink(level, nextValve.owner(), nextValve.securityMode())
                            && originCtx.allowsTransit(level, nextValve.owner(), nextValve.securityMode())
                            && nextValve.isOpen()
                            && (filter == null || nextValve.allowsResource(medium, filter, companionFilter))) {
                        if (visitedConduits.add(nextPos.asLong())) {
                            queue.add(new MeasureNode(nextPos, faceOnNext, nextValve.owner(), nextValve.securityMode()));
                        }
                    }
                } else {
                    MeasureEndpoint ep = measureSingleEndpoint(level, nextPos, nextState, faceOnNext, medium, originCtx, curCtx, filter, measuredChannels);
                    if (ep.connectable) {
                        total = GasExternalBridge.saturatingAdd(total, ep.amount);
                    }
                }
                continue;
            }

            if (!(curState.getBlock() instanceof TransportPipeBlock curPipe) || curPipe.medium() != medium) continue;
            if (!(level.getBlockEntity(cur.pos) instanceof TransportPipeBlockEntity curBe) || !curBe.networkLive()) continue;

            for (Direction dir : Direction.values()) {
                if (curBe.sideOverride(dir) == PipeSideOverride.DISABLED) continue;
                BlockPos adj = cur.pos.relative(dir);
                if (!chunkLoaded(level, adj)) {
                    complete = false;
                    continue;
                }
                Direction faceOnAdj = dir.getOpposite();
                BlockState adjState = level.getBlockState(adj);
                Block adjBlock = adjState.getBlock();

                if (adjBlock instanceof TransportPipeBlock other && other.medium() == medium) {
                    if (level.getBlockEntity(adj) instanceof TransportPipeBlockEntity otherBe
                            && otherBe.networkLive()
                            && otherBe.sideOverride(faceOnAdj) != PipeSideOverride.DISABLED
                            && curCtx.allowsConduitLink(level, otherBe.owner(), otherBe.securityMode())
                            && originCtx.allowsTransit(level, otherBe.owner(), otherBe.securityMode())) {
                        if (visitedConduits.add(adj.asLong())) {
                            queue.add(new MeasureNode(adj, faceOnAdj, otherBe.owner(), otherBe.securityMode()));
                        }
                    }
                } else if (adjBlock instanceof PipeValveBlock) {
                    if (PipeValveBlock.connectsSide(adjState, faceOnAdj)
                            && level.getBlockEntity(adj) instanceof PipeValveBlockEntity valve
                            && valve.networkLive() && !valve.locked()
                            && curCtx.allowsConduitLink(level, valve.owner(), valve.securityMode())
                            && originCtx.allowsTransit(level, valve.owner(), valve.securityMode())
                            && valve.isOpen()
                            && (filter == null || valve.allowsResource(medium, filter, companionFilter))) {
                        if (visitedConduits.add(adj.asLong())) {
                            queue.add(new MeasureNode(adj, faceOnAdj, valve.owner(), valve.securityMode()));
                        }
                    }
                } else {
                    MeasureEndpoint ep = measureSingleEndpoint(level, adj, adjState, faceOnAdj, medium, originCtx, curCtx, filter, measuredChannels);
                    if (ep.connectable) {
                        total = GasExternalBridge.saturatingAdd(total, ep.amount);
                    }
                }
            }
        }
        return new Measurement(connected, total, complete);
    }

    private record MeasureEndpoint(boolean connectable, long amount) {
        static final MeasureEndpoint NONE = new MeasureEndpoint(false, 0L);
    }

    private static MeasureEndpoint measureSingleEndpoint(
            ServerLevel level, BlockPos pos, BlockState state, Direction face,
            PipeMedium medium, AccessContext originCtx, AccessContext lastEdgeCtx,
            @Nullable Identifier filter, Set<String> measuredChannels) {
        Block block = state.getBlock();
        if (state.isAir()
                || block instanceof TransportPipeBlock
                || block instanceof PipeValveBlock
                || block instanceof MatterLevelEmitterBlock
                || block instanceof MatterCableBlock
                || block instanceof MatterCableRelayBlock) {
            return MeasureEndpoint.NONE;
        }

        // 1. Pressurized Tank
        if (block instanceof MatterVoidBlock) {
            return MeasureEndpoint.NONE;
        }
        if (block instanceof ChemicalTankBlock) {
            if (medium == PipeMedium.ITEM) return MeasureEndpoint.NONE;
            if (!ChemicalTankBlock.connectsSide(state, face)) return MeasureEndpoint.NONE;
            if (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)) return MeasureEndpoint.NONE;
            boolean ok = medium == PipeMedium.FLUID
                    ? tank.allowsFluidSide(face, originCtx) && tank.allowsFluidSide(face, lastEdgeCtx)
                    : tank.allowsChemicalSide(face, originCtx) && tank.allowsChemicalSide(face, lastEdgeCtx);
            if (!ok) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            if (medium == PipeMedium.FLUID) {
                var bridge = tank.internalFluidBridge();
                FluidResource res = bridge.getResource(0);
                if (res.isEmpty()) return new MeasureEndpoint(true, 0L);
                if (filter != null && !filter.equals(BuiltInRegistries.FLUID.getKey(res.getFluid()))) {
                    return new MeasureEndpoint(true, 0L);
                }
                return new MeasureEndpoint(true, Math.max(0L, bridge.getAmountAsLong(0)));
            }
            if (tank.storedAmount() <= 0L) return new MeasureEndpoint(true, 0L);
            SubstanceKey sub = tank.storedSubstance();
            if (sub != null) {
                if (sub.phase() != Phase.GAS || ReservedSubstances.reserved(sub)) return new MeasureEndpoint(true, 0L);
                Identifier subId = Identifier.tryParse(sub.id().toString());
                if (filter != null && !GasExternalBridge.idsEquivalent(filter, subId)) {
                    return new MeasureEndpoint(true, 0L);
                }
                return new MeasureEndpoint(true, Math.max(0L, tank.storedAmount()));
            }
            Identifier ext = tank.storedExternalChemical();
            if (ext != null && GasExternalBridge.isValidExternalChemical(ext)) {
                if (filter != null && !GasExternalBridge.idsEquivalent(filter, ext)) {
                    return new MeasureEndpoint(true, 0L);
                }
                long scale = GasExternalBridge.unitsPerExternalChemical(ext);
                return new MeasureEndpoint(true, GasExternalBridge.saturatingMultiply(Math.max(0L, tank.storedAmount()), scale));
            }
            return new MeasureEndpoint(true, 0L);
        }

        // 2. ReMatter Machine / Machine Port / Energy Cube (deduplicated by physical controller + medium!)
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine) {
            if (medium == PipeMedium.FLUID) {
                if (!machine.allowsFluidPipeAccess(face, originCtx.owner(), originCtx.mode())
                        || !machine.allowsFluidPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
                String key = "machine:" + machine.getBlockPos().asLong() + ":fluid";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureFluidHandler(machine.fluidTank(), filter));
            }
            if (medium == PipeMedium.ITEM) {
                if (!machine.allowsItemPipeAccess(face, originCtx.owner(), originCtx.mode())
                        || !machine.allowsItemPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
                var items = machine.sidedItems(face);
                if (items == null) return MeasureEndpoint.NONE;
                String key = "machine:" + machine.getBlockPos().asLong() + ":item";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureItemHandler(items, filter));
            }
            if (!machine.allowsGasPipeAccess(face, originCtx.owner(), originCtx.mode())
                    || !machine.allowsGasPipeAccess(face, lastEdgeCtx.owner(), lastEdgeCtx.mode())) return MeasureEndpoint.NONE;
            String key = "machine:" + machine.getBlockPos().asLong() + ":gas";
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureDriveGas(machine, filter));
        }

        if (be instanceof MachinePortBlockEntity port) {
            var controller = port.controller(face);
            if (controller == null || !controller.automation()) return MeasureEndpoint.NONE;
            if (!originCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, controller.networkOwner(), controller.securityMode())) return MeasureEndpoint.NONE;
            if (medium == PipeMedium.FLUID) {
                if ((!port.mode().allows(MachinePortMode.FLUID_INPUT) && !port.mode().allows(MachinePortMode.FLUID_OUTPUT))
                        || (!controller.kind().decomposition() && !controller.kind().synthesis())) {
                    return MeasureEndpoint.NONE;
                }
                String key = "machine:" + controller.getBlockPos().asLong() + ":fluid";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureFluidHandler(controller.fluidTank(), filter));
            }
            if (medium == PipeMedium.ITEM) {
                if (!port.mode().allows(MachinePortMode.ITEM_INPUT) && !port.mode().allows(MachinePortMode.ITEM_OUTPUT)) {
                    return MeasureEndpoint.NONE;
                }
                ResourceHandler<ItemResource> cap = level.getCapability(Capabilities.Item.BLOCK, pos, face);
                if (cap == null) return MeasureEndpoint.NONE;
                String key = "machine:" + controller.getBlockPos().asLong() + ":item";
                if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
                return new MeasureEndpoint(true, measureItemHandler(cap, filter));
            }
            if (!port.mode().allows(MachinePortMode.CHEMICAL) || !controller.chemicalAutomationAllowed()) {
                return MeasureEndpoint.NONE;
            }
            String key = "machine:" + controller.getBlockPos().asLong() + ":gas";
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureDriveGas(controller, filter));
        }

        if (medium == PipeMedium.ITEM && be instanceof StorageBinBlockEntity bin) {
            if (!bin.allowsPipeAccess(face, originCtx) || !bin.allowsPipeAccess(face, lastEdgeCtx)) {
                return MeasureEndpoint.NONE;
            }
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            if (bin.storedItem().isEmpty() || bin.storedCount() <= 0) return new MeasureEndpoint(true, 0L);
            if (filter != null && !filter.equals(BuiltInRegistries.ITEM.getKey(bin.storedItem().getItem()))) {
                return new MeasureEndpoint(true, 0L);
            }
            return new MeasureEndpoint(true, bin.storedCount());
        }
        if (medium == PipeMedium.ITEM && be instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
            if (cube.locked()
                    || !originCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())
                    || !lastEdgeCtx.allowsEndpoint(level, cube.owner(), cube.securityMode())) return MeasureEndpoint.NONE;
            var items = cube.sidedItems(face);
            if (items == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureItemHandler(items, filter));
        }

        // 3. External Modded Fluid / Item / Mekanism Chemical Endpoint (PUBLIC conduits only!)
        if (lastEdgeCtx.mode() != SecurityMode.PUBLIC) return MeasureEndpoint.NONE;
        if (medium == PipeMedium.FLUID) {
            ResourceHandler<FluidResource> cap = level.getCapability(Capabilities.Fluid.BLOCK, pos, face);
            if (cap == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureFluidHandler(cap, filter));
        }
        if (medium == PipeMedium.ITEM) {
            if (!isExternalBlockChunkSafe(level, pos)) return MeasureEndpoint.NONE;
            ResourceHandler<ItemResource> cap = level.getCapability(Capabilities.Item.BLOCK, pos, face);
            if (cap == null) return MeasureEndpoint.NONE;
            String key = "block:" + pos.asLong();
            if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
            return new MeasureEndpoint(true, measureItemHandler(cap, filter));
        }
        if (!GasExternalBridge.hasExternalEndpoint(level, pos, face)) return MeasureEndpoint.NONE;
        String key = "block:" + pos.asLong();
        if (!measuredChannels.add(key)) return new MeasureEndpoint(true, 0L);
        GasExternalBridge.Adapter ext = GasExternalBridge.get();
        return new MeasureEndpoint(true, ext != null ? Math.max(0L, ext.measureExternalChemical(level, pos, face, filter)) : 0L);
    }

    private static long measureItemHandler(ResourceHandler<ItemResource> cap, @Nullable Identifier itemFilter) {
        long total = 0L;
        for (int i = 0; i < cap.size(); i++) {
            ItemResource res = cap.getResource(i);
            if (res.isEmpty()) continue;
            if (itemFilter != null) {
                Identifier id = BuiltInRegistries.ITEM.getKey(res.getItem());
                if (!itemFilter.equals(id)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, cap.getAmountAsLong(i));
        }
        return total;
    }

    private static long measureFluidHandler(ResourceHandler<FluidResource> cap, @Nullable Identifier fluidFilter) {
        long total = 0L;
        for (int i = 0; i < cap.size(); i++) {
            FluidResource res = cap.getResource(i);
            if (res.isEmpty()) continue;
            if (fluidFilter != null) {
                Identifier id = BuiltInRegistries.FLUID.getKey(res.getFluid());
                if (!fluidFilter.equals(id)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, cap.getAmountAsLong(i));
        }
        return total;
    }

    private static long measureDriveGas(MachineBlockEntity drive, @Nullable Identifier gasFilter) {
        MatterStore store = drive.matterStoreJournal().currentInventory();
        if (store == null) return 0L;
        long total = 0L;
        for (var entry : store.contents().entrySet()) {
            SubstanceKey key = entry.getKey();
            long amt = entry.getValue();
            if (amt <= 0L || key.phase() != Phase.GAS || ReservedSubstances.reserved(key)) continue;
            if (gasFilter != null) {
                Identifier subId = Identifier.tryParse(key.id().toString());
                if (!GasExternalBridge.idsEquivalent(gasFilter, subId)) continue;
            }
            total = GasExternalBridge.saturatingAdd(total, amt);
        }
        return total;
    }
}
