package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.RouteFeedPlacement.ResourceGroup;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Computes whole-batch slot capacities and prioritizes the highest-yield feasible allocations. */
final class RouteFeedCapacity {
    private RouteFeedCapacity() {}

    record SlotCapacityTable(int[][] caps, int[] maxSlots, int emptyCount) {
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
    static SlotCapacityTable compute(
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
            List<ResourceGroup> groups = RouteFeedPlacement.usableGroups(inv, vf.item(), safeBatch, chemistry);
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

            // Phase 2: greedy maximum-fit fill across empty Decomposer slots (matching RouteFeedPlacement.placeMultiGroup(false)).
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

    /**
     * Exact overflow-safe knapsack DP over empty Decomposer slots computing a slot allocation {@code s[0..k-1]} with
     * {@code sum(s) <= emptyCount} that globally maximizes {@code sum(weightPerBatch[i] * cap(i, s[i]))}.
     */
    static int[] maxYield(SlotCapacityTable capTable, long[] weightPerBatch) {
        BigInteger[] weights = new BigInteger[weightPerBatch.length];
        for (int i = 0; i < weightPerBatch.length; i++) {
            weights[i] = BigInteger.valueOf(Math.max(0L, weightPerBatch[i]));
        }
        return maxYield(capTable, weights);
    }

    private static int[] maxYield(SlotCapacityTable capTable, BigInteger[] weightPerBatch) {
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
    static List<int[]> priorities(SlotCapacityTable capTable, List<ValidFeed> validFeeds) {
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
        priorities.add(maxYield(capTable, totalWeights));
        for (SubstanceKey sub : substances) {
            long[] subWeights = new long[k];
            for (int i = 0; i < k; i++) {
                subWeights[i] = validFeeds.get(i).profile().matter().getOrDefault(sub, 0L);
            }
            priorities.add(maxYield(capTable, subWeights));
        }
        return priorities;
    }

    /**
     * Enumerates Pareto-maximal empty-slot distributions {@code s[0..k-1]} with {@code 0 <= s[i] <= maxSlots[i]}
     * and {@code sum(s) <= emptyCount}, always placing exact yield-maximizing {@code priorityAllocs} and the
     * balanced allocation ahead of the bounded DFS cap.
     */
    static List<int[]> enumerate(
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
}
