package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.RouteFeedCapacity.SlotCapacityTable;
import dev.latrox.rematter.content.RouteFeedPlacement.FeedRequest;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.Nullable;

/** Selects whole-batch feed amounts that fit the available slots and support an executable job. */
final class RouteFeedSelection {
    private RouteFeedSelection() {}

    private record SelectedFeeds(int[] batches, TerminalBatchPlanner.PlanResult plan) {}

    record ResolvedFeedPlan(
            TerminalBatchPlanner.@Nullable PlanResult plan,
            @Nullable PlannedFeeds plannedFeeds,
            @Nullable String failureMessageKey) {}

    static TerminalBatchPlanner.NetworkContext withStock(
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

    static Map<SubstanceKey, Long> stockWithFeeds(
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

    static int[] sumBatches(int[] base, int[] added) {
        int[] total = new int[base.length];
        for (int i = 0; i < base.length; i++) {
            total[i] = base[i] + added[i];
        }
        return total;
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
     * executable via {@code planner}, owned in {@code inv}, and placeable in {@code decomposers}.
     * Evaluates the preferred full-set reduction first, then falls back across Pareto-maximal empty-slot
     * allocations (discovering capacity-bounded splits such as 2+2 across 2 Decomposers) and strict non-empty
     * ID subsets with both shrink directions.
     */
    static ResolvedFeedPlan selectExecutable(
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
                List<FeedRequest> reqs = RouteFeedPlacement.buildFeedRequests(validFeeds, total);
                if (reqs.isEmpty()) continue;
                if (!RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                    anyMissingInv = true;
                    continue;
                }
                PlannedFeeds planned = RouteFeedPlacement.plan(inv, decomposers, reqs, chemistry);
                if (planned != null) {
                    return new ResolvedFeedPlan(shrunk.plan(), planned, null);
                }
                anyNoDecomposer = true;
            }
        }

        // 2. Capacity-aware empty-slot allocations across offered feeds (handles 2+2 across 2 slots, etc.).
        //    Only needed for active feeds when baseUsedBatches is empty (or within remaining empty slots).
        SlotCapacityTable capTable = RouteFeedCapacity.compute(validFeeds, availBatches, inv, decomposers, chemistry);
        List<int[]> slotAllocs = RouteFeedCapacity.enumerate(
                capTable.maxSlots(), capTable.emptyCount(),
                RouteFeedCapacity.priorities(capTable, validFeeds));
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
                    List<FeedRequest> reqs = RouteFeedPlacement.buildFeedRequests(validFeeds, total);
                    if (reqs.isEmpty()) continue;
                    if (!RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                        anyMissingInv = true;
                        continue;
                    }
                    PlannedFeeds planned = RouteFeedPlacement.plan(inv, decomposers, reqs, chemistry);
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
                        List<FeedRequest> reqs = RouteFeedPlacement.buildFeedRequests(validFeeds, total);
                        if (reqs.isEmpty()) continue;
                        if (!RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, total, chemistry)) {
                            anyMissingInv = true;
                            continue;
                        }
                        PlannedFeeds planned = RouteFeedPlacement.plan(inv, decomposers, reqs, chemistry);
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
}
