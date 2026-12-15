package dev.latrox.rematter.content.planning;

import static dev.latrox.rematter.content.SynthesisRoutePlanner.MAX_DEPTH;
import static dev.latrox.rematter.content.SynthesisRoutePlanner.isFeedstockCandidate;

import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineRouting;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Context;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RouteKind;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.planning.FeedstockIndex.ItemGroup;
import dev.latrox.rematter.content.planning.RouteSources.Rep;
import dev.latrox.rematter.network.RouteJobPayload;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Simulates direct inventory use and bounded reaction chains using the items the player carries. */
final class InventoryRoutes {
    private InventoryRoutes() {}

    static Optional<AcquisitionRoute> direct(
            Context ctx, RouteTarget target) {
        if (ctx.playerInventory().isEmpty()) return Optional.empty();

        Map<SubstanceKey, Long> remaining = new TreeMap<>(target.needed());
        List<FeedstockUse> feeds = new ArrayList<>();
        Map<SubstanceKey, Long> surplus = new TreeMap<>();
        long decompEnergy = 0L;
        int decompTicks = 0;
        BigInteger totalUseful = BigInteger.ZERO;
        BigInteger totalRaw = BigInteger.ZERO;
        Set<String> usedItemIds = new HashSet<>();

        try {
            // Greedily pick best non-circular items currently in the player's inventory
            while (!remaining.isEmpty()) {
                Set<SubstanceKey> remKeys = remaining.keySet();
                ItemGroup bestGroup = null;
                Rep bestRep = null;
                double bestScore = Double.NEGATIVE_INFINITY;
                for (var entry : ctx.playerInventory().entrySet()) {
                    String itemId = entry.getKey();
                    int owned = entry.getValue();
                    if (owned <= 0 || usedItemIds.contains(itemId) || target.excluded().contains(itemId)) continue;
                    if (!isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), itemId)) continue;
                    MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
                    if (profile == null || owned < profile.itemCount() || profile.matter().size() > 4) continue;
                    int covered = 0;
                    for (SubstanceKey k : remKeys) {
                        if (profile.matter().containsKey(k)) covered++;
                    }
                    if (covered == 0) continue;
                    BigInteger totalMatter = RouteAccounting.sumMatterExact(profile.matter());
                    BigInteger useful = BigInteger.ZERO;
                    int unwantedExotic = 0;
                    for (var m : profile.matter().entrySet()) {
                        if (remKeys.contains(m.getKey())) {
                            if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                        } else if (FeedstockIndex.isExoticSubstance(m.getKey())) {
                            unwantedExotic++;
                        }
                    }
                    if (unwantedExotic > 0) continue;
                    double purity = RouteAccounting.purityDoubleExact(useful, totalMatter);
                    double score = covered * 180.0 + purity * 1.5 - (profile.decompositionEnergy() / 4000.0);
                    if (score > bestScore) {
                        bestScore = score;
                        bestGroup = new ItemGroup(profile.itemCount(), profile.matter(), totalMatter,
                                profile.decompositionEnergy(), profile.ticks(), List.of(itemId));
                        bestRep = new Rep(itemId, 0, List.of(itemId), true, owned);
                    }
                }
                if (bestGroup == null || bestRep == null) break;
                usedItemIds.add(bestRep.id());

                int cappedOwned = Math.min(bestRep.ownedCount(), RouteJobPayload.FeedEntry.MAX_FEED_COUNT);
                int maxOwnedBatches = cappedOwned / bestGroup.itemCount();
                int neededBatches = 0;
                for (var e : remaining.entrySet()) {
                    long yield = bestGroup.matter().getOrDefault(e.getKey(), 0L);
                    if (yield > 0L) {
                        neededBatches = Math.max(neededBatches, (int) Math.min(Integer.MAX_VALUE, RouteAccounting.ceilDiv(e.getValue(), yield)));
                    }
                }
                int useBatches = Math.min(maxOwnedBatches, Math.max(1, neededBatches));
                if (useBatches <= 0) break;

                int useItems = Math.multiplyExact(useBatches, bestGroup.itemCount());
                long eCost = Math.multiplyExact(bestGroup.energy(), (long) useBatches);
                int tCost = Math.multiplyExact(bestGroup.ticks(), useBatches);
                feeds.add(new FeedstockUse(false, bestRep.id(), useItems, 0, List.of(bestRep.id()),
                        useBatches, eCost, tCost, true, bestRep.ownedCount()));
                decompEnergy = Math.addExact(decompEnergy, eCost);
                decompTicks = Math.addExact(decompTicks, tCost);
                for (var m : bestGroup.matter().entrySet()) {
                    long produced = Math.multiplyExact(m.getValue(), (long) useBatches);
                    totalRaw = totalRaw.add(BigInteger.valueOf(produced));
                    long need = remaining.getOrDefault(m.getKey(), 0L);
                    long consumed = Math.min(need, produced);
                    totalUseful = totalUseful.add(BigInteger.valueOf(consumed));
                    if (need > consumed) remaining.put(m.getKey(), need - consumed);
                    else remaining.remove(m.getKey());
                    long extra = produced - consumed;
                    if (extra > 0L) surplus.merge(m.getKey(), extra, Math::addExact);
                }
            }

            if (feeds.isEmpty()) return Optional.empty();
            // If only liquid water remains missing, check if water fluid can cover it cleanly (note as fluid target.needed())
            boolean allCovered = remaining.isEmpty();
            if (!allCovered && remaining.size() == 1 && remaining.containsKey(SubstanceKey.of("rematter:water", Phase.LIQUID))) {
                var waterFluid = ctx.chemistry().fluidProfile("minecraft:water").orElse(null);
                if (waterFluid != null && ctx.fluidExists().test("minecraft:water")) {
                    long wNeed = remaining.get(SubstanceKey.of("rematter:water", Phase.LIQUID));
                    long wYield = waterFluid.matter().getOrDefault(SubstanceKey.of("rematter:water", Phase.LIQUID), 1000L);
                    if (wYield <= 0L) return Optional.empty();
                    int wBatches = Math.toIntExact(RouteAccounting.ceilDiv(wNeed, wYield));
                    long wEnergy = Math.multiplyExact(waterFluid.decompositionEnergy(), (long) wBatches);
                    int wTicks = Math.multiplyExact(waterFluid.ticks(), wBatches);
                    long wProduced = Math.multiplyExact(wYield, (long) wBatches);
                    feeds.add(new FeedstockUse(true, "minecraft:water", Math.multiplyExact(wBatches, waterFluid.amount()), 0,
                            List.of("minecraft:water"), wBatches, wEnergy, wTicks, false, 0));
                    decompEnergy = Math.addExact(decompEnergy, wEnergy);
                    decompTicks = Math.addExact(decompTicks, wTicks);
                    totalRaw = totalRaw.add(BigInteger.valueOf(wProduced));
                    totalUseful = totalUseful.add(BigInteger.valueOf(wNeed));
                    long extra = wProduced - wNeed;
                    if (extra > 0L) surplus.merge(SubstanceKey.of("rematter:water", Phase.LIQUID), extra, Math::addExact);
                    remaining.clear();
                    allCovered = true;
                }
            }

            List<ProcessStep> steps = new ArrayList<>();
            int totalDecompBatches = RouteAccounting.sumFeedBatchesExact(feeds);
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose", totalDecompBatches, decompEnergy, decompTicks, 0, "", ""));
            target.appendSynthesisStep(steps);
            int purity = RouteAccounting.purityPercentExact(totalUseful, totalRaw, 100);
            String noteKey = allCovered ? "screen.rematter.route.note.inv_full" : "screen.rematter.route.note.inv_partial";
            return Optional.of(new AcquisitionRoute(
                    RouteKind.INVENTORY,
                    "screen.rematter.route.tag.inventory",
                    feeds, steps, surplus,
                    Math.addExact(decompEnergy, target.energy()),
                    Math.addExact(decompTicks, target.ticks()),
                    purity,
                    allCovered,
                    false,
                    0,
                    target.pressure(),
                    noteKey));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /**
     * Builds a fully covered inventory + chemical process chain when direct bag decomposition alone cannot satisfy
     * the outstanding requirement. Supports both mixed direct+chain routes (e.g. Sand + Dirt for 2,000 Silica) and
     * intermediate feedstocks carried in the bag (e.g. Sand -> Silica -> Silicon via Silica Electrolysis).
     * Never falls back to environment extractors or fluid feeds so partial inventory coverage remains unfeedable.
     */
    static Optional<AcquisitionRoute> chain(
            Context ctx, FeedstockIndex idx, RouteTarget target) {
        if (ctx.playerInventory().isEmpty() || target.needed().isEmpty()) return Optional.empty();

        Map<String, Integer> bagRemaining = new LinkedHashMap<>();
        for (var entry : ctx.playerInventory().entrySet()) {
            String itemId = entry.getKey();
            int owned = entry.getValue();
            if (owned <= 0 || target.excluded().contains(itemId)) continue;
            if (!isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), itemId)) continue;
            MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
            if (profile == null || owned < profile.itemCount() || profile.matter().size() > 4) continue;
            int cappedOwned = Math.min(owned, RouteJobPayload.FeedEntry.MAX_FEED_COUNT);
            if (cappedOwned >= profile.itemCount()) {
                bagRemaining.put(itemId, cappedOwned);
            }
        }
        if (bagRemaining.isEmpty()) return Optional.empty();

        Map<SubstanceKey, Long> remaining = new TreeMap<>(target.needed());
        Map<SubstanceKey, Long> virtualStock = new HashMap<>();
        if (!target.deficit().isEmpty()) {
            for (var entry : ctx.networkStock().entrySet()) {
                long have = entry.getValue();
                long reservedForTopLevel = Math.min(have, target.required().getOrDefault(entry.getKey(), 0L));
                long freeStock = have - reservedForTopLevel;
                if (freeStock > 0L) virtualStock.put(entry.getKey(), freeStock);
            }
        }
        Map<String, Integer> usedBatchesByItem = new LinkedHashMap<>();
        LinkedHashMap<String, ProcessStep> mergedSteps = new LinkedHashMap<>();
        int maxProcessSteps = (target.kind() == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM
                || target.kind() == TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID)
                ? TerminalBatchPlanner.MAX_STEPS - 1
                : TerminalBatchPlanner.MAX_STEPS;
        int[] maxField = {0};
        int[] budget = {128};

        try {
            // Phase 1: consume direct non-circular feedstocks from the player's inventory first.
            consumeDirectFromBag(ctx, remaining, bagRemaining, usedBatchesByItem, virtualStock);

            // Phase 2: resolve leftover needs via chemical process chains backed exclusively by virtualStock + bag.
            Set<SubstanceKey> overallWanted = target.needed().keySet();
            for (var entry : remaining.entrySet()) {
                if (budget[0] <= 0
                        || !resolveSubstanceFromBag(ctx, idx, entry.getKey(), entry.getValue(), overallWanted,
                                new HashSet<>(), bagRemaining, usedBatchesByItem, virtualStock, mergedSteps,
                                maxProcessSteps, maxField, budget)) {
                    return Optional.empty();
                }
            }
            if (usedBatchesByItem.isEmpty() || mergedSteps.isEmpty()
                    || usedBatchesByItem.size() > RouteJobPayload.MAX_FEEDS
                    || mergedSteps.size() > maxProcessSteps) {
                return Optional.empty();
            }

            List<FeedstockUse> feeds = new ArrayList<>(usedBatchesByItem.size());
            long decompEnergy = 0L;
            int decompTicks = 0;
            int totalDecompBatches = 0;
            for (var entry : usedBatchesByItem.entrySet()) {
                String itemId = entry.getKey();
                int batches = entry.getValue();
                MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
                if (profile == null || batches <= 0) return Optional.empty();
                int count = Math.multiplyExact(batches, profile.itemCount());
                int owned = ctx.playerInventory().getOrDefault(itemId, 0);
                if (count <= 0 || count > owned
                        || count > RouteJobPayload.FeedEntry.MAX_FEED_COUNT) {
                    return Optional.empty();
                }
                long eCost = Math.multiplyExact(profile.decompositionEnergy(), (long) batches);
                int tCost = Math.multiplyExact(profile.ticks(), batches);
                feeds.add(new FeedstockUse(false, itemId, count, 0, List.of(itemId),
                        batches, eCost, tCost, true, owned));
                decompEnergy = Math.addExact(decompEnergy, eCost);
                decompTicks = Math.addExact(decompTicks, tCost);
                totalDecompBatches = Math.addExact(totalDecompBatches, batches);
            }

            List<ProcessStep> steps = new ArrayList<>(mergedSteps.size() + 2);
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                    totalDecompBatches, decompEnergy, decompTicks, 0, "", ""));
            long totalEnergy = decompEnergy;
            int totalTicks = decompTicks;
            for (ProcessStep s : mergedSteps.values()) {
                steps.add(s);
                totalEnergy = Math.addExact(totalEnergy, s.energy());
                totalTicks = Math.addExact(totalTicks, s.ticks());
            }
            target.appendSynthesisStep(steps);
            totalEnergy = Math.addExact(totalEnergy, target.energy());
            totalTicks = Math.addExact(totalTicks, target.ticks());

            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            for (var e : virtualStock.entrySet()) {
                long initialFree = target.deficit().isEmpty() ? 0L
                        : Math.max(0L, ctx.networkStock().getOrDefault(e.getKey(), 0L)
                                - Math.min(ctx.networkStock().getOrDefault(e.getKey(), 0L), target.required().getOrDefault(e.getKey(), 0L)));
                long created = e.getValue() - initialFree;
                if (created > 0L) surplus.put(e.getKey(), created);
            }
            BigInteger totalNeededUnits = RouteAccounting.sumMatterExact(target.needed());
            BigInteger totalSurplus = RouteAccounting.sumMatterExact(surplus);
            int purity = RouteAccounting.purityPercentExact(totalNeededUnits, totalNeededUnits.add(totalSurplus), 100);

            AcquisitionRoute route = new AcquisitionRoute(
                    RouteKind.CHEMISTRY_CHAIN,
                    "screen.rematter.route.tag.chemistry",
                    feeds, steps, surplus,
                    totalEnergy, totalTicks,
                    purity, true, false, maxField[0], target.pressure(),
                    "screen.rematter.route.note.chemistry");
            return route.feedableFromInventory() ? Optional.of(route) : Optional.empty();
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static void consumeDirectFromBag(
            Context ctx,
            Map<SubstanceKey, Long> remaining,
            Map<String, Integer> bagRemaining,
            Map<String, Integer> usedBatchesByItem,
            Map<SubstanceKey, Long> virtualStock) {
        Set<String> usedItemIds = new HashSet<>();
        while (!remaining.isEmpty()) {
            Set<SubstanceKey> remKeys = remaining.keySet();
            String bestId = null;
            MaterialProfile bestProfile = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (var entry : bagRemaining.entrySet()) {
                String itemId = entry.getKey();
                int avail = entry.getValue();
                if (avail <= 0 || usedItemIds.contains(itemId)) continue;
                MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
                if (profile == null || avail < profile.itemCount()) continue;
                int covered = 0;
                for (SubstanceKey k : remKeys) {
                    if (profile.matter().containsKey(k)) covered++;
                }
                if (covered == 0) continue;
                BigInteger totalMatter = RouteAccounting.sumMatterExact(profile.matter());
                BigInteger useful = BigInteger.ZERO;
                int unwantedExotic = 0;
                for (var m : profile.matter().entrySet()) {
                    if (remKeys.contains(m.getKey())) {
                        if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                    } else if (FeedstockIndex.isExoticSubstance(m.getKey())) {
                        unwantedExotic++;
                    }
                }
                if (unwantedExotic > 0) continue;
                double purity = RouteAccounting.purityDoubleExact(useful, totalMatter);
                double score = covered * 180.0 + purity * 1.5 - (profile.decompositionEnergy() / 4000.0);
                if (score > bestScore || (score == bestScore && bestId != null && itemId.compareTo(bestId) < 0)) {
                    bestScore = score;
                    bestId = itemId;
                    bestProfile = profile;
                }
            }
            if (bestId == null || bestProfile == null) break;
            usedItemIds.add(bestId);

            int avail = bagRemaining.getOrDefault(bestId, 0);
            int maxAvailBatches = avail / bestProfile.itemCount();
            int neededBatches = 0;
            for (var e : remaining.entrySet()) {
                long yield = bestProfile.matter().getOrDefault(e.getKey(), 0L);
                if (yield > 0L) {
                    neededBatches = Math.max(neededBatches, (int) Math.min(Integer.MAX_VALUE, RouteAccounting.ceilDiv(e.getValue(), yield)));
                }
            }
            int useBatches = Math.min(maxAvailBatches, Math.max(1, neededBatches));
            if (useBatches <= 0) break;

            int useItems = Math.multiplyExact(useBatches, bestProfile.itemCount());
            bagRemaining.put(bestId, avail - useItems);
            usedBatchesByItem.merge(bestId, useBatches, Math::addExact);
            for (var m : bestProfile.matter().entrySet()) {
                long produced = Math.multiplyExact(m.getValue(), (long) useBatches);
                long need = remaining.getOrDefault(m.getKey(), 0L);
                long consumed = Math.min(need, produced);
                if (need > consumed) remaining.put(m.getKey(), need - consumed);
                else remaining.remove(m.getKey());
                long extra = produced - consumed;
                if (extra > 0L) virtualStock.merge(m.getKey(), extra, Math::addExact);
            }
        }
    }

    private static long consumeSingleKeyFromBag(
            Context ctx,
            SubstanceKey key,
            long deficit,
            Set<SubstanceKey> overallWanted,
            Map<String, Integer> bagRemaining,
            Map<String, Integer> usedBatchesByItem,
            Map<SubstanceKey, Long> virtualStock) {
        Set<SubstanceKey> wanted = new HashSet<>(overallWanted);
        wanted.add(key);
        while (deficit > 0L) {
            String bestId = null;
            MaterialProfile bestProfile = null;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (var entry : bagRemaining.entrySet()) {
                String itemId = entry.getKey();
                int avail = entry.getValue();
                if (avail <= 0) continue;
                MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
                if (profile == null || avail < profile.itemCount()) continue;
                long yield = profile.matter().getOrDefault(key, 0L);
                if (yield <= 0L) continue;
                BigInteger totalMatter = RouteAccounting.sumMatterExact(profile.matter());
                BigInteger useful = BigInteger.ZERO;
                int unwantedExotic = 0;
                for (var m : profile.matter().entrySet()) {
                    if (wanted.contains(m.getKey())) {
                        if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                    } else if (FeedstockIndex.isExoticSubstance(m.getKey())) {
                        unwantedExotic++;
                    }
                }
                if (unwantedExotic > 0) continue;
                double purity = RouteAccounting.purityDoubleExact(useful, totalMatter);
                double score = purity * 2.0 + Math.min(60.0, Math.log10(Math.max(10.0, yield / (double) profile.itemCount())) * 20.0)
                        - (profile.decompositionEnergy() / 4000.0);
                if (score > bestScore || (score == bestScore && bestId != null && itemId.compareTo(bestId) < 0)) {
                    bestScore = score;
                    bestId = itemId;
                    bestProfile = profile;
                }
            }
            if (bestId == null || bestProfile == null) break;

            int avail = bagRemaining.getOrDefault(bestId, 0);
            int maxAvailBatches = avail / bestProfile.itemCount();
            long yield = bestProfile.matter().getOrDefault(key, 0L);
            int neededBatches = (int) Math.min(Integer.MAX_VALUE, RouteAccounting.ceilDiv(deficit, yield));
            int useBatches = Math.min(maxAvailBatches, Math.max(1, neededBatches));
            if (useBatches <= 0) break;

            int useItems = Math.multiplyExact(useBatches, bestProfile.itemCount());
            bagRemaining.put(bestId, avail - useItems);
            usedBatchesByItem.merge(bestId, useBatches, Math::addExact);
            for (var m : bestProfile.matter().entrySet()) {
                long produced = Math.multiplyExact(m.getValue(), (long) useBatches);
                if (m.getKey().equals(key)) {
                    long consumed = Math.min(deficit, produced);
                    deficit -= consumed;
                    long extra = produced - consumed;
                    if (extra > 0L) virtualStock.merge(key, extra, Math::addExact);
                } else if (produced > 0L) {
                    virtualStock.merge(m.getKey(), produced, Math::addExact);
                }
            }
        }
        return deficit;
    }

    private static boolean resolveSubstanceFromBag(
            Context ctx,
            FeedstockIndex idx,
            SubstanceKey key,
            long neededUnits,
            Set<SubstanceKey> overallWanted,
            Set<SubstanceKey> visiting,
            Map<String, Integer> bagRemaining,
            Map<String, Integer> usedBatchesByItem,
            Map<SubstanceKey, Long> virtualStock,
            LinkedHashMap<String, ProcessStep> mergedSteps,
            int maxProcessSteps,
            int[] maxField,
            int[] budget) {
        if (--budget[0] < 0) return false;
        long have = virtualStock.getOrDefault(key, 0L);
        long used = Math.min(have, neededUnits);
        if (used > 0L) virtualStock.put(key, have - used);
        long deficit = neededUnits - used;
        if (deficit <= 0L) return true;

        // Directly satisfy intermediate or leaf substances from remaining bag feedstocks before expanding further.
        deficit = consumeSingleKeyFromBag(ctx, key, deficit, overallWanted, bagRemaining, usedBatchesByItem, virtualStock);
        if (deficit <= 0L) return true;

        if (visiting.contains(key) || visiting.size() >= MAX_DEPTH) return false;

        List<ProcessRecipe> candidates = idx.candidates(key, visiting, overallWanted);
        if (candidates.isEmpty()) return false;

        Set<SubstanceKey> nextVisiting = new HashSet<>(visiting);
        nextVisiting.add(key);

        for (ProcessRecipe recipe : candidates) {
            if (budget[0] <= 0) return false;
            long yield = recipe.outputs().getOrDefault(key, 0L);
            if (yield <= 0L) continue;
            long rawBatches = RouteAccounting.ceilDiv(deficit, yield);
            if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) continue;
            int batches = (int) rawBatches;

            Map<String, Integer> branchBag = new LinkedHashMap<>(bagRemaining);
            Map<String, Integer> branchUsed = new LinkedHashMap<>(usedBatchesByItem);
            Map<SubstanceKey, Long> branchStock = new HashMap<>(virtualStock);
            LinkedHashMap<String, ProcessStep> branchSteps = new LinkedHashMap<>(mergedSteps);
            int[] branchField = {Math.max(maxField[0], recipe.minField())};

            boolean ok = true;
            for (var in : recipe.inputs().entrySet()) {
                long inNeed = Math.multiplyExact(in.getValue(), (long) batches);
                if (!resolveSubstanceFromBag(ctx, idx, in.getKey(), inNeed, overallWanted, nextVisiting,
                        branchBag, branchUsed, branchStock, branchSteps, maxProcessSteps, branchField, budget)) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                if (budget[0] <= 0) return false;
                continue;
            }

            MachineKind machine = MachineRouting.primary(recipe);
            if (!RouteAccounting.mergeStepBounded(branchSteps, new ProcessStep(machine, recipe.id().toString(), batches,
                    Math.multiplyExact(recipe.energy(), (long) batches),
                    Math.multiplyExact(recipe.ticks(), batches),
                    recipe.minField(), recipe.catalyst(), ""))) {
                continue;
            }
            if (branchSteps.size() > maxProcessSteps
                    || branchUsed.size() > RouteJobPayload.MAX_FEEDS) {
                continue;
            }
            RouteAccounting.creditOutputs(recipe.outputs(), batches, key, deficit, branchStock);

            bagRemaining.clear();
            bagRemaining.putAll(branchBag);
            usedBatchesByItem.clear();
            usedBatchesByItem.putAll(branchUsed);
            virtualStock.clear();
            virtualStock.putAll(branchStock);
            mergedSteps.clear();
            mergedSteps.putAll(branchSteps);
            maxField[0] = branchField[0];
            return true;
        }
        return false;
    }
}
