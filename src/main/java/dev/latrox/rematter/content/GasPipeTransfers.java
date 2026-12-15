package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.PipeDistribution.MAX_EXTRACT_CANDIDATES;
import static dev.latrox.rematter.content.PipeDistribution.PRIORITY_BUCKETS;
import static dev.latrox.rematter.content.PipeDistribution.enter;
import static dev.latrox.rematter.content.PipeDistribution.exit;
import static dev.latrox.rematter.content.PipeDistribution.orderSinksByDistribution;
import static dev.latrox.rematter.content.PipeDistribution.priorityBucket;
import static dev.latrox.rematter.content.PipeDistribution.routing;
import static dev.latrox.rematter.content.PipeNetwork.chunkLoaded;
import static dev.latrox.rematter.content.PipeNetwork.isExternalWriteRegionSafe;

import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.PipeNetwork.AccessContext;
import dev.latrox.rematter.content.PipeRouting.Target;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Gas movement uses substance journals and optional external chemical adapters. */
final class GasPipeTransfers {
    private GasPipeTransfers() {}

    static boolean tickGasExtract(ServerLevel level, TransportPipeBlockEntity extractor) {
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

                List<GasExternalBridge.ExtractedGas> candidates = listGasCandidates(
                        level, srcPos, srcFace, originCtx, pipeBudget, extractor.extractCandidateOffset(dir));
                if (candidates.isEmpty()) continue;

                PipeDistributionMode distMode = extractor.connectorConfig(dir).distribution();
                var search = new PipeRouting(level, extractor.getBlockPos(), dir, PipeMedium.GAS, originCtx, srcPos, srcFace);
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

                    List<Target> sinks = search.receivers(primaryId, secondaryId);
                    if (sinks.isEmpty()) continue;

                    for (var ord : orderSinksByDistribution(sinks, distMode,
                            (prio, len) -> extractor.peekRoundRobinIndex(dir, prio, len))) {
                        Target route = ord.route();
                        long routeCap = Math.min(route.rateHint(), extractor.remainingBudget(gameTick));
                        if (routeCap <= 0L) break;
                        long moved = transferGasAtomic(level, srcPos, srcFace, route, originCtx,
                                candidate.matterKey(), candidate.externalId(), routeCap, gameTick,
                                extractor, dir, route.priority(), ord.nextCursor(), ord.tierSize(), sideIdx);
                        if (moved > 0L) {
                            search.afterTransfer();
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
            exit();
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

    static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face, AccessContext originCtx,
                                      @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                      long amount, TransactionContext tx) {
        return insertGasIntoEndpoint(level, pos, face, originCtx, originCtx, matterKey, extId, amount, tx);
    }

    static long insertGasIntoEndpoint(ServerLevel level, BlockPos pos, Direction face,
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
                                          Target route, AccessContext originCtx,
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
            simInserted = insertGasIntoEndpoint(level, route.endpointPos(), route.endpointFace(), originCtx, route.lastEdgeCtx(),
                    matterKey, extId, simExtracted, sim);
        }
        if (simInserted <= 0L) return 0L;
        simInserted = Math.min(simInserted, route.remainingBudget(gameTick) / unitScale);
        if (simInserted <= 0L) return 0L;
        try (var tx = Transaction.openRoot()) {
            long extracted = extractGasFromEndpoint(level, srcPos, srcFace, originCtx, matterKey, extId, simInserted, tx);
            if (extracted <= 0L) return 0L;
            long inserted = insertGasIntoEndpoint(level, route.endpointPos(), route.endpointFace(), originCtx, route.lastEdgeCtx(),
                    matterKey, extId, extracted, tx);
            if (inserted == extracted) {
                long budgetCostU = GasExternalBridge.saturatingMultiply(inserted, unitScale);
                route.reserve(gameTick, budgetCostU, tx);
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
    static long pushGasTransactional(ServerLevel level, BlockPos hostPos, Direction enteredFace,
                                     AccessContext originCtx,
                                     @Nullable SubstanceKey matterKey, @Nullable Identifier extId,
                                     long amount, TransactionContext tx) {
        if (amount <= 0L || (matterKey == null && extId == null) || routing()) return 0L;
        if (matterKey != null && (matterKey.phase() != Phase.GAS || ReservedSubstances.reserved(matterKey))) return 0L;
        if (matterKey == null && !GasExternalBridge.isValidExternalChemical(extId)) return 0L;
        enter();
        try {
            BlockPos srcPos = hostPos.relative(enteredFace);
            Direction srcFace = enteredFace.getOpposite();
            Identifier primaryId = matterKey != null ? Identifier.tryParse(matterKey.id().toString()) : extId;
            Identifier secondaryId = (matterKey != null && extId != null) ? extId : GasExternalBridge.companionId(primaryId);
            List<Target> sinks = new PipeRouting(level, hostPos, enteredFace, PipeMedium.GAS,
                    originCtx, srcPos, srcFace).receivers(primaryId, secondaryId);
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
                Target route = ord.route();
                long cap = Math.min(remaining, route.remainingBudget(gameTick) / unitScale);
                if (cap <= 0L) continue;
                long inserted = insertGasIntoEndpoint(level, route.endpointPos(), route.endpointFace(),
                        originCtx, route.lastEdgeCtx(), matterKey, extId, cap, tx);
                if (inserted > 0L) {
                    remaining -= inserted;
                    totalMoved += inserted;
                    if (ord.tierSize() > 1) {
                        int b = priorityBucket(route.priority());
                        nextRrByPrio[b] = ord.nextCursor();
                        modRrByPrio[b] = ord.tierSize();
                    }
                    route.reserve(gameTick, GasExternalBridge.saturatingMultiply(inserted, unitScale), tx);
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
}
