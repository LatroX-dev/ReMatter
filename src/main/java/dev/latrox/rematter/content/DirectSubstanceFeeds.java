package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.RouteFeedCapacity.SlotCapacityTable;
import dev.latrox.rematter.content.RouteFeedPlacement.FeedRequest;
import dev.latrox.rematter.content.RouteFeedPlacement.FeedStack;
import dev.latrox.rematter.content.RouteFeedPlacement.PlannedFeeds;
import dev.latrox.rematter.content.RouteFeedPlacement.ResourceGroup;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.entity.player.Inventory;
import org.jspecify.annotations.Nullable;

/** Finds a minimal inventory feed covering a substance request without further processing. */
final class DirectSubstanceFeeds {
    private DirectSubstanceFeeds() {}

    record DirectSubstanceSelection(
            @Nullable PlannedFeeds plannedFeeds,
            boolean anyMissingInventory,
            boolean anyNoDecomposer) {}

    private static long addSat(long a, long b) {
        long r = a + b;
        return ((a ^ r) & (b ^ r)) < 0L ? Long.MAX_VALUE : r;
    }

    private static long mulSat(long a, long b) {
        if (a <= 0L || b <= 0L) return 0L;
        return a > Long.MAX_VALUE / b ? Long.MAX_VALUE : a * b;
    }

    /**
     * Selects the cleanest, placeable direct-decomposition subset covering 100% of {@code directDeficit} for
     * {@code targetKey}, considering per-slot capacities across all offered direct IDs (e.g. choosing 1 Sandstone
     * over 1 Sand + 1 Sandstone for 4,000 u Silica, or 2+2+1 across 3 empty Decomposers for 8,000 u Silica).
     */
    static DirectSubstanceSelection select(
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

        SlotCapacityTable capTable = RouteFeedCapacity.compute(validFeeds, directMaxBatches, inv, decomposers, chemistry);
        List<int[]> slotAllocs = RouteFeedCapacity.enumerate(
                capTable.maxSlots(), capTable.emptyCount(),
                List.of(RouteFeedCapacity.maxYield(capTable, yieldPerBatch)));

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
                    if (!RouteFeedPlacement.hasUsableInventoryForAll(inv, validFeeds, optimal, chemistry)) {
                        anyMissingInv = true;
                    } else {
                        List<FeedRequest> requests = RouteFeedPlacement.buildFeedRequests(validFeeds, optimal);
                        PlannedFeeds planned = RouteFeedPlacement.plan(inv, decomposers, requests, chemistry);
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
                for (ResourceGroup g : RouteFeedPlacement.usableGroups(inv, vf.item(), safeBatch, chemistry)) {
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
}
