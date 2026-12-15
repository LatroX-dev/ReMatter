package dev.latrox.rematter.content.planning;

import static dev.latrox.rematter.content.SynthesisRoutePlanner.isFeedstockCandidate;

import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Context;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RouteKind;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.planning.FeedstockIndex.ItemGroup;
import dev.latrox.rematter.content.planning.RouteSources.PickedItem;
import dev.latrox.rematter.content.planning.RouteSources.Rep;
import dev.latrox.rematter.primal.PrimalPricing;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** Builds bulk, multi-output and Primal-assisted decomposer suggestions. */
final class DecompositionRoutes {
    private DecompositionRoutes() {}

    static Optional<AcquisitionRoute> synergy(
            Context ctx, FeedstockIndex idx, RouteTarget target) {
        var modRanks = RouteSources.modRankMap(ctx.modPriority());
        Set<SubstanceKey> wantedKeys = target.needed().keySet();

        ItemGroup bestGroup = null;
        Rep bestRep = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        Predicate<String> allowedFeed = id -> isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), id);
        for (ItemGroup group : idx.groups) {
            int covered = group.coveredCount(wantedKeys);
            if (covered < 2) continue;
            var rep = RouteSources.pickRepresentative(group, target.excluded(), allowedFeed, ctx.playerInventory(), modRanks);
            if (rep == null) continue;
            if (group.unwantedExoticCount(wantedKeys) > 0) continue;
            int purity = group.purityPercent(wantedKeys);
            if (purity < 50) continue;
            double score = covered * 300.0
                    + (covered == wantedKeys.size() ? 250.0 : 0.0)
                    + purity * 2.0
                    - (group.energy() / 2500.0)
                    - (group.itemCount() > 1 ? 25.0 : 0.0)
                    + (RouteSources.isVanilla(rep.id()) ? 20.0 : 0.0);
            if (score > bestScore) {
                bestScore = score;
                bestGroup = group;
                bestRep = rep;
            }
        }
        if (bestGroup == null || bestRep == null) return Optional.empty();

        // Compute batches target.needed() to cover all substances this synergy item supplies
        int batches = 1;
        for (var e : target.needed().entrySet()) {
            long yield = bestGroup.matter().getOrDefault(e.getKey(), 0L);
            if (yield > 0L) {
                long rawBatches = RouteAccounting.ceilDiv(e.getValue(), yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) {
                    return Optional.empty();
                }
                batches = Math.max(batches, (int) rawBatches);
            }
        }
        try {
            Map<SubstanceKey, Long> remaining = new TreeMap<>(target.needed());
            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            BigInteger totalUseful = BigInteger.ZERO;
            BigInteger totalRaw = BigInteger.ZERO;
            for (var m : bestGroup.matter().entrySet()) {
                long produced = Math.multiplyExact(m.getValue(), (long) batches);
                totalRaw = totalRaw.add(BigInteger.valueOf(produced));
                long req = remaining.getOrDefault(m.getKey(), 0L);
                long used = Math.min(req, produced);
                totalUseful = totalUseful.add(BigInteger.valueOf(used));
                if (req > used) remaining.put(m.getKey(), req - used);
                else remaining.remove(m.getKey());
                long extra = produced - used;
                if (extra > 0L) surplus.merge(m.getKey(), extra, Math::addExact);
            }

            List<FeedstockUse> feeds = new ArrayList<>();
            long energy = Math.multiplyExact(bestGroup.energy(), (long) batches);
            int ticks = Math.multiplyExact(bestGroup.ticks(), batches);
            feeds.add(new FeedstockUse(false, bestRep.id(), Math.multiplyExact(batches, bestGroup.itemCount()), bestRep.extraVariants(),
                    bestRep.variantIds(), batches, energy, ticks, bestRep.inInventory(), bestRep.ownedCount()));

            // If any remaining substances weren't covered by the synergy item, fill them with cleanest single feedstocks
            if (!remaining.isEmpty()) {
                if (!fillRemainingWithDecomposer(ctx, idx, remaining, wantedKeys, target.excluded(), modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
                energy = RouteAccounting.sumFeedEnergyExact(feeds);
                ticks = RouteAccounting.sumFeedTicksExact(feeds);
            }

            List<ProcessStep> steps = new ArrayList<>();
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                    RouteAccounting.sumFeedBatchesExact(feeds), energy, ticks, 0, "", ""));
            target.appendSynthesisStep(steps);
            int purity = RouteAccounting.purityPercentExact(totalUseful, totalRaw, 100);
            return Optional.of(new AcquisitionRoute(
                    RouteKind.SYNERGY_DECOMPOSE,
                    "screen.rematter.route.tag.synergy",
                    feeds, steps, surplus,
                    Math.addExact(energy, target.energy()), Math.addExact(ticks, target.ticks()),
                    purity, false, false, 0, target.pressure(),
                    "screen.rematter.route.note.synergy"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    static Optional<AcquisitionRoute> combination(
            Context ctx, FeedstockIndex idx, RouteTarget target, boolean preferLowCost) {
        var modRanks = RouteSources.modRankMap(ctx.modPriority());
        Map<SubstanceKey, Long> remaining = new TreeMap<>(target.needed());
        Map<SubstanceKey, Long> surplus = new TreeMap<>();
        List<FeedstockUse> feeds = new ArrayList<>();

        try {
            if (!fillRemainingWithDecomposer(ctx, idx, remaining, target.needed().keySet(), target.excluded(), modRanks, preferLowCost, feeds, surplus)) {
                return Optional.empty();
            }
            if (feeds.isEmpty()) return Optional.empty();

            long energy = RouteAccounting.sumFeedEnergyExact(feeds);
            int ticks = RouteAccounting.sumFeedTicksExact(feeds);
            BigInteger totalNeededUnits = RouteAccounting.sumMatterExact(target.needed());
            BigInteger totalSurplus = RouteAccounting.sumMatterExact(surplus);
            int purity = RouteAccounting.purityPercentExact(totalNeededUnits, totalNeededUnits.add(totalSurplus), 100);

            List<ProcessStep> steps = new ArrayList<>();
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                    RouteAccounting.sumFeedBatchesExact(feeds), energy, ticks, 0, "", ""));
            target.appendSynthesisStep(steps);

            return Optional.of(new AcquisitionRoute(
                    preferLowCost ? RouteKind.EARLY_DECOMPOSE : RouteKind.CLEAN_DECOMPOSE,
                    preferLowCost ? "screen.rematter.route.tag.early" : "screen.rematter.route.tag.clean_bulk",
                    feeds, steps, surplus,
                    Math.addExact(energy, target.energy()), Math.addExact(ticks, target.ticks()),
                    purity, false, false, 0, target.pressure(),
                    surplus.isEmpty() ? "screen.rematter.route.note.zero_waste" : "screen.rematter.route.note.decomp"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    static boolean fillRemainingWithDecomposer(
            Context ctx,
            FeedstockIndex idx,
            Map<SubstanceKey, Long> remaining,
            Set<SubstanceKey> wantedKeys,
            Set<String> excluded,
            Map<String, Integer> modRanks,
            boolean preferLowCost,
            List<FeedstockUse> feeds,
            Map<SubstanceKey, Long> surplus) {
        List<SubstanceKey> keys = new ArrayList<>(remaining.keySet());
        for (SubstanceKey key : keys) {
            long need = remaining.getOrDefault(key, 0L);
            if (need <= 0L) continue;

            // Check fluid profile first for liquids (e.g. minecraft:water for rematter:water!)
            FluidProfile bestFluid = RouteSources.findBestFluidProfile(ctx, idx, key, wantedKeys);
            PickedItem bestItem = RouteSources.findBestSingleSubstanceItem(ctx, idx, key, wantedKeys, excluded, modRanks, preferLowCost);

            boolean useFluid = bestFluid != null && (bestItem == null || key.phase() == Phase.LIQUID);
            if (useFluid) {
                long yield = bestFluid.matter().getOrDefault(key, 0L);
                if (yield <= 0L) return false;
                long rawBatches = RouteAccounting.ceilDiv(need, yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
                int batches = (int) rawBatches;
                long eCost = Math.multiplyExact(bestFluid.decompositionEnergy(), (long) batches);
                int tCost = Math.multiplyExact(bestFluid.ticks(), batches);
                feeds.add(new FeedstockUse(true, bestFluid.fluidId(), Math.multiplyExact(batches, bestFluid.amount()), 0,
                        List.of(bestFluid.fluidId()), batches, eCost, tCost, false, 0));
                RouteAccounting.applyProduction(bestFluid.matter(), batches, remaining, surplus);
                continue;
            }
            if (bestItem == null) return false;

            long yield = bestItem.group().matter().getOrDefault(key, 0L);
            if (yield <= 0L) return false;
            long rawBatches = RouteAccounting.ceilDiv(need, yield);
            if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
            int batches = (int) rawBatches;
            long eCost = Math.multiplyExact(bestItem.group().energy(), (long) batches);
            int tCost = Math.multiplyExact(bestItem.group().ticks(), batches);
            feeds.add(new FeedstockUse(false, bestItem.rep().id(), Math.multiplyExact(batches, bestItem.group().itemCount()),
                    bestItem.rep().extraVariants(), bestItem.rep().variantIds(), batches, eCost, tCost,
                    bestItem.rep().inInventory(), bestItem.rep().ownedCount()));
            RouteAccounting.applyProduction(bestItem.group().matter(), batches, remaining, surplus);
        }
        return remaining.isEmpty();
    }

    static Optional<AcquisitionRoute> primalShortcut(
            Context ctx, FeedstockIndex idx, RouteTarget target) {
        var chemistry = ctx.chemistry();
        var modRanks = RouteSources.modRankMap(ctx.modPriority());

        try {
            Map<SubstanceKey, Long> remaining = new TreeMap<>(target.needed());
            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            List<FeedstockUse> feeds = new ArrayList<>();
            List<ProcessStep> steps = new ArrayList<>();
            long totalEnergy = 0L;
            int totalTicks = 0;
            boolean usedPrimal = false;

            for (SubstanceKey key : new ArrayList<>(remaining.keySet())) {
                long need = remaining.getOrDefault(key, 0L);
                if (need <= 0L) continue;
                // Primal Converter is meaningful when it replaces a scarce/invented or hard-to-decompose element
                var grade = PrimalPricing.grade(key.id());
                if (grade.isEmpty() || key.phase() != Phase.SOLID) continue;
                var def = chemistry.definition(key.id()).orElse(null);
                if (def == null || !def.supports(Phase.SOLID)) continue;
                boolean worthShortcut = grade.get() != PrimalPricing.Grade.COMMON
                        || RouteSources.findBestSingleSubstanceItem(ctx, idx, key, target.needed().keySet(), target.excluded(), modRanks, false) == null;
                if (!worthShortcut) continue;

                long output = Math.max(PrimalPricing.MINIMUM_OUTPUT, RouteAccounting.ceilMultiple(need, PrimalPricing.MINIMUM_OUTPUT));
                long primalCost = Math.multiplyExact(grade.get().primalPerUnit, output);
                long eCost = PrimalPricing.ceilScale(grade.get().energy, output, PrimalPricing.REFERENCE_OUTPUT);
                int tCost = (int) Math.min(Integer.MAX_VALUE, PrimalPricing.ceilScale(grade.get().ticks, output, PrimalPricing.REFERENCE_OUTPUT));
                int primalBatches = Math.toIntExact(output / PrimalPricing.MINIMUM_OUTPUT);
                steps.add(new ProcessStep(MachineKind.PRIMAL_CONVERTER, key.id().toString(), primalBatches,
                        eCost, tCost, 0, "", Long.toString(primalCost)));
                totalEnergy = Math.addExact(totalEnergy, eCost);
                totalTicks = Math.addExact(totalTicks, tCost);
                remaining.remove(key);
                if (output > need) surplus.merge(key, output - need, Math::addExact);
                usedPrimal = true;
            }
            if (!usedPrimal) return Optional.empty();

            if (!remaining.isEmpty()) {
                if (!fillRemainingWithDecomposer(ctx, idx, remaining, target.needed().keySet(), target.excluded(), modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
                long decompE = RouteAccounting.sumFeedEnergyExact(feeds);
                int decompT = RouteAccounting.sumFeedTicksExact(feeds);
                steps.add(0, new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                        RouteAccounting.sumFeedBatchesExact(feeds), decompE, decompT, 0, "", ""));
                totalEnergy = Math.addExact(totalEnergy, decompE);
                totalTicks = Math.addExact(totalTicks, decompT);
            }

            target.appendSynthesisStep(steps);
            return Optional.of(new AcquisitionRoute(
                    RouteKind.PRIMAL_SHORTCUT,
                    "screen.rematter.route.tag.primal",
                    feeds, steps, surplus,
                    Math.addExact(totalEnergy, target.energy()), Math.addExact(totalTicks, target.ticks()),
                    100, false, false, 0, target.pressure(),
                    "screen.rematter.route.note.primal"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }
}
