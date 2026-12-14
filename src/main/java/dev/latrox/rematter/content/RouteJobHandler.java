package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.RouteJobPayload;
import dev.latrox.rematter.research.ResearchData;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/**
 * Server-authoritative dispatcher for Route Finder actions:
 * starts verified multi-step Terminal jobs, or atomically moves clean raw/natural feedstocks
 * from the player's inventory into connected Decomposer input slot(s) and queues the downstream job.
 */
public final class RouteJobHandler {
    private RouteJobHandler() {}

    private record ResolvedAnchor(
            ServerLevel level,
            BlockPos anchorPos,
            UUID owner,
            MachineMatterNetwork network) {}

    private record FeedRequest(Item item, int batchSize, int exactItems) {}

    private record ValidFeed(String itemId, Item item, MaterialProfile profile, int requestedCount) {}

    private record SelectedFeeds(int[] batches, TerminalBatchPlanner.PlanResult plan) {}

    private record ResolvedFeedPlan(
            TerminalBatchPlanner.@Nullable PlanResult plan,
            @Nullable PlannedFeeds plannedFeeds,
            @Nullable String failureMessageKey) {}

    private record DirectSubstanceSelection(
            @Nullable PlannedFeeds plannedFeeds,
            boolean anyMissingInventory,
            boolean anyNoDecomposer) {}

    private record ResourceGroup(ItemResource resource, int usable) {}

    private record FeedStack(ItemResource resource, int count, int batchSize) {}

    private record SlotPlacement(MachineBlockEntity decomposer, ItemResource resource, int count) {}

    private record PlannedFeeds(List<FeedStack> feeds, List<SlotPlacement> placements) {}

    private record SlotRemoval(int slot, ItemResource resource, int count) {}

    public static void handle(ServerPlayer player, RouteJobPayload payload) {
        handle(player, payload, ReMatter.chemistry());
    }

    static void handle(ServerPlayer player, RouteJobPayload payload, ChemistryRegistry chemistry) {
        ResolvedAnchor resolved = resolveAnchor(player, payload.containerId());
        if (resolved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_terminal"));
            return;
        }
        if (!resolved.network().ready()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.network_not_ready"));
            return;
        }
        switch (payload.action()) {
            case START_NETWORK_JOB -> handleStartNetworkJob(player, resolved, payload, chemistry);
            case FEED_AND_START_JOB -> handleFeedAndStartJob(player, resolved, payload, chemistry);
            case FEED_UNLOCK_SAMPLE -> handleFeedUnlockSample(player, resolved, payload, chemistry);
        }
    }

    private static void handleStartNetworkJob(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        var ctx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        TerminalBatchPlanner.PlanResult result;
        if (payload.targetKind() == TerminalBatchPlanner.TargetKind.SUBSTANCE) {
            SubstanceKey targetKey = resolveSubstanceTarget(chemistry, payload.targetId(), payload.phase());
            if (targetKey == null) {
                player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.FORBIDDEN_TARGET));
                return;
            }
            if (!ctx.knowsSubstance().test(targetKey)) {
                player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.REQUIRES_RESEARCH));
                return;
            }
            long requiredUnits;
            try {
                requiredUnits = Math.multiplyExact(1_000L, (long) payload.batches());
            } catch (ArithmeticException overflow) {
                player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.BATCH_LIMIT_EXCEEDED));
                return;
            }
            long haveUnits = ctx.stock().getOrDefault(targetKey, 0L);
            if (haveUnits >= requiredUnits) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.already_stocked", targetKey.id().toString()));
                return;
            }
            result = TerminalBatchPlanner.planSubstanceUnits(chemistry, targetKey, requiredUnits - haveUnits, ctx);
        } else {
            result = TerminalBatchPlanner.plan(
                    chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), ctx);
        }
        if (!result.executable()) {
            player.sendOverlayMessage(statusMessage(result.status()));
            return;
        }
        int jobId = TerminalJobCoordinator.submit(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), result);
        if (jobId <= 0) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
    }

    private static void handleFeedAndStartJob(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        if (payload.feeds().isEmpty()) {
            handleStartNetworkJob(player, resolved, payload, chemistry);
            return;
        }
        var policy = chemistry.synthesisPolicy();
        Set<String> circular = circularSet(chemistry, payload.targetKind(), payload.targetId());

        // 1. Check complete server stock BEFORE pulling any inventory items from the player.
        var baseCtx = TerminalJobCoordinator.buildNetworkContext(resolved.level(), resolved.owner(), player, resolved.network());
        if (payload.targetKind() == TerminalBatchPlanner.TargetKind.SUBSTANCE) {
            handleFeedSubstance(player, resolved, payload, chemistry, baseCtx);
            return;
        }
        var basePlan = TerminalBatchPlanner.plan(
                chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), baseCtx);
        if (basePlan.executable()) {
            // Complete server stock already satisfies the request; never consume unnecessary inventory items.
            int jobId = TerminalJobCoordinator.submit(
                    resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                    payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), basePlan);
            if (jobId <= 0) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
                return;
            }
            ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
            return;
        }
        if (basePlan.status() == TerminalBatchPlanner.Status.FORBIDDEN_TARGET
                || basePlan.status() == TerminalBatchPlanner.Status.REQUIRES_PRESSURE
                || (basePlan.status() == TerminalBatchPlanner.Status.REQUIRES_RESEARCH
                        && !baseCtx.allowsSynthesis().test(payload.targetId()))) {
            player.sendOverlayMessage(statusMessage(basePlan.status()));
            return;
        }
        // 2. Validate every feedstock entry up front, then authoritatively select the minimal executable batch vector.
        Map<String, Integer> requestedByItem = new LinkedHashMap<>();
        for (var entry : payload.feeds()) {
            requestedByItem.merge(entry.itemId(), entry.count(), Integer::sum);
        }
        List<ValidFeed> validFeeds = new ArrayList<>(requestedByItem.size());
        for (var entry : requestedByItem.entrySet()) {
            String itemId = entry.getKey();
            int count = entry.getValue();
            if (circular.contains(itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.circular_feed"));
                return;
            }
            Identifier key = Identifier.tryParse(itemId);
            if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                    || !SynthesisRoutePlanner.isFeedstockCandidate(policy, id -> true, itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            MaterialProfile profile = chemistry.profile(itemId).orElse(null);
            if (profile == null || count < profile.itemCount()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            validFeeds.add(new ValidFeed(itemId, BuiltInRegistries.ITEM.getValue(key), profile, count));
        }

        int[] availBatches = new int[validFeeds.size()];
        for (int i = 0; i < validFeeds.size(); i++) {
            ValidFeed vf = validFeeds.get(i);
            availBatches[i] = vf.requestedCount() / vf.profile().itemCount();
        }
        Inventory inv = player.getInventory();
        List<MachineBlockEntity> decomposers = availableDecomposers(resolved.network(), player);
        ResolvedFeedPlan resolvedPlan;
        try {
            resolvedPlan = selectExecutableAndPlacableFeeds(
                    baseCtx.stock(),
                    validFeeds,
                    new int[validFeeds.size()],
                    availBatches,
                    stock -> TerminalBatchPlanner.plan(
                            chemistry, payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(),
                            withStock(baseCtx, stock)),
                    inv, decomposers, chemistry);
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }

        // 3 & 4. Require an executable downstream job backed by owned, placable feeds
        var plan = resolvedPlan.plan();
        PlannedFeeds planned = resolvedPlan.plannedFeeds();
        if (planned == null || plan == null || !plan.executable()) {
            if (resolvedPlan.failureMessageKey() != null) {
                player.sendOverlayMessage(Component.translatable(resolvedPlan.failureMessageKey()));
            } else {
                player.sendOverlayMessage(statusMessage(plan != null ? plan.status() : basePlan.status()));
            }
            return;
        }

        // 5. Reserve job slot silently (no external callbacks), atomically move items, then notify and activate
        TerminalJobCoordinator.ActiveJob reserved = TerminalJobCoordinator.reserveJob(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), plan);
        if (reserved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }

        List<MachineBlockEntity> touchedDecomposers = null;
        boolean committed = false;
        try {
            touchedDecomposers = applyAtomicFeedTransferSilent(
                    player, inv, planned.feeds(), planned.placements(), chemistry);
            if (touchedDecomposers == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
                return;
            }
            committed = true;
        } finally {
            if (!committed) {
                TerminalJobCoordinator.abortReservedJob(reserved);
            }
        }

        inv.setChanged();
        for (MachineBlockEntity d : touchedDecomposers) {
            d.setChanged();
        }
        player.inventoryMenu.broadcastChanges();
        TerminalJobCoordinator.activateJob(reserved);
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        int totalFed = planned.feeds().stream().mapToInt(FeedStack::count).sum();
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_and_started", totalFed, reserved.jobId, payload.batches()));
    }

    /**
     * Handles Route Finder inventory-to-Decomposer feeding for a {@link TerminalBatchPlanner.TargetKind#SUBSTANCE} goal.
     * Matches {@link SynthesisRoutePlanner#plan}'s 1,000 u per quantity unit, supports direct decomposition when feedstocks
     * cover the full deficit without requiring chemical-process machines, and falls back to authoritative process-chain
     * planning (e.g. Dirt -> Soil -> Silica -> Silicon) when feedstocks supply downstream chemical inputs.
     */
    private static void handleFeedSubstance(
            ServerPlayer player,
            ResolvedAnchor resolved,
            RouteJobPayload payload,
            ChemistryRegistry chemistry,
            TerminalBatchPlanner.NetworkContext baseCtx) {
        SubstanceKey targetKey = resolveSubstanceTarget(chemistry, payload.targetId(), payload.phase());
        if (targetKey == null) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.FORBIDDEN_TARGET));
            return;
        }
        if (!baseCtx.knowsSubstance().test(targetKey)) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.REQUIRES_RESEARCH));
            return;
        }
        long requiredUnits;
        try {
            requiredUnits = Math.multiplyExact(1_000L, (long) payload.batches());
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(statusMessage(TerminalBatchPlanner.Status.BATCH_LIMIT_EXCEEDED));
            return;
        }
        long haveUnits = baseCtx.stock().getOrDefault(targetKey, 0L);
        if (haveUnits >= requiredUnits) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.already_stocked", targetKey.id().toString()));
            return;
        }
        long directDeficit = requiredUnits - haveUnits;

        var policy = chemistry.synthesisPolicy();
        Map<String, Integer> requestedByItem = new LinkedHashMap<>();
        for (var entry : payload.feeds()) {
            requestedByItem.merge(entry.itemId(), entry.count(), Integer::sum);
        }

        // Validate every feedstock entry up front before choosing direct or indirect consumption.
        List<ValidFeed> validFeeds = new ArrayList<>(requestedByItem.size());
        for (var entry : requestedByItem.entrySet()) {
            String itemId = entry.getKey();
            int count = entry.getValue();
            Identifier key = Identifier.tryParse(itemId);
            if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                    || !SynthesisRoutePlanner.isFeedstockCandidate(policy, id -> true, itemId)) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            MaterialProfile profile = chemistry.profile(itemId).orElse(null);
            if (profile == null || count < profile.itemCount()) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            validFeeds.add(new ValidFeed(itemId, BuiltInRegistries.ITEM.getValue(key), profile, count));
        }

        Inventory inv = player.getInventory();
        List<MachineBlockEntity> decomposers = availableDecomposers(resolved.network(), player);

        // Stage 1 (Case A): Prefer minimal, placable direct decomposition covering 100% of directDeficit
        // without requiring a Reactor or downstream process job.
        DirectSubstanceSelection direct;
        try {
            direct = selectDirectSubstanceFeeds(directDeficit, targetKey, validFeeds, inv, decomposers, chemistry);
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        if (direct.plannedFeeds() != null) {
            PlannedFeeds planned = direct.plannedFeeds();
            List<MachineBlockEntity> touchedDecomposers = applyAtomicFeedTransferSilent(
                    player, inv, planned.feeds(), planned.placements(), chemistry);
            if (touchedDecomposers == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
                return;
            }
            inv.setChanged();
            for (MachineBlockEntity d : touchedDecomposers) {
                d.setChanged();
            }
            player.inventoryMenu.broadcastChanges();
            dev.latrox.rematter.guide.GuidanceProgress.award(
                    resolved.level(), player.getUUID(), dev.latrox.rematter.guide.GuidanceEvent.ROUTE_PLANNER);
            ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
            int totalFed = planned.feeds().stream().mapToInt(FeedStack::count).sum();
            player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_substance",
                    totalFed, targetKey.id().toString()));
            return;
        }

        // Stage 2: Indirect or mixed chemical-process chain (e.g. Dirt -> Soil -> Silica -> Silicon,
        // or Sand + Dirt -> 2,000 Silica), using exact per-slot capacities across offered direct and indirect feeds.
        int k = validFeeds.size();
        int[] maxBatchesAll = new int[k];
        int[] directIndices = new int[k];
        int directCount = 0;
        for (int i = 0; i < k; i++) {
            ValidFeed vf = validFeeds.get(i);
            maxBatchesAll[i] = vf.requestedCount() / vf.profile().itemCount();
            if (vf.profile().matter().getOrDefault(targetKey, 0L) > 0L) {
                directIndices[directCount++] = i;
            }
        }

        // Fast path when no offered feed directly yields targetKey (e.g. Sand/Red Sand/Dirt -> Silicon):
        // check existing stock first, then run full slot-capacity-aware selection once.
        if (directCount == 0) {
            var baseStage2Plan = TerminalBatchPlanner.planSubstanceUnits(chemistry, targetKey, directDeficit, baseCtx);
            if (baseStage2Plan.executable()) {
                int jobId = TerminalJobCoordinator.submit(
                        resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                        payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), baseStage2Plan);
                if (jobId <= 0) {
                    player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
                    return;
                }
                ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
                player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
                return;
            }
            ResolvedFeedPlan resolvedPlan;
            try {
                resolvedPlan = selectExecutableAndPlacableFeeds(
                        baseCtx.stock(),
                        validFeeds,
                        new int[k],
                        maxBatchesAll,
                        stock -> TerminalBatchPlanner.planSubstanceUnits(
                                chemistry, targetKey, directDeficit, withStock(baseCtx, stock)),
                        inv, decomposers, chemistry);
            } catch (ArithmeticException overflow) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
                return;
            }
            if (resolvedPlan.plannedFeeds() == null || resolvedPlan.plan() == null || !resolvedPlan.plan().executable()) {
                if (resolvedPlan.failureMessageKey() != null) {
                    player.sendOverlayMessage(Component.translatable(resolvedPlan.failureMessageKey()));
                } else {
                    player.sendOverlayMessage(statusMessage(
                            resolvedPlan.plan() != null ? resolvedPlan.plan().status() : baseStage2Plan.status()));
                }
                return;
            }
            commitSubstanceFeedAndJob(player, resolved, payload, inv, resolvedPlan.plan(), resolvedPlan.plannedFeeds(), chemistry);
            return;
        }

        SlotCapacityTable capTable;
        List<int[]> slotAllocs;
        try {
            capTable = computeSlotCapacities(validFeeds, maxBatchesAll, inv, decomposers, chemistry);
            List<int[]> stage2Priorities = new ArrayList<>();
            long[] directWeights = new long[k];
            for (int i = 0; i < k; i++) directWeights[i] = validFeeds.get(i).profile().matter().getOrDefault(targetKey, 0L);
            stage2Priorities.add(maxYieldSlotAllocation(capTable, directWeights));
            stage2Priorities.addAll(matterYieldPriorityAllocations(capTable, validFeeds));
            slotAllocs = enumerateSlotAllocations(capTable.maxSlots(), capTable.emptyCount(), stage2Priorities);
        } catch (ArithmeticException overflow) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }

        TerminalBatchPlanner.PlanResult winningPlan = null;
        PlannedFeeds winningPlanned = null;
        boolean anyStage2MissingInv = false;
        boolean anyStage2NoDecomposer = false;
        boolean anyStage2Overflow = false;
        TerminalBatchPlanner.Status fallbackStatus = TerminalBatchPlanner.Status.MISSING_INPUTS;
        boolean hasFallbackStatus = false;

        Set<List<Integer>> seenCapVecs = new HashSet<>();
        // Try slot-bounded capacity vectors first; also include a zero-direct pass at the end if not already tried.
        List<int[]> capCandidates = new ArrayList<>(slotAllocs.size() + 1);
        for (int[] alloc : slotAllocs) {
            int[] capVec = new int[k];
            for (int i = 0; i < k; i++) capVec[i] = capTable.cap(i, alloc[i]);
            capCandidates.add(capVec);
        }
        int[] zeroDirectFallback = new int[k];
        if (!slotAllocs.isEmpty()) {
            int[] first = capCandidates.getFirst();
            for (int i = 0; i < k; i++) {
                if (validFeeds.get(i).profile().matter().getOrDefault(targetKey, 0L) == 0L) {
                    zeroDirectFallback[i] = first[i];
                }
            }
            capCandidates.add(zeroDirectFallback);
        }

        outerAlloc:
        for (int[] capVec : capCandidates) {
            List<Integer> keyVec = new ArrayList<>(k);
            for (int c : capVec) keyVec.add(c);
            if (!seenCapVecs.add(keyVec)) continue;

            // Within this slot-bounded capacity vector, try descending masks of active direct feeds (including 0).
            List<Integer> activeDirect = new ArrayList<>(directCount);
            for (int d = 0; d < directCount; d++) {
                if (capVec[directIndices[d]] > 0) activeDirect.add(directIndices[d]);
            }
            int adCount = activeDirect.size();
            List<Integer> directMasks = new ArrayList<>(1 << adCount);
            for (int size = adCount; size >= 0; size--) {
                for (int mask = (1 << adCount) - 1; mask >= 0; mask--) {
                    if (Integer.bitCount(mask) == size) directMasks.add(mask);
                }
            }

            for (int mask : directMasks) {
                int[] stage1Used = new int[k];
                Map<SubstanceKey, Long> stage2BaseStock = new HashMap<>(baseCtx.stock());
                long remainingTargetUnits = directDeficit;
                boolean maskOverflow = false;

                for (int d = 0; d < adCount && remainingTargetUnits > 0L; d++) {
                    if ((mask & (1 << d)) == 0) continue;
                    int idx = activeDirect.get(d);
                    ValidFeed vf = validFeeds.get(idx);
                    long yieldPerBatch = vf.profile().matter().getOrDefault(targetKey, 0L);
                    if (yieldPerBatch <= 0L) continue;
                    long reqForTarget = (remainingTargetUnits - 1L) / yieldPerBatch + 1L;
                    int neededBatches = (int) Math.min(capVec[idx], reqForTarget);
                    if (neededBatches <= 0) continue;
                    try {
                        long producedTarget = Math.multiplyExact(yieldPerBatch, (long) neededBatches);
                        remainingTargetUnits = Math.max(0L, remainingTargetUnits - producedTarget);
                        for (var m : vf.profile().matter().entrySet()) {
                            if (m.getKey().equals(targetKey)) continue;
                            stage2BaseStock.merge(m.getKey(), Math.multiplyExact(m.getValue(), (long) neededBatches), Math::addExact);
                        }
                    } catch (ArithmeticException overflow) {
                        maskOverflow = true;
                        break;
                    }
                    stage1Used[idx] = neededBatches;
                }
                if (maskOverflow) {
                    anyStage2Overflow = true;
                    continue;
                }
                if (remainingTargetUnits <= 0L) {
                    // Full direct coverage was already evaluated in Stage 1.
                    continue;
                }

                final long stage2TargetUnits = remainingTargetUnits;
                var initialPlan = TerminalBatchPlanner.planSubstanceUnits(
                        chemistry, targetKey, stage2TargetUnits, withStock(baseCtx, stage2BaseStock));
                boolean stage1Any = false;
                for (int used : stage1Used) {
                    if (used > 0) {
                        stage1Any = true;
                        break;
                    }
                }
                if (initialPlan.executable()) {
                    if (!stage1Any) {
                        int jobId = TerminalJobCoordinator.submit(
                                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), initialPlan);
                        if (jobId <= 0) {
                            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
                            return;
                        }
                        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
                        player.sendOverlayMessage(Component.translatable("message.rematter.route.job_started", jobId, payload.batches()));
                        return;
                    }
                    if (!hasUsableInventoryForAll(inv, validFeeds, stage1Used, chemistry)) {
                        anyStage2MissingInv = true;
                        continue;
                    }
                    PlannedFeeds stage1Planned = planFeedsAndPlacements(
                            inv, decomposers, buildFeedRequests(validFeeds, stage1Used), chemistry);
                    if (stage1Planned != null) {
                        winningPlan = initialPlan;
                        winningPlanned = stage1Planned;
                        break outerAlloc;
                    }
                    anyStage2NoDecomposer = true;
                    continue;
                }

                int[] availBatches = new int[k];
                for (int i = 0; i < k; i++) {
                    if (validFeeds.get(i).profile().matter().getOrDefault(targetKey, 0L) == 0L) {
                        availBatches[i] = capVec[i];
                    }
                }
                ResolvedFeedPlan resolvedPlan;
                try {
                    resolvedPlan = selectExecutableAndPlacableFeeds(
                            stage2BaseStock,
                            validFeeds,
                            stage1Used,
                            availBatches,
                            stock -> TerminalBatchPlanner.planSubstanceUnits(
                                    chemistry, targetKey, stage2TargetUnits, withStock(baseCtx, stock)),
                            inv, decomposers, chemistry);
                } catch (ArithmeticException overflow) {
                    anyStage2Overflow = true;
                    continue;
                }
                if (resolvedPlan.plannedFeeds() != null && resolvedPlan.plan() != null && resolvedPlan.plan().executable()) {
                    winningPlan = resolvedPlan.plan();
                    winningPlanned = resolvedPlan.plannedFeeds();
                    break outerAlloc;
                }
                if ("message.rematter.route.no_decomposer".equals(resolvedPlan.failureMessageKey())) {
                    anyStage2NoDecomposer = true;
                } else if ("message.rematter.route.missing_inventory".equals(resolvedPlan.failureMessageKey())) {
                    anyStage2MissingInv = true;
                } else if (!hasFallbackStatus && resolvedPlan.plan() != null) {
                    fallbackStatus = resolvedPlan.plan().status();
                    hasFallbackStatus = true;
                } else if (!hasFallbackStatus) {
                    fallbackStatus = initialPlan.status();
                    hasFallbackStatus = true;
                }
            }
        }

        // If no slot-bounded plan succeeded, classify failure truthfully against unrestricted offered quantities
        // so missing_inventory vs no_decomposer vs chemical/machine failure is reported accurately.
        if (winningPlan == null || winningPlanned == null) {
            if (!direct.anyNoDecomposer() && !anyStage2NoDecomposer) {
                try {
                    int[] fullStage1 = new int[k];
                    Map<SubstanceKey, Long> fullStock = new HashMap<>(baseCtx.stock());
                    long rem = directDeficit;
                    for (int d = 0; d < directCount && rem > 0L; d++) {
                        int idx = directIndices[d];
                        ValidFeed vf = validFeeds.get(idx);
                        long y = vf.profile().matter().getOrDefault(targetKey, 0L);
                        long req = (rem - 1L) / y + 1L;
                        int use = (int) Math.min(maxBatchesAll[idx], req);
                        if (use <= 0) continue;
                        rem = Math.max(0L, rem - Math.multiplyExact(y, (long) use));
                        for (var m : vf.profile().matter().entrySet()) {
                            if (!m.getKey().equals(targetKey)) {
                                fullStock.merge(m.getKey(), Math.multiplyExact(m.getValue(), (long) use), Math::addExact);
                            }
                        }
                        fullStage1[idx] = use;
                    }
                    int[] nonDirectAll = new int[k];
                    for (int i = 0; i < k; i++) {
                        if (validFeeds.get(i).profile().matter().getOrDefault(targetKey, 0L) == 0L) {
                            nonDirectAll[i] = maxBatchesAll[i];
                        }
                    }
                    if (rem > 0L) {
                        var fullPlan = TerminalBatchPlanner.planSubstanceUnits(
                                chemistry, targetKey, rem,
                                withStock(baseCtx, stockWithFeeds(fullStock, validFeeds, nonDirectAll)));
                        if (fullPlan.executable()) {
                            int[] combined = sumBatches(fullStage1, nonDirectAll);
                            if (hasUsableInventoryForAll(inv, validFeeds, combined, chemistry)) {
                                anyStage2NoDecomposer = true;
                            } else {
                                anyStage2MissingInv = true;
                            }
                        } else if (!hasFallbackStatus) {
                            fallbackStatus = fullPlan.status();
                        }
                    }
                } catch (ArithmeticException overflow) {
                    anyStage2Overflow = true;
                }
            }
            if (direct.anyNoDecomposer() || anyStage2NoDecomposer) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            } else if (direct.anyMissingInventory() || anyStage2MissingInv) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.missing_inventory"));
            } else if (anyStage2Overflow) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            } else {
                player.sendOverlayMessage(statusMessage(fallbackStatus));
            }
            return;
        }
        commitSubstanceFeedAndJob(player, resolved, payload, inv, winningPlan, winningPlanned, chemistry);
    }

    private static void commitSubstanceFeedAndJob(
            ServerPlayer player,
            ResolvedAnchor resolved,
            RouteJobPayload payload,
            Inventory inv,
            TerminalBatchPlanner.PlanResult plan,
            PlannedFeeds planned,
            ChemistryRegistry chemistry) {
        TerminalJobCoordinator.ActiveJob reserved = TerminalJobCoordinator.reserveJob(
                resolved.level(), resolved.anchorPos(), resolved.owner(), player.getUUID(),
                payload.targetKind(), payload.targetId(), payload.phase(), payload.batches(), plan);
        if (reserved == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.job_limit"));
            return;
        }

        List<MachineBlockEntity> touchedDecomposers = null;
        boolean committed = false;
        try {
            touchedDecomposers = applyAtomicFeedTransferSilent(
                    player, inv, planned.feeds(), planned.placements(), chemistry);
            if (touchedDecomposers == null) {
                player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
                return;
            }
            committed = true;
        } finally {
            if (!committed) {
                TerminalJobCoordinator.abortReservedJob(reserved);
            }
        }

        inv.setChanged();
        for (MachineBlockEntity d : touchedDecomposers) {
            d.setChanged();
        }
        player.inventoryMenu.broadcastChanges();
        TerminalJobCoordinator.activateJob(reserved);
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        int totalFed = planned.feeds().stream().mapToInt(FeedStack::count).sum();
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_and_started", totalFed, reserved.jobId, payload.batches()));
    }

    private static void handleFeedUnlockSample(
            ServerPlayer player, ResolvedAnchor resolved, RouteJobPayload payload, ChemistryRegistry chemistry) {
        if (payload.feeds().isEmpty()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        var feed = payload.feeds().getFirst();
        Identifier key = Identifier.tryParse(feed.itemId());
        if (key == null || !BuiltInRegistries.ITEM.containsKey(key)
                || !SynthesisRoutePlanner.isFeedstockCandidate(chemistry.synthesisPolicy(), id -> true, feed.itemId())) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        MaterialProfile profile = chemistry.profile(feed.itemId()).orElse(null);
        if (profile == null || feed.count() != profile.itemCount()) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.invalid_feed"));
            return;
        }
        Item item = BuiltInRegistries.ITEM.getValue(key);
        int count = profile.itemCount();
        Inventory inv = player.getInventory();
        if (!hasUsableFeedInventory(inv, item, count, count, chemistry)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.missing_inventory"));
            return;
        }
        List<MachineBlockEntity> decomposers = availableDecomposers(resolved.network(), player);
        PlannedFeeds planned = planFeedsAndPlacements(inv, decomposers, List.of(new FeedRequest(item, count, count)), chemistry);
        if (planned == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return;
        }
        List<MachineBlockEntity> touchedDecomposers = applyAtomicFeedTransferSilent(
                player, inv, planned.feeds(), planned.placements(), chemistry);
        if (touchedDecomposers == null) {
            player.sendOverlayMessage(Component.translatable("message.rematter.route.no_decomposer"));
            return;
        }
        inv.setChanged();
        for (MachineBlockEntity d : touchedDecomposers) {
            d.setChanged();
        }
        player.inventoryMenu.broadcastChanges();
        ModSounds.play(player.level(), player.blockPosition(), ModSounds.TERMINAL_ORDER);
        player.sendOverlayMessage(Component.translatable("message.rematter.route.fed_sample",
                count, item.getName(new ItemStack(item))));
    }

    private static @Nullable ResolvedAnchor resolveAnchor(ServerPlayer player, int containerId) {
        if (containerId >= 0 && player.containerMenu instanceof MachineMenu menu
                && menu.containerId == containerId && menu.stillValid(player)) {
            var active = menu.activeTerminalAnchor();
            if (active != null && TerminalNetwork.isValidAnchor(active, player)) {
                BlockEntity be = switch (active) {
                    case TerminalAnchor.Wired w -> w.terminal();
                    case TerminalAnchor.Wireless w -> w.accessPoint();
                };
                if (be.getLevel() instanceof ServerLevel sl && active.owner() != null
                        && sl.mayInteract(player, be.getBlockPos())) {
                    return new ResolvedAnchor(sl, be.getBlockPos(), active.owner(), active.matterNetwork(true));
                }
            }
            // Also support opening from Synthesizer / Analyzer / Drive connected to a network with an accessible Terminal
            MachineBlockEntity machine = menu.machine();
            if (machine != null && machine.canAccess(player) && machine.getLevel() instanceof ServerLevel sl
                    && sl.mayInteract(player, machine.getBlockPos())) {
                MachineMatterNetwork net = machine.matterNetwork(true);
                if (net.ready()) {
                    for (MachineBlockEntity member : net.machines()) {
                        if (member.kind() == MachineKind.TERMINAL && member.canAccess(player)
                                && member.networkOwner() != null && member.getLevel() instanceof ServerLevel termLevel
                                && termLevel.mayInteract(player, member.getBlockPos())) {
                            return new ResolvedAnchor(termLevel, member.getBlockPos(), member.networkOwner(), net);
                        }
                    }
                }
            }
        }
        // Fallback: carried or Curios-equipped Wireless Matter Terminal in range
        var wireless = WirelessMatterTerminalItem.prepareHotkeyOpen(player);
        if (wireless != null && TerminalNetwork.isValidAnchor(wireless, player)) {
            var ap = wireless.accessPoint();
            if (ap.getLevel() instanceof ServerLevel sl && wireless.owner() != null
                    && sl.mayInteract(player, ap.getBlockPos())) {
                return new ResolvedAnchor(sl, ap.getBlockPos(), wireless.owner(), wireless.matterNetwork(true));
            }
        }
        return null;
    }

    private static List<MachineBlockEntity> availableDecomposers(MachineMatterNetwork network, ServerPlayer player) {
        List<MachineBlockEntity> list = new ArrayList<>();
        for (MachineBlockEntity worker : network.workers()) {
            if (!worker.kind().decomposition()) continue;
            if (!worker.canAccess(player)) continue;
            if (!(worker.getLevel() instanceof ServerLevel workerLevel)
                    || !workerLevel.mayInteract(player, worker.getBlockPos())) continue;
            if (worker.networkJobs() || !worker.industrialStructureReady() || !worker.redstoneAllowsWork()) continue;
            if (!worker.runState().running()) continue;
            list.add(worker);
        }
        // Prefer Industrial Decomposers first, then empty input slots
        list.sort((a, b) -> {
            int ind = Boolean.compare(b.kind() == MachineKind.INDUSTRIAL_DECOMPOSER, a.kind() == MachineKind.INDUSTRIAL_DECOMPOSER);
            if (ind != 0) return ind;
            return Boolean.compare(!a.getItem(0).isEmpty(), !b.getItem(0).isEmpty());
        });
        return list;
    }

    private static List<ResourceGroup> usableGroups(Inventory inv, Item item, int batchSize, ChemistryRegistry chemistry) {
        int safeBatch = Math.max(1, batchSize);
        Map<ItemResource, Integer> byResource = new LinkedHashMap<>();
        int limit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        for (int i = 0; i < limit; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item) && isCleanFeedStack(st, chemistry)) {
                byResource.merge(ItemResource.of(st), st.getCount(), Integer::sum);
            }
        }
        if (byResource.isEmpty()) return List.of();
        List<ResourceGroup> groups = new ArrayList<>();
        for (var entry : byResource.entrySet()) {
            int usable = (entry.getValue() / safeBatch) * safeBatch;
            if (usable > 0) groups.add(new ResourceGroup(entry.getKey(), usable));
        }
        // Prefer plain stacks first, then larger homogeneous stacks.
        groups.sort((a, b) -> {
            int plain = Boolean.compare(b.resource().isComponentsPatchEmpty(), a.resource().isComponentsPatchEmpty());
            if (plain != 0) return plain;
            return Integer.compare(b.usable(), a.usable());
        });
        return groups;
    }

    private static boolean hasUsableFeedInventory(
            Inventory inv, Item item, int batchSize, int exactItems, ChemistryRegistry chemistry) {
        long total = 0L;
        for (ResourceGroup group : usableGroups(inv, item, batchSize, chemistry)) {
            total += group.usable();
            if (total >= exactItems) return true;
        }
        return false;
    }

    private static Map<MachineBlockEntity, ItemStack> copySimSlots(Map<MachineBlockEntity, ItemStack> source) {
        Map<MachineBlockEntity, ItemStack> copy = new HashMap<>(source.size());
        for (var entry : source.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }

    /**
     * Places {@code count} items of {@code resource} into {@code simSlot} in whole {@code batchSize} steps,
     * topping up matching non-empty Decomposers first before consuming empty Decomposer slots.
     */
    private static int placeIntoDecomposers(
            List<MachineBlockEntity> decomposers,
            Map<MachineBlockEntity, ItemStack> simSlot,
            ItemResource resource,
            int count,
            int batchSize,
            boolean allowEmpty,
            List<SlotPlacement> outPlacements) {
        int safeBatch = Math.max(1, batchSize);
        int remaining = count;
        ItemStack probe = resource.toStack(1);
        int maxStack = probe.getMaxStackSize();
        // Pass 1: top up matching already-occupied Decomposer slots first so empty slots stay free for other qualities/items.
        for (MachineBlockEntity d : decomposers) {
            if (remaining < safeBatch) break;
            ItemStack current = simSlot.get(d);
            if (current == null || current.isEmpty() || !ItemStack.isSameItemSameComponents(current, probe)) continue;
            if (!d.canPlaceItem(0, probe)) continue;
            int cap = Math.min(maxStack, d.getMaxStackSize());
            int fit = (Math.min(remaining, Math.max(0, cap - current.getCount())) / safeBatch) * safeBatch;
            if (fit > 0) {
                current.grow(fit);
                outPlacements.add(new SlotPlacement(d, resource, fit));
                remaining -= fit;
            }
        }
        // Pass 2: use empty Decomposer slots only if needed and permitted.
        if (allowEmpty && remaining >= safeBatch) {
            for (MachineBlockEntity d : decomposers) {
                if (remaining < safeBatch) break;
                ItemStack current = simSlot.get(d);
                if (current == null || !current.isEmpty()) continue;
                if (!d.canPlaceItem(0, probe)) continue;
                int cap = Math.min(maxStack, d.getMaxStackSize());
                int fit = (Math.min(remaining, cap) / safeBatch) * safeBatch;
                if (fit > 0) {
                    simSlot.put(d, resource.toStack(fit));
                    outPlacements.add(new SlotPlacement(d, resource, fit));
                    remaining -= fit;
                }
            }
        }
        return count - remaining;
    }

    /**
     * Jointly selects compatible quality groups and Decomposer slot placements.
     * Preserves preference for plain stacks among feasible plans while automatically trying alternative
     * compatible groups (and backtracking across multiple feeds) when occupied slots restrict placement.
     */
    private static @Nullable PlannedFeeds planFeedsAndPlacements(
            Inventory inv,
            List<MachineBlockEntity> decomposers,
            List<FeedRequest> requests,
            ChemistryRegistry chemistry) {
        if (decomposers.isEmpty() || requests.isEmpty()) return null;
        List<List<ResourceGroup>> allGroups = new ArrayList<>(requests.size());
        for (FeedRequest req : requests) {
            List<ResourceGroup> groups = usableGroups(inv, req.item(), req.batchSize(), chemistry);
            long total = 0L;
            for (ResourceGroup g : groups) total += g.usable();
            if (total < req.exactItems()) return null;
            allGroups.add(groups);
        }
        Map<MachineBlockEntity, ItemStack> initialSim = new HashMap<>(decomposers.size());
        for (MachineBlockEntity d : decomposers) {
            initialSim.put(d, d.getItem(0).copy());
        }
        List<FeedStack> chosenFeeds = new ArrayList<>();
        List<SlotPlacement> chosenPlacements = new ArrayList<>();
        int[] budget = new int[] { 64 };
        if (!searchFeedPlan(0, requests, allGroups, decomposers, initialSim, chosenFeeds, chosenPlacements, budget)) {
            return null;
        }
        return new PlannedFeeds(List.copyOf(chosenFeeds), List.copyOf(chosenPlacements));
    }

    private static boolean searchFeedPlan(
            int index,
            List<FeedRequest> requests,
            List<List<ResourceGroup>> allGroups,
            List<MachineBlockEntity> decomposers,
            Map<MachineBlockEntity, ItemStack> simSlot,
            List<FeedStack> outFeeds,
            List<SlotPlacement> outPlacements,
            int[] budget) {
        if (index >= requests.size()) return true;
        if (budget[0] <= 0) return false;
        budget[0]--;

        FeedRequest req = requests.get(index);
        List<ResourceGroup> groups = allGroups.get(index);
        int feedMark = outFeeds.size();
        int placeMark = outPlacements.size();

        // 1. Try single homogeneous groups in preference order (plain first, then largest count).
        for (ResourceGroup group : groups) {
            if (group.usable() < req.exactItems()) continue;
            Map<MachineBlockEntity, ItemStack> trialSim = copySimSlots(simSlot);
            List<SlotPlacement> stepPlacements = new ArrayList<>();
            int placed = placeIntoDecomposers(
                    decomposers, trialSim, group.resource(), req.exactItems(), req.batchSize(), true, stepPlacements);
            if (placed == req.exactItems()) {
                outFeeds.add(new FeedStack(group.resource(), req.exactItems(), req.batchSize()));
                outPlacements.addAll(stepPlacements);
                if (searchFeedPlan(index + 1, requests, allGroups, decomposers, trialSim, outFeeds, outPlacements, budget)) {
                    return true;
                }
                while (outFeeds.size() > feedMark) outFeeds.removeLast();
                while (outPlacements.size() > placeMark) outPlacements.removeLast();
            }
        }

        // 2. Multi-group split fallback: try plain-first empty-slot assignment, then capacity-first (largest per slot)
        // so mixed quality groups like 1 plain + 2 A + 2 B across 2 empty slots find 2 A + 2 B while keeping plain preference when feasible.
        if (groups.size() > 1) {
            for (boolean preferPlainFirst : new boolean[] { true, false }) {
                Map<MachineBlockEntity, ItemStack> trialSim = copySimSlots(simSlot);
                List<SlotPlacement> stepPlacements = new ArrayList<>();
                Map<ItemResource, Integer> usedByRes = new LinkedHashMap<>();
                if (placeMultiGroup(decomposers, trialSim, groups, req.exactItems(), req.batchSize(),
                        preferPlainFirst, usedByRes, stepPlacements)) {
                    for (var entry : usedByRes.entrySet()) {
                        outFeeds.add(new FeedStack(entry.getKey(), entry.getValue(), req.batchSize()));
                    }
                    outPlacements.addAll(stepPlacements);
                    if (searchFeedPlan(index + 1, requests, allGroups, decomposers, trialSim, outFeeds, outPlacements, budget)) {
                        return true;
                    }
                    while (outFeeds.size() > feedMark) outFeeds.removeLast();
                    while (outPlacements.size() > placeMark) outPlacements.removeLast();
                }
            }
        }
        return false;
    }

    private static boolean placeMultiGroup(
            List<MachineBlockEntity> decomposers,
            Map<MachineBlockEntity, ItemStack> trialSim,
            List<ResourceGroup> groups,
            int exactItems,
            int batchSize,
            boolean preferPlainFirst,
            Map<ItemResource, Integer> outUsedByRes,
            List<SlotPlacement> outPlacements) {
        int safeBatch = Math.max(1, batchSize);
        Map<ItemResource, Integer> leftByRes = new LinkedHashMap<>();
        for (ResourceGroup g : groups) leftByRes.put(g.resource(), g.usable());
        int remaining = exactItems;

        // Phase A: top up matching already-occupied Decomposer slots first (uses zero empty slots).
        for (ResourceGroup g : groups) {
            if (remaining < safeBatch) break;
            int avail = leftByRes.getOrDefault(g.resource(), 0);
            int want = Math.min(remaining, avail);
            if (want < safeBatch) continue;
            int placed = placeIntoDecomposers(
                    decomposers, trialSim, g.resource(), want, safeBatch, false, outPlacements);
            if (placed > 0) {
                outUsedByRes.merge(g.resource(), placed, Integer::sum);
                leftByRes.put(g.resource(), avail - placed);
                remaining -= placed;
            }
        }

        // Phase B: assign each empty Decomposer slot to the best remaining group for this pass
        // (plain-first when preferPlainFirst is true, otherwise maximum per-slot fit with plain tie-breaker).
        for (MachineBlockEntity d : decomposers) {
            if (remaining < safeBatch) break;
            ItemStack current = trialSim.get(d);
            if (current == null || !current.isEmpty()) continue;

            ItemResource bestRes = null;
            int bestFit = 0;
            boolean bestPlain = false;
            for (ResourceGroup g : groups) {
                int avail = leftByRes.getOrDefault(g.resource(), 0);
                if (avail < safeBatch) continue;
                ItemStack probe = g.resource().toStack(1);
                if (!d.canPlaceItem(0, probe)) continue;
                int cap = Math.min(probe.getMaxStackSize(), d.getMaxStackSize());
                int fit = (Math.min(Math.min(remaining, avail), cap) / safeBatch) * safeBatch;
                if (fit <= 0) continue;
                boolean plain = g.resource().isComponentsPatchEmpty();
                boolean better;
                if (bestRes == null) {
                    better = true;
                } else if (preferPlainFirst) {
                    better = (plain && !bestPlain) || (plain == bestPlain && fit > bestFit);
                } else {
                    better = (fit > bestFit) || (fit == bestFit && plain && !bestPlain);
                }
                if (better) {
                    bestRes = g.resource();
                    bestFit = fit;
                    bestPlain = plain;
                }
            }
            if (bestRes != null) {
                trialSim.put(d, bestRes.toStack(bestFit));
                outPlacements.add(new SlotPlacement(d, bestRes, bestFit));
                outUsedByRes.merge(bestRes, bestFit, Integer::sum);
                leftByRes.put(bestRes, leftByRes.get(bestRes) - bestFit);
                remaining -= bestFit;
            }
        }
        return remaining == 0;
    }

    /**
     * Re-verifies every source inventory slot and every target Decomposer slot atomically right before mutation,
     * applies all removals and silent slot-0 insertions together, and rolls back completely on any mismatch.
     * Emits zero neighbor or advancement callbacks; the caller notifies after this returns non-null.
     */
    private static @Nullable List<MachineBlockEntity> applyAtomicFeedTransferSilent(
            ServerPlayer player,
            Inventory inv,
            List<FeedStack> feeds,
            List<SlotPlacement> placements,
            ChemistryRegistry chemistry) {
        if (feeds.isEmpty() || placements.isEmpty()) return null;

        // 1. Confirm conservation of quantities per exact ItemResource between feeds and placements.
        Map<ItemResource, Integer> expectedRemove = new LinkedHashMap<>();
        for (FeedStack feed : feeds) {
            if (feed.count() <= 0) return null;
            expectedRemove.merge(feed.resource(), feed.count(), Integer::sum);
        }
        Map<ItemResource, Integer> expectedPlace = new LinkedHashMap<>();
        for (SlotPlacement p : placements) {
            if (p.count() <= 0) return null;
            expectedPlace.merge(p.resource(), p.count(), Integer::sum);
        }
        if (!expectedRemove.equals(expectedPlace)) return null;

        // 2. Plan exact source inventory slot removals against live inventory.
        List<SlotRemoval> removals = new ArrayList<>();
        int invLimit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        Map<Integer, Integer> reservedFromSlot = new HashMap<>();
        for (var entry : expectedRemove.entrySet()) {
            ItemResource resource = entry.getKey();
            int rem = entry.getValue();
            for (int slot = 0; slot < invLimit && rem > 0; slot++) {
                ItemStack st = inv.getItem(slot);
                if (st.isEmpty() || !isCleanFeedStack(st, chemistry) || !ItemResource.of(st).equals(resource)) continue;
                int alreadyTaken = reservedFromSlot.getOrDefault(slot, 0);
                int available = st.getCount() - alreadyTaken;
                if (available <= 0) continue;
                int take = Math.min(rem, available);
                removals.add(new SlotRemoval(slot, resource, take));
                reservedFromSlot.put(slot, alreadyTaken + take);
                rem -= take;
            }
            if (rem != 0) return null;
        }

        // 3. Re-verify every target Decomposer's live permissions, component match, and cumulative capacity.
        Map<MachineBlockEntity, ItemStack> simTarget = new LinkedHashMap<>();
        for (SlotPlacement p : placements) {
            MachineBlockEntity d = p.decomposer();
            if (d.isRemoved() || !(d.getLevel() instanceof ServerLevel workerLevel)
                    || !d.kind().decomposition() || !d.canAccess(player)
                    || !workerLevel.mayInteract(player, d.getBlockPos())
                    || d.networkJobs() || !d.industrialStructureReady()
                    || !d.redstoneAllowsWork() || !d.runState().running()) {
                return null;
            }
            ItemStack probe = p.resource().toStack(1);
            if (!d.canPlaceItem(0, probe)) return null;
            ItemStack cur = simTarget.computeIfAbsent(d, be -> be.getItem(0).copy());
            int cap = Math.min(probe.getMaxStackSize(), d.getMaxStackSize());
            if (cur.isEmpty()) {
                if (p.count() > cap) return null;
                simTarget.put(d, p.resource().toStack(p.count()));
            } else {
                if (!ItemStack.isSameItemSameComponents(cur, probe) || p.count() > cap - cur.getCount()) {
                    return null;
                }
                cur.grow(p.count());
            }
        }

        // 4. Snapshot prior states, then mutate inventory and Decomposer slots silently with full rollback protection.
        Map<Integer, ItemStack> priorInv = new LinkedHashMap<>();
        for (SlotRemoval r : removals) {
            priorInv.computeIfAbsent(r.slot(), s -> inv.getItem(s).copy());
        }
        Map<MachineBlockEntity, ItemStack> priorDecomposers = new LinkedHashMap<>();
        for (MachineBlockEntity d : simTarget.keySet()) {
            priorDecomposers.put(d, d.getItem(0).copy());
        }

        try {
            for (SlotRemoval r : removals) {
                ItemStack st = inv.getItem(r.slot());
                if (st.isEmpty() || !ItemResource.of(st).equals(r.resource()) || st.getCount() < r.count()) {
                    rollbackSilentTransfer(inv, priorInv, priorDecomposers);
                    return null;
                }
                st.shrink(r.count());
                if (st.isEmpty()) inv.setItem(r.slot(), ItemStack.EMPTY);
            }
            for (SlotPlacement p : placements) {
                if (!p.decomposer().applyRouteFeedSilent(p.resource(), p.count())) {
                    rollbackSilentTransfer(inv, priorInv, priorDecomposers);
                    return null;
                }
            }
            return List.copyOf(priorDecomposers.keySet());
        } catch (RuntimeException error) {
            rollbackSilentTransfer(inv, priorInv, priorDecomposers);
            throw error;
        }
    }

    private static void rollbackSilentTransfer(
            Inventory inv,
            Map<Integer, ItemStack> priorInv,
            Map<MachineBlockEntity, ItemStack> priorDecomposers) {
        for (var entry : priorInv.entrySet()) {
            inv.setItem(entry.getKey(), entry.getValue().copy());
        }
        for (var entry : priorDecomposers.entrySet()) {
            entry.getKey().restoreRouteFeedSlotSilent(entry.getValue());
        }
    }

    /** Only untouched or passive-metadata-only, un-enchanted, undamaged stacks are eligible for automated route feeding. */
    public static boolean isCleanFeedStack(ItemStack stack) {
        return isCleanFeedStack(stack, ReMatter.chemistry());
    }

    public static boolean isCleanFeedStack(ItemStack stack, ChemistryRegistry chemistry) {
        return PassiveItemComponents.hasOnlyPassiveComponents(stack, chemistry)
                && !stack.isDamaged() && !PassiveItemComponents.hasEnchantmentState(stack);
    }

    private static @Nullable SubstanceKey resolveSubstanceTarget(
            ChemistryRegistry chemistry, String targetId, String phaseText) {
        SubstanceKey targetKey;
        try {
            var phase = dev.latrox.rematter.chemistry.Phase.valueOf(phaseText.toUpperCase(Locale.ROOT));
            targetKey = new SubstanceKey(dev.latrox.rematter.chemistry.SubstanceId.parse(targetId), phase);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        if (dev.latrox.rematter.chemistry.ReservedSubstances.reserved(targetKey) || !chemistry.isKnown(targetKey)) {
            return null;
        }
        return targetKey;
    }

    private static TerminalBatchPlanner.NetworkContext withStock(
            TerminalBatchPlanner.NetworkContext baseCtx, Map<SubstanceKey, Long> stock) {
        return new TerminalBatchPlanner.NetworkContext(
                stock,
                baseCtx.onlineKinds(),
                baseCtx.maxFieldCoils(),
                baseCtx.maxPressureTier(),
                baseCtx.dimensionId(),
                baseCtx.environmentWorkers(),
                baseCtx.allowsSynthesis(),
                baseCtx.knowsSubstance(),
                baseCtx.hasAdvancement(),
                baseCtx.transmutationWorkers(),
                baseCtx.chemicalWorkers());
    }

    private static Map<SubstanceKey, Long> stockWithFeeds(
            Map<SubstanceKey, Long> baseStock, List<ValidFeed> validFeeds, int[] batches) {
        Map<SubstanceKey, Long> stock = new HashMap<>(baseStock);
        for (int i = 0; i < validFeeds.size(); i++) {
            int count = batches[i];
            if (count <= 0) continue;
            for (var m : validFeeds.get(i).profile().matter().entrySet()) {
                long produced = Math.multiplyExact(m.getValue(), (long) count);
                stock.merge(m.getKey(), produced, Math::addExact);
            }
        }
        return stock;
    }

    private static List<FeedRequest> buildFeedRequests(List<ValidFeed> validFeeds, int[] totalBatches) {
        List<FeedRequest> requests = new ArrayList<>();
        for (int i = 0; i < validFeeds.size(); i++) {
            int used = totalBatches[i];
            if (used <= 0) continue;
            ValidFeed vf = validFeeds.get(i);
            requests.add(new FeedRequest(vf.item(), vf.profile().itemCount(), used * vf.profile().itemCount()));
        }
        return requests;
    }

    private static int[] sumBatches(int[] base, int[] added) {
        int[] total = new int[base.length];
        for (int i = 0; i < base.length; i++) {
            total[i] = base[i] + added[i];
        }
        return total;
    }

    private static boolean hasUsableInventoryForAll(
            Inventory inv, List<ValidFeed> validFeeds, int[] totalBatches, ChemistryRegistry chemistry) {
        for (int i = 0; i < validFeeds.size(); i++) {
            int used = totalBatches[i];
            if (used <= 0) continue;
            ValidFeed vf = validFeeds.get(i);
            if (!hasUsableFeedInventory(inv, vf.item(), vf.profile().itemCount(), used * vf.profile().itemCount(), chemistry)) {
                return false;
            }
        }
        return true;
    }

    private record SlotCapacityTable(int[][] caps, int[] maxSlots, int emptyCount) {
        int cap(int feedIndex, int assignedEmptySlots) {
            int[] row = caps[feedIndex];
            if (row.length == 0) return 0;
            int idx = Math.clamp(assignedEmptySlots, 0, row.length - 1);
            return row[idx];
        }

        int minEmptySlots(int feedIndex, int neededBatches) {
            if (neededBatches <= 0) return 0;
            int[] row = caps[feedIndex];
            for (int s = 0; s < row.length; s++) {
                if (row[s] >= neededBatches) return s;
            }
            return row.length;
        }
    }

    /**
     * Computes for every offered feed {@code i} and every count {@code s} of assigned empty Decomposer slots
     * the exact maximum number of whole batches (capped to {@code maxBatches[i]} and actually owned clean stacks)
     * that fit into matching occupied Decomposer slots plus {@code s} empty Decomposer slots.
     */
    private static SlotCapacityTable computeSlotCapacities(
            List<ValidFeed> validFeeds,
            int[] maxBatches,
            Inventory inv,
            List<MachineBlockEntity> decomposers,
            ChemistryRegistry chemistry) {
        int k = validFeeds.size();
        List<MachineBlockEntity> emptyDecomposers = new ArrayList<>();
        for (MachineBlockEntity d : decomposers) {
            if (d.getItem(0).isEmpty()) emptyDecomposers.add(d);
        }
        emptyDecomposers.sort((a, b) -> Integer.compare(b.getMaxStackSize(), a.getMaxStackSize()));
        int emptyCount = emptyDecomposers.size();

        int[][] caps = new int[k][];
        int[] maxSlots = new int[k];

        for (int i = 0; i < k; i++) {
            int maxReq = Math.max(0, maxBatches[i]);
            if (maxReq == 0) {
                caps[i] = new int[] { 0 };
                maxSlots[i] = 0;
                continue;
            }
            ValidFeed vf = validFeeds.get(i);
            int safeBatch = Math.max(1, vf.profile().itemCount());
            List<ResourceGroup> groups = usableGroups(inv, vf.item(), safeBatch, chemistry);
            if (groups.isEmpty()) {
                caps[i] = new int[] { 0 };
                maxSlots[i] = 0;
                continue;
            }

            // Phase 1: exact top-up capacity in already-occupied matching Decomposer slots (0 empty slots used).
            int[] remItems = new int[groups.size()];
            int topUpBatches = 0;
            for (int gIdx = 0; gIdx < groups.size(); gIdx++) {
                ResourceGroup g = groups.get(gIdx);
                int rem = g.usable();
                ItemStack probe = g.resource().toStack(1);
                int maxStack = probe.getMaxStackSize();
                for (MachineBlockEntity d : decomposers) {
                    if (rem < safeBatch) break;
                    ItemStack cur = d.getItem(0);
                    if (cur.isEmpty() || !ItemStack.isSameItemSameComponents(cur, probe)) continue;
                    if (!d.canPlaceItem(0, probe)) continue;
                    int cap = Math.min(maxStack, d.getMaxStackSize());
                    int fit = (Math.min(rem, Math.max(0, cap - cur.getCount())) / safeBatch) * safeBatch;
                    if (fit > 0) {
                        rem -= fit;
                        topUpBatches += fit / safeBatch;
                    }
                }
                remItems[gIdx] = rem;
            }

            // Phase 2: greedy maximum-fit fill across empty Decomposer slots (matching placeMultiGroup(false)).
            int[] row = new int[emptyCount + 1];
            int cumBatches = Math.min(maxReq, topUpBatches);
            row[0] = cumBatches;
            int lastGrowSlot = 0;
            for (int s = 1; s <= emptyCount && cumBatches < maxReq; s++) {
                MachineBlockEntity d = emptyDecomposers.get(s - 1);
                int bestG = -1;
                int bestFit = 0;
                for (int gIdx = 0; gIdx < groups.size(); gIdx++) {
                    if (remItems[gIdx] < safeBatch) continue;
                    ItemStack probe = groups.get(gIdx).resource().toStack(1);
                    if (!d.canPlaceItem(0, probe)) continue;
                    int cap = Math.min(probe.getMaxStackSize(), d.getMaxStackSize());
                    int fit = (Math.min(remItems[gIdx], cap) / safeBatch) * safeBatch;
                    if (fit > bestFit) {
                        bestFit = fit;
                        bestG = gIdx;
                    }
                }
                if (bestG < 0) break;
                remItems[bestG] -= bestFit;
                cumBatches = Math.min(maxReq, cumBatches + bestFit / safeBatch);
                row[s] = cumBatches;
                if (row[s] > row[s - 1]) {
                    lastGrowSlot = s;
                }
            }
            int[] trimmed = new int[lastGrowSlot + 1];
            System.arraycopy(row, 0, trimmed, 0, lastGrowSlot + 1);
            caps[i] = trimmed;
            maxSlots[i] = lastGrowSlot;
        }
        return new SlotCapacityTable(caps, maxSlots, emptyCount);
    }

    private static long addSat(long a, long b) {
        long r = a + b;
        return ((a ^ r) & (b ^ r)) < 0L ? Long.MAX_VALUE : r;
    }

    private static long mulSat(long a, long b) {
        if (a <= 0L || b <= 0L) return 0L;
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }

    /**
     * Exact overflow-safe knapsack DP over empty Decomposer slots computing a slot allocation {@code s[0..k-1]} with
     * {@code sum(s) <= emptyCount} that globally maximizes {@code sum(weightPerBatch[i] * cap(i, s[i]))}.
     */
    private static int[] maxYieldSlotAllocation(SlotCapacityTable capTable, long[] weightPerBatch) {
        BigInteger[] weights = new BigInteger[weightPerBatch.length];
        for (int i = 0; i < weightPerBatch.length; i++) {
            weights[i] = BigInteger.valueOf(Math.max(0L, weightPerBatch[i]));
        }
        return maxYieldSlotAllocation(capTable, weights);
    }

    private static int[] maxYieldSlotAllocation(SlotCapacityTable capTable, BigInteger[] weightPerBatch) {
        int k = capTable.maxSlots().length;
        int sumMax = 0;
        for (int m : capTable.maxSlots()) sumMax += m;
        int effE = Math.min(capTable.emptyCount(), sumMax);
        if (effE <= 0 || sumMax <= capTable.emptyCount()) {
            return capTable.maxSlots().clone();
        }
        BigInteger[][] dp = new BigInteger[k + 1][effE + 1];
        int[][] pick = new int[k][effE + 1];
        dp[0][0] = BigInteger.ZERO;
        for (int i = 0; i < k; i++) {
            BigInteger w = weightPerBatch[i] != null && weightPerBatch[i].signum() > 0
                    ? weightPerBatch[i]
                    : BigInteger.ZERO;
            int maxS = capTable.maxSlots()[i];
            for (int e = 0; e <= effE; e++) {
                BigInteger best = null;
                int bestS = 0;
                int lim = Math.min(maxS, e);
                for (int s = 0; s <= lim; s++) {
                    BigInteger prev = dp[i][e - s];
                    if (prev == null) continue;
                    int cap = capTable.cap(i, s);
                    BigInteger gain = (w.signum() == 0 || cap <= 0)
                            ? BigInteger.ZERO
                            : w.multiply(BigInteger.valueOf(cap));
                    BigInteger val = prev.add(gain);
                    if (best == null || val.compareTo(best) > 0) {
                        best = val;
                        bestS = s;
                    }
                }
                dp[i + 1][e] = best;
                pick[i][e] = bestS;
            }
        }
        int bestE = 0;
        BigInteger bestVal = null;
        for (int e = 0; e <= effE; e++) {
            if (dp[k][e] != null && (bestVal == null || dp[k][e].compareTo(bestVal) > 0)) {
                bestVal = dp[k][e];
                bestE = e;
            }
        }
        int[] alloc = new int[k];
        int remE = bestE;
        for (int i = k - 1; i >= 0; i--) {
            int s = pick[i][remE];
            alloc[i] = s;
            remE -= s;
        }
        return alloc;
    }

    /**
     * Computes overflow-safe priority max-yield slot allocations weighted by total matter and by each distinct
     * substance present in {@code validFeeds} so high-slot-count layouts never miss an optimal split behind the DFS cap.
     */
    private static List<int[]> matterYieldPriorityAllocations(SlotCapacityTable capTable, List<ValidFeed> validFeeds) {
        int k = validFeeds.size();
        List<int[]> priorities = new ArrayList<>();
        BigInteger[] totalWeights = new BigInteger[k];
        Set<SubstanceKey> substances = new java.util.LinkedHashSet<>();
        for (int i = 0; i < k; i++) {
            BigInteger sum = BigInteger.ZERO;
            for (var m : validFeeds.get(i).profile().matter().entrySet()) {
                long amt = m.getValue();
                if (amt > 0L) {
                    sum = sum.add(BigInteger.valueOf(amt));
                    substances.add(m.getKey());
                }
            }
            totalWeights[i] = sum;
        }
        priorities.add(maxYieldSlotAllocation(capTable, totalWeights));
        for (SubstanceKey sub : substances) {
            long[] subWeights = new long[k];
            for (int i = 0; i < k; i++) {
                subWeights[i] = validFeeds.get(i).profile().matter().getOrDefault(sub, 0L);
            }
            priorities.add(maxYieldSlotAllocation(capTable, subWeights));
        }
        return priorities;
    }

    /**
     * Enumerates Pareto-maximal empty-slot distributions {@code s[0..k-1]} with {@code 0 <= s[i] <= maxSlots[i]}
     * and {@code sum(s) <= emptyCount}, always placing exact yield-maximizing {@code priorityAllocs} and the
     * balanced allocation ahead of the bounded DFS cap.
     */
    private static List<int[]> enumerateSlotAllocations(
            int[] maxSlots, int emptyCount, List<int[]> priorityAllocs) {
        int k = maxSlots.length;
        int sumMax = 0;
        for (int m : maxSlots) sumMax += m;
        if (sumMax <= emptyCount) {
            return List.of(maxSlots.clone());
        }
        int maxAllocs = 256;
        List<int[]> result = new ArrayList<>();
        Set<List<Integer>> seen = new HashSet<>();

        // 1. Priority DP yield-maximizing allocations first (e.g. [0,0,6,7] on 13 slots for 36,000 Pigment).
        for (int[] prio : priorityAllocs) {
            if (prio != null && prio.length == k) {
                addAllocation(result, seen, prio);
            }
        }

        // 2. Round-robin balanced allocation (immediately discovers [1,1] for 2+2 and [1,1,1] for 2+2+1).
        int[] balanced = new int[k];
        int left = emptyCount;
        while (left > 0) {
            boolean progressed = false;
            for (int i = 0; i < k && left > 0; i++) {
                if (balanced[i] < maxSlots[i]) {
                    balanced[i]++;
                    left--;
                    progressed = true;
                }
            }
            if (!progressed) break;
        }
        addAllocation(result, seen, balanced);

        // 3. General DFS over all maximal allocations with sum(s) == emptyCount up to maxAllocs,
        //    branching in descending priority order (high-yield feeds first when provided).
        int[] order = new int[k];
        if (!priorityAllocs.isEmpty() && priorityAllocs.getFirst() != null && priorityAllocs.getFirst().length == k) {
            int[] ref = priorityAllocs.getFirst();
            List<Integer> idxList = new ArrayList<>(k);
            for (int i = 0; i < k; i++) idxList.add(i);
            idxList.sort((a, b) -> {
                int cmp = Integer.compare(ref[b], ref[a]);
                return cmp != 0 ? cmp : Integer.compare(a, b);
            });
            for (int i = 0; i < k; i++) order[i] = idxList.get(i);
        } else {
            for (int i = 0; i < k; i++) order[i] = i;
        }
        int[] suffixMax = new int[k + 1];
        for (int i = k - 1; i >= 0; i--) suffixMax[i] = suffixMax[i + 1] + maxSlots[order[i]];
        int[] cur = new int[k];
        dfsSlotAllocations(0, emptyCount, order, maxSlots, suffixMax, cur, result, seen, maxAllocs);
        return result;
    }

    private static void dfsSlotAllocations(
            int pos,
            int remaining,
            int[] order,
            int[] maxSlots,
            int[] suffixMax,
            int[] cur,
            List<int[]> result,
            Set<List<Integer>> seen,
            int limit) {
        if (result.size() >= limit) return;
        int k = order.length;
        if (pos == k) {
            if (remaining == 0) addAllocation(result, seen, cur);
            return;
        }
        int idx = order[pos];
        int minTake = Math.max(0, remaining - suffixMax[pos + 1]);
        int maxTake = Math.min(maxSlots[idx], remaining);
        for (int take = maxTake; take >= minTake && result.size() < limit; take--) {
            cur[idx] = take;
            dfsSlotAllocations(pos + 1, remaining - take, order, maxSlots, suffixMax, cur, result, seen, limit);
        }
        cur[idx] = 0;
    }

    private static void addAllocation(List<int[]> result, Set<List<Integer>> seen, int[] alloc) {
        List<Integer> key = new ArrayList<>(alloc.length);
        for (int v : alloc) key.add(v);
        if (seen.add(key)) result.add(alloc.clone());
    }

    /**
     * Selects the cleanest, placable direct-decomposition subset covering 100% of {@code directDeficit} for
     * {@code targetKey}, considering per-slot capacities across all offered direct IDs (e.g. choosing 1 Sandstone
     * over 1 Sand + 1 Sandstone for 4,000 u Silica, or 2+2+1 across 3 empty Decomposers for 8,000 u Silica).
     */
    private static DirectSubstanceSelection selectDirectSubstanceFeeds(
            long directDeficit,
            SubstanceKey targetKey,
            List<ValidFeed> validFeeds,
            Inventory inv,
            List<MachineBlockEntity> decomposers,
            ChemistryRegistry chemistry) {
        int k = validFeeds.size();
        int[] directIdx = new int[k];
        long[] yieldPerBatch = new long[k];
        int[] directMaxBatches = new int[k];
        int dCount = 0;
        for (int i = 0; i < k; i++) {
            ValidFeed vf = validFeeds.get(i);
            long y = vf.profile().matter().getOrDefault(targetKey, 0L);
            if (y > 0L) {
                directIdx[dCount++] = i;
                yieldPerBatch[i] = y;
                directMaxBatches[i] = vf.requestedCount() / vf.profile().itemCount();
            }
        }
        if (dCount == 0) {
            return new DirectSubstanceSelection(null, false, false);
        }

        SlotCapacityTable capTable = computeSlotCapacities(validFeeds, directMaxBatches, inv, decomposers, chemistry);
        List<int[]> slotAllocs = enumerateSlotAllocations(
                capTable.maxSlots(), capTable.emptyCount(),
                List.of(maxYieldSlotAllocation(capTable, yieldPerBatch)));

        PlannedFeeds bestPlanned = null;
        long bestExcess = Long.MAX_VALUE;
        int bestFeedIds = Integer.MAX_VALUE;
        int bestPlacements = Integer.MAX_VALUE;
        int bestTotalItems = Integer.MAX_VALUE;
        boolean anyMissingInv = false;
        boolean anyNoDecomposer = false;

        int[] itemCountByFeed = new int[k];
        for (int i = 0; i < k; i++) {
            itemCountByFeed[i] = Math.max(1, validFeeds.get(i).profile().itemCount());
        }

        Set<List<Integer>> seenCaps = new HashSet<>();
        for (int[] alloc : slotAllocs) {
            int[] boundBatches = new int[k];
            List<Integer> key = new ArrayList<>(dCount);
            long capMaxYield = 0L;
            for (int d = 0; d < dCount; d++) {
                int idx = directIdx[d];
                int cap = capTable.cap(idx, alloc[idx]);
                boundBatches[idx] = cap;
                key.add(cap);
                capMaxYield = addSat(capMaxYield, mulSat(yieldPerBatch[idx], cap));
            }
            if (!seenCaps.add(key) || capMaxYield < directDeficit) continue;

            // Jointly optimize batch counts across active direct feeds within boundBatches:
            // checks all single-feed solutions first, then runs budget-bounded branch-and-bound
            // (finds e.g. [4,4,1] = 7,000 exact over [15,0,1] = 7,050, or [0,0,0,240] over multi-feed splits).
            int[] optimal = optimizeDirectBatches(
                    directDeficit, directIdx, dCount, boundBatches, yieldPerBatch, itemCountByFeed, capTable);
            if (optimal != null) {
                long optYield = 0L;
                int optFeedIds = 0;
                for (int d = 0; d < dCount; d++) {
                    int idx = directIdx[d];
                    if (optimal[idx] > 0) {
                        optFeedIds++;
                        optYield = Math.addExact(optYield, Math.multiplyExact(yieldPerBatch[idx], (long) optimal[idx]));
                    }
                }
                if (optYield >= directDeficit) {
                    if (!hasUsableInventoryForAll(inv, validFeeds, optimal, chemistry)) {
                        anyMissingInv = true;
                    } else {
                        List<FeedRequest> requests = buildFeedRequests(validFeeds, optimal);
                        PlannedFeeds planned = planFeedsAndPlacements(inv, decomposers, requests, chemistry);
                        if (planned == null) {
                            anyNoDecomposer = true;
                        } else {
                            long excess = optYield - directDeficit;
                            int placements = planned.placements().size();
                            int totalItems = planned.feeds().stream().mapToInt(FeedStack::count).sum();
                            boolean better = bestPlanned == null
                                    || excess < bestExcess
                                    || (excess == bestExcess && (optFeedIds < bestFeedIds
                                            || (optFeedIds == bestFeedIds && (placements < bestPlacements
                                                    || (placements == bestPlacements && totalItems < bestTotalItems)))));
                            if (better) {
                                bestPlanned = planned;
                                bestExcess = excess;
                                bestFeedIds = optFeedIds;
                                bestPlacements = placements;
                                bestTotalItems = totalItems;
                            }
                        }
                    }
                }
            }
        }

        // If no slot-bounded allocation could cover directDeficit, check unrestricted offered quantities so
        // no_decomposer vs missing_inventory is reported accurately (e.g. 8,000 Silica on only 2 Decomposers).
        if (bestPlanned == null && !anyNoDecomposer) {
            long totalOffered = 0L;
            long totalOwned = 0L;
            for (int d = 0; d < dCount; d++) {
                int idx = directIdx[d];
                ValidFeed vf = validFeeds.get(idx);
                int safeBatch = Math.max(1, vf.profile().itemCount());
                totalOffered = addSat(totalOffered, mulSat(yieldPerBatch[idx], directMaxBatches[idx]));
                long ownedItems = 0L;
                for (ResourceGroup g : usableGroups(inv, vf.item(), safeBatch, chemistry)) {
                    ownedItems += g.usable();
                }
                int ownedBatches = (int) Math.min(directMaxBatches[idx], ownedItems / safeBatch);
                totalOwned = addSat(totalOwned, mulSat(yieldPerBatch[idx], ownedBatches));
            }
            if (totalOwned >= directDeficit) {
                anyNoDecomposer = true;
            } else if (totalOffered >= directDeficit) {
                anyMissingInv = true;
            }
        }
        return new DirectSubstanceSelection(bestPlanned, anyMissingInv, anyNoDecomposer);
    }

    private static final class DirectOptState {
        int @Nullable [] bestBatches;
        long bestExcess = Long.MAX_VALUE;
        int bestIds = Integer.MAX_VALUE;
        int bestSlots = Integer.MAX_VALUE;
        int bestItems = Integer.MAX_VALUE;
        int budget = 16_384;

        void consider(int[] candidate, long excess, int ids, int slots, int items) {
            boolean better = bestBatches == null
                    || excess < bestExcess
                    || (excess == bestExcess && (ids < bestIds
                            || (ids == bestIds && (slots < bestSlots
                                    || (slots == bestSlots && items < bestItems)))));
            if (better) {
                bestBatches = candidate.clone();
                bestExcess = excess;
                bestIds = ids;
                bestSlots = slots;
                bestItems = items;
            }
        }
    }

    /**
     * Jointly optimizes direct-feed batch counts over active direct feeds ({@code n <= 4}) within {@code boundBatches},
     * minimizing {@code (excessYield, distinctFeedIds, minEmptySlots, totalItems)}.
     * Evaluates every single-feed solution first (immediately returning when exact 1-feed coverage exists), then
     * runs a budget-bounded ({@code 16,384} inner nodes) descending-yield branch-and-bound search.
     */
    private static int @Nullable [] optimizeDirectBatches(
            long directDeficit,
            int[] directIdx,
            int dCount,
            int[] boundBatches,
            long[] yieldPerBatch,
            int[] itemCountByFeed,
            SlotCapacityTable capTable) {
        List<Integer> active = new ArrayList<>(dCount);
        for (int d = 0; d < dCount; d++) {
            int idx = directIdx[d];
            if (boundBatches[idx] > 0 && yieldPerBatch[idx] > 0L) active.add(idx);
        }
        if (active.isEmpty()) return null;
        active.sort((a, b) -> {
            int cmp = Long.compare(yieldPerBatch[b], yieldPerBatch[a]);
            if (cmp != 0) return cmp;
            cmp = Integer.compare(itemCountByFeed[a], itemCountByFeed[b]);
            return cmp != 0 ? cmp : Integer.compare(a, b);
        });
        int n = active.size();
        int[] order = new int[n];
        for (int i = 0; i < n; i++) order[i] = active.get(i);

        long[] suffixMax = new long[n + 1];
        for (int i = n - 1; i >= 0; i--) {
            int idx = order[i];
            suffixMax[i] = addSat(suffixMax[i + 1], mulSat(yieldPerBatch[idx], boundBatches[idx]));
        }
        if (suffixMax[0] < directDeficit) return null;

        DirectOptState state = new DirectOptState();
        // Always evaluate every single-feed cover before consuming DFS budget so a clean 1-feed solution
        // (e.g. 240 orange dye in 4 slots) is never missed behind equal-yield multi-feed branches.
        int[] single = new int[boundBatches.length];
        for (int i = 0; i < n; i++) {
            int idx = order[i];
            long y = yieldPerBatch[idx];
            long bLong = (directDeficit - 1L) / y + 1L;
            if (bLong <= boundBatches[idx] && bLong <= Long.MAX_VALUE / y) {
                int b = (int) bLong;
                long excess = Math.multiplyExact(y, bLong) - directDeficit;
                single[idx] = b;
                state.consider(
                        single,
                        excess,
                        1,
                        capTable.minEmptySlots(idx, b),
                        b * itemCountByFeed[idx]);
                single[idx] = 0;
            }
        }
        if (state.bestExcess == 0L && state.bestIds == 1) {
            return state.bestBatches;
        }

        int[] cur = new int[boundBatches.length];
        searchDirectOptimal(0, directDeficit, 0, 0, 0, order, boundBatches, yieldPerBatch, itemCountByFeed,
                suffixMax, capTable, cur, state);
        return state.bestBatches;
    }

    private static void searchDirectOptimal(
            int pos,
            long rem,
            int curIds,
            int curSlots,
            int curItems,
            int[] order,
            int[] boundBatches,
            long[] yieldPerBatch,
            int[] itemCountByFeed,
            long[] suffixMax,
            SlotCapacityTable capTable,
            int[] cur,
            DirectOptState state) {
        int n = order.length;
        if (rem <= 0L) {
            state.consider(cur, -rem, curIds, curSlots, curItems);
            return;
        }
        if (state.bestExcess == 0L && curIds >= state.bestIds) {
            return;
        }
        if (pos == n - 1) {
            int idx = order[pos];
            long y = yieldPerBatch[idx];
            long bLong = (rem - 1L) / y + 1L;
            if (bLong > boundBatches[idx] || bLong > Long.MAX_VALUE / y) return;
            int b = (int) bLong;
            long excess = Math.multiplyExact(y, bLong) - rem;
            cur[idx] = b;
            state.consider(
                    cur,
                    excess,
                    curIds + (b > 0 ? 1 : 0),
                    curSlots + (b > 0 ? capTable.minEmptySlots(idx, b) : 0),
                    curItems + b * itemCountByFeed[idx]);
            cur[idx] = 0;
            return;
        }
        if (--state.budget < 0) return;

        int idx = order[pos];
        long y = yieldPerBatch[idx];
        long nextMax = suffixMax[pos + 1];
        long minBLong = rem <= nextMax ? 0L : (rem - nextMax - 1L) / y + 1L;
        long maxBLong = Math.min(boundBatches[idx], (rem - 1L) / y + 1L);
        if (minBLong > maxBLong) return;

        for (int b = (int) maxBLong; b >= (int) minBLong; b--) {
            if (state.budget < 0) break;
            if (b > 0 && b > Long.MAX_VALUE / y) continue;
            long nextRem = rem - Math.multiplyExact(y, (long) b);
            if (nextRem <= 0L && -nextRem > state.bestExcess) continue;
            cur[idx] = b;
            searchDirectOptimal(
                    pos + 1,
                    nextRem,
                    curIds + (b > 0 ? 1 : 0),
                    curSlots + (b > 0 ? capTable.minEmptySlots(idx, b) : 0),
                    curItems + b * itemCountByFeed[idx],
                    order, boundBatches, yieldPerBatch, itemCountByFeed, suffixMax, capTable, cur, state);
        }
        cur[idx] = 0;
    }

    /**
     * Shrinks {@code startBatches} along each active feed in reverse or forward order to a minimal whole-batch
     * vector that keeps {@code planner} executable.
     */
    private static SelectedFeeds shrinkExecutableCandidate(
            Map<SubstanceKey, Long> baseStock,
            List<ValidFeed> validFeeds,
            int[] startBatches,
            TerminalBatchPlanner.PlanResult startPlan,
            java.util.function.Function<Map<SubstanceKey, Long>, TerminalBatchPlanner.PlanResult> planner,
            boolean reverse) {
        int k = validFeeds.size();
        int[] chosen = startBatches.clone();
        TerminalBatchPlanner.PlanResult chosenPlan = startPlan;
        for (int step = 0; step < k; step++) {
            int i = reverse ? (k - 1 - step) : step;
            if (chosen[i] <= 0) continue;
            int orig = chosen[i];
            chosen[i] = 0;
            TerminalBatchPlanner.PlanResult zeroPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, chosen));
            if (zeroPlan.executable()) {
                chosenPlan = zeroPlan;
                continue;
            }
            if (orig <= 16) {
                int best = orig;
                for (int cand = 1; cand < orig; cand++) {
                    chosen[i] = cand;
                    TerminalBatchPlanner.PlanResult tryPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, chosen));
                    if (tryPlan.executable()) {
                        best = cand;
                        chosenPlan = tryPlan;
                        break;
                    }
                }
                chosen[i] = best;
                continue;
            }
            int lo = 1;
            int hi = orig;
            chosen[i] = orig;
            while (lo < hi) {
                int mid = lo + (hi - lo) / 2;
                chosen[i] = mid;
                TerminalBatchPlanner.PlanResult tryPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, chosen));
                if (tryPlan.executable()) {
                    hi = mid;
                    chosenPlan = tryPlan;
                } else {
                    lo = mid + 1;
                }
            }
            chosen[i] = hi;
        }
        return new SelectedFeeds(chosen, chosenPlan);
    }

    /**
     * Authoritatively selects a minimal whole-batch allocation {@code 0 <= b[i] <= availBatches[i]} over the
     * validated offered feeds ({@code k <= RouteJobPayload.MAX_FEEDS = 4}) that is simultaneously chemically
     * executable via {@code planner}, owned in {@code inv}, and placable in {@code decomposers}.
     * Evaluates the preferred full-set reduction first, then falls back across Pareto-maximal empty-slot
     * allocations (discovering capacity-bounded splits such as 2+2 across 2 Decomposers) and strict non-empty
     * ID subsets with both shrink directions.
     */
    private static ResolvedFeedPlan selectExecutableAndPlacableFeeds(
            Map<SubstanceKey, Long> baseStock,
            List<ValidFeed> validFeeds,
            int[] baseUsedBatches,
            int[] availBatches,
            java.util.function.Function<Map<SubstanceKey, Long>, TerminalBatchPlanner.PlanResult> planner,
            Inventory inv,
            List<MachineBlockEntity> decomposers,
            ChemistryRegistry chemistry) {
        int k = validFeeds.size();
        int[] active = new int[k];
        int activeCount = 0;
        for (int i = 0; i < k; i++) {
            if (availBatches[i] > 0) active[activeCount++] = i;
        }
        if (activeCount == 0) {
            return new ResolvedFeedPlan(planner.apply(baseStock), null, null);
        }

        boolean anyMissingInv = false;
        boolean anyNoDecomposer = false;

        // 1. Fast path: test full offered vector first, then try reverse and forward shrinkage with placement check.
        int[] fullVec = new int[k];
        for (int a = 0; a < activeCount; a++) {
            int idx = active[a];
            fullVec[idx] = availBatches[idx];
        }
        TerminalBatchPlanner.PlanResult fullPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, fullVec));
        if (fullPlan.executable()) {
            for (int dir = 0; dir < 2; dir++) {
                SelectedFeeds shrunk = shrinkExecutableCandidate(baseStock, validFeeds, fullVec, fullPlan, planner, dir == 0);
                int[] total = sumBatches(baseUsedBatches, shrunk.batches());
                List<FeedRequest> reqs = buildFeedRequests(validFeeds, total);
                if (reqs.isEmpty()) continue;
                if (!hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                    anyMissingInv = true;
                    continue;
                }
                PlannedFeeds planned = planFeedsAndPlacements(inv, decomposers, reqs, chemistry);
                if (planned != null) {
                    return new ResolvedFeedPlan(shrunk.plan(), planned, null);
                }
                anyNoDecomposer = true;
            }
        }

        // 2. Capacity-aware empty-slot allocations across offered feeds (handles 2+2 across 2 slots, etc.).
        //    Only needed for active feeds when baseUsedBatches is empty (or within remaining empty slots).
        SlotCapacityTable capTable = computeSlotCapacities(validFeeds, availBatches, inv, decomposers, chemistry);
        List<int[]> slotAllocs = enumerateSlotAllocations(
                capTable.maxSlots(), capTable.emptyCount(),
                matterYieldPriorityAllocations(capTable, validFeeds));
        Set<List<Integer>> seenCapVecs = new HashSet<>();
        for (int[] alloc : slotAllocs) {
            int[] capVec = new int[k];
            List<Integer> key = new ArrayList<>(k);
            boolean anyPos = false;
            for (int i = 0; i < k; i++) {
                capVec[i] = capTable.cap(i, alloc[i]);
                if (capVec[i] > 0) anyPos = true;
                key.add(capVec[i]);
            }
            if (!anyPos || !seenCapVecs.add(key)) continue;

            TerminalBatchPlanner.PlanResult capPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, capVec));
            if (capPlan.executable()) {
                for (int dir = 0; dir < 2; dir++) {
                    SelectedFeeds shrunk = shrinkExecutableCandidate(baseStock, validFeeds, capVec, capPlan, planner, dir == 0);
                    int[] total = sumBatches(baseUsedBatches, shrunk.batches());
                    List<FeedRequest> reqs = buildFeedRequests(validFeeds, total);
                    if (reqs.isEmpty()) continue;
                    if (!hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                        anyMissingInv = true;
                        continue;
                    }
                    PlannedFeeds planned = planFeedsAndPlacements(inv, decomposers, reqs, chemistry);
                    if (planned != null) {
                        return new ResolvedFeedPlan(shrunk.plan(), planned, null);
                    }
                    anyNoDecomposer = true;
                }
            }
        }

        // 3. Fallback across strict non-empty ID subsets (in case an extra feed distracted recipe scoring).
        if (activeCount > 1) {
            int fullMask = (1 << activeCount) - 1;
            for (int size = 1; size < activeCount; size++) {
                for (int mask = 1; mask < fullMask; mask++) {
                    if (Integer.bitCount(mask) != size) continue;
                    int[] candVec = new int[k];
                    for (int a = 0; a < activeCount; a++) {
                        if ((mask & (1 << a)) != 0) {
                            candVec[active[a]] = availBatches[active[a]];
                        }
                    }
                    TerminalBatchPlanner.PlanResult subPlan = planner.apply(stockWithFeeds(baseStock, validFeeds, candVec));
                    if (!subPlan.executable()) continue;
                    for (int dir = 0; dir < 2; dir++) {
                        SelectedFeeds shrunk = shrinkExecutableCandidate(baseStock, validFeeds, candVec, subPlan, planner, dir == 0);
                        int[] total = sumBatches(baseUsedBatches, shrunk.batches());
                        List<FeedRequest> reqs = buildFeedRequests(validFeeds, total);
                        if (reqs.isEmpty()) continue;
                        if (!hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                            anyMissingInv = true;
                            continue;
                        }
                        PlannedFeeds planned = planFeedsAndPlacements(inv, decomposers, reqs, chemistry);
                        if (planned != null) {
                            return new ResolvedFeedPlan(shrunk.plan(), planned, null);
                        }
                        anyNoDecomposer = true;
                    }
                }
            }
        }

        if (anyNoDecomposer) {
            return new ResolvedFeedPlan(fullPlan, null, "message.rematter.route.no_decomposer");
        }
        if (anyMissingInv) {
            return new ResolvedFeedPlan(fullPlan, null, "message.rematter.route.missing_inventory");
        }
        return new ResolvedFeedPlan(fullPlan, null, null);
    }

    private static Set<String> circularSet(ChemistryRegistry chemistry, TerminalBatchPlanner.TargetKind kind, String targetId) {
        Set<String> set = new HashSet<>();
        if (kind != TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM || targetId.isEmpty()) return set;
        set.add(targetId);
        String canonical = chemistry.synthesisPolicy().canonicalTarget(targetId);
        set.add(canonical);
        ResearchData.current().forItem(targetId).ifPresent(f -> set.addAll(f.items()));
        ResearchData.current().forItem(canonical).ifPresent(f -> set.addAll(f.items()));
        chemistry.profile(targetId).ifPresent(targetProfile -> {
            for (MaterialProfile p : chemistry.profiles()) {
                if (SynthesisRoutePlanner.isExactMultiple(p.matter(), targetProfile.matter())) {
                    set.add(p.itemId());
                }
            }
        });
        return set;
    }

    private static Component statusMessage(TerminalBatchPlanner.Status status) {
        return switch (status) {
            case REQUIRES_OPEN_AIR -> Component.translatable("status.rematter.requires_open_air");
            case REQUIRES_CATALYST -> Component.translatable("status.rematter.requires_catalyst");
            case REQUIRES_PROBE_TARGET -> Component.translatable("status.rematter.requires_probe_target");
            default -> Component.translatable("screen.rematter.terminal.request.status." + status.name().toLowerCase(Locale.ROOT));
        };
    }
}
