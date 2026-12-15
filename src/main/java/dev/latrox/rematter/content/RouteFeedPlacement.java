package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.content.RouteJobValidation.ValidFeed;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/** Simulates compatible inventory groups and whole batches in occupied and empty decomposer slots. */
final class RouteFeedPlacement {
    private RouteFeedPlacement() {}

    record FeedRequest(Item item, int batchSize, int exactItems) {}

    record ResourceGroup(ItemResource resource, int usable) {}

    record FeedStack(ItemResource resource, int count, int batchSize) {}

    record SlotPlacement(MachineBlockEntity decomposer, ItemResource resource, int count) {}

    record PlannedFeeds(List<FeedStack> feeds, List<SlotPlacement> placements) {
        int totalItems() {
            return feeds.stream().mapToInt(FeedStack::count).sum();
        }
    }

    static List<ResourceGroup> usableGroups(Inventory inv, Item item, int batchSize, ChemistryRegistry chemistry) {
        int safeBatch = Math.max(1, batchSize);
        Map<ItemResource, Integer> byResource = new LinkedHashMap<>();
        int limit = Math.min(Inventory.INVENTORY_SIZE, inv.getContainerSize());
        for (int i = 0; i < limit; i++) {
            ItemStack st = inv.getItem(i);
            if (!st.isEmpty() && st.is(item) && RouteJobValidation.isCleanFeedStack(st, chemistry)) {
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

    static boolean hasUsableFeedInventory(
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
    static @Nullable PlannedFeeds plan(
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

    static boolean placeMultiGroup(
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

    static List<FeedRequest> buildFeedRequests(List<ValidFeed> validFeeds, int[] totalBatches) {
        List<FeedRequest> requests = new ArrayList<>();
        for (int i = 0; i < validFeeds.size(); i++) {
            int used = totalBatches[i];
            if (used <= 0) continue;
            ValidFeed vf = validFeeds.get(i);
            requests.add(new FeedRequest(vf.item(), vf.profile().itemCount(), used * vf.profile().itemCount()));
        }
        return requests;
    }

    static boolean hasUsableInventoryForAll(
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
}
