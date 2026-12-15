package dev.latrox.rematter.content.planning;

import static dev.latrox.rematter.content.SynthesisRoutePlanner.MAX_DEPTH;

import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineChoices;
import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineRouting;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Context;
import dev.latrox.rematter.content.SynthesisRoutePlanner.FeedstockUse;
import dev.latrox.rematter.content.SynthesisRoutePlanner.ProcessStep;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RouteKind;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Resolves automated production chains with renewable sources and optional raw feedstock fallback. */
final class MachineRoutes {
    private MachineRoutes() {}

    // Depth alone cannot contain branching in modded recipe graphs. Each suggestion has its own budget.
    private static final int MAX_MACHINE_BRANCHES = 256;

    static Optional<AcquisitionRoute> chain(
            Context ctx, FeedstockIndex idx, RouteTarget target, boolean renewableOnly) {
        var modRanks = RouteSources.modRankMap(ctx.modPriority());
        try {
            Map<SubstanceKey, Long> virtualStock = new HashMap<>();
            LinkedHashMap<String, ProcessStep> mergedSteps = new LinkedHashMap<>();
            Map<SubstanceKey, Long> rawFeedNeed = new TreeMap<>();
            int[] maxField = {0};

            int[] remainingBranches = {MAX_MACHINE_BRANCHES};
            // Check for multi-substance synergy process first (e.g. Void Condensate Refining -> Enderion + Silica!)
            for (var entry : target.needed().entrySet()) {
                if (!resolveSubstanceViaMachine(ctx, idx, entry.getKey(), entry.getValue(), target.needed().keySet(),
                        new HashSet<>(), virtualStock, mergedSteps, rawFeedNeed, maxField, renewableOnly, remainingBranches)) {
                    return Optional.empty();
                }
            }
            if (remainingBranches[0] < 0 || mergedSteps.isEmpty()) return Optional.empty();

            List<FeedstockUse> feeds = new ArrayList<>();
            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            for (var e : virtualStock.entrySet()) {
                if (e.getValue() > 0L) surplus.put(e.getKey(), e.getValue());
            }
            if (!rawFeedNeed.isEmpty()) {
                if (renewableOnly) return Optional.empty();
                Map<SubstanceKey, Long> rem = new TreeMap<>(rawFeedNeed);
                if (!DecompositionRoutes.fillRemainingWithDecomposer(ctx, idx, rem, rawFeedNeed.keySet(), target.excluded(), modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
            }

            List<ProcessStep> steps = new ArrayList<>();
            long totalEnergy = 0L;
            int totalTicks = 0;
            if (!feeds.isEmpty()) {
                long decompE = RouteAccounting.sumFeedEnergyExact(feeds);
                int decompT = RouteAccounting.sumFeedTicksExact(feeds);
                steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                        RouteAccounting.sumFeedBatchesExact(feeds), decompE, decompT, 0, "", ""));
                totalEnergy = Math.addExact(totalEnergy, decompE);
                totalTicks = Math.addExact(totalTicks, decompT);
            }
            for (ProcessStep s : mergedSteps.values()) {
                steps.add(s);
                totalEnergy = Math.addExact(totalEnergy, s.energy());
                totalTicks = Math.addExact(totalTicks, s.ticks());
            }
            target.appendSynthesisStep(steps);

            boolean isRenewable = feeds.stream().allMatch(FeedstockUse::fluid);
            return Optional.of(new AcquisitionRoute(
                    isRenewable ? RouteKind.AUTOMATED : RouteKind.CHEMISTRY_CHAIN,
                    isRenewable ? "screen.rematter.route.tag.automated" : "screen.rematter.route.tag.chemistry",
                    feeds, steps, surplus,
                    Math.addExact(totalEnergy, target.energy()), Math.addExact(totalTicks, target.ticks()),
                    85, false, isRenewable, maxField[0], target.pressure(),
                    isRenewable ? "screen.rematter.route.note.automated" : "screen.rematter.route.note.chemistry"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static boolean resolveSubstanceViaMachine(
            Context ctx,
            FeedstockIndex idx,
            SubstanceKey key,
            long neededUnits,
            Set<SubstanceKey> overallWanted,
            Set<SubstanceKey> visiting,
            Map<SubstanceKey, Long> virtualStock,
            LinkedHashMap<String, ProcessStep> mergedSteps,
            Map<SubstanceKey, Long> rawFeedNeed,
            int[] maxField,
            boolean renewableOnly,
            int[] remainingBranches) {
        long have = virtualStock.getOrDefault(key, 0L);
        long used = Math.min(have, neededUnits);
        if (used > 0L) virtualStock.put(key, have - used);
        long deficit = neededUnits - used;
        if (deficit <= 0L) return true;

        // Water liquid is renewable via fluid pipe / infinite source
        if (key.equals(SubstanceKey.of("rematter:water", Phase.LIQUID))
                && ctx.chemistry().fluidProfile("minecraft:water").isPresent()
                && ctx.fluidExists().test("minecraft:water")) {
            if (!renewableOnly) {
                rawFeedNeed.merge(key, deficit, Math::addExact);
                return true;
            }
            var wf = ctx.chemistry().fluidProfile("minecraft:water").orElseThrow();
            long y = wf.matter().getOrDefault(key, 1000L);
            if (y > 0L) {
                long rawBatches = RouteAccounting.ceilDiv(deficit, y);
                if (rawBatches > 0L && rawBatches <= TerminalBatchPlanner.MAX_STEP_BATCHES) {
                    int batches = (int) rawBatches;
                    if (RouteAccounting.mergeStepBounded(mergedSteps, new ProcessStep(MachineKind.DECOMPOSER, MachineChoices.fluidChoiceId("minecraft:water"),
                            batches, Math.multiplyExact(wf.decompositionEnergy(), (long) batches),
                            Math.multiplyExact(wf.ticks(), batches), 0, "", "minecraft:overworld"))) {
                        long extra = Math.multiplyExact(y, (long) batches) - deficit;
                        if (extra > 0L) virtualStock.merge(key, extra, Math::addExact);
                        return true;
                    }
                }
            }
        }

        // 1. Renewable environment sources (Air Collector / Deep Extractor)
        List<EnvironmentSource> envSources = idx.production.sources(key);
        if (!envSources.isEmpty()) {
            List<EnvironmentSource> sortedEnv = envSources.stream()
                    .sorted(Comparator.comparingInt((EnvironmentSource s) -> s.dimensions().contains(ctx.currentDimension()) ? 0 : 1)
                            .thenComparingInt(s -> s.deepExtraction() ? 1 : 0)
                            .thenComparingLong(EnvironmentSource::energy)
                            .thenComparing(s -> s.id().toString()))
                    .toList();
            for (EnvironmentSource env : sortedEnv) {
                long yield = env.outputs().getOrDefault(key, 0L);
                if (yield <= 0L) continue;
                long rawBatches = RouteAccounting.ceilDiv(deficit, yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) continue;
                int batches = (int) rawBatches;
                MachineKind machine = env.deepExtraction() ? MachineKind.DEEP_EXTRACTOR : MachineKind.ATMOSPHERIC_COLLECTOR;
                long e = machine == MachineKind.ATMOSPHERIC_COLLECTOR ? Math.max(1L, env.energy() / 2L) : env.energy();
                String dimHint = env.dimensions().stream().sorted().findFirst().orElse("");
                if (!RouteAccounting.mergeStepBounded(mergedSteps, new ProcessStep(machine, env.id().toString(), batches,
                        Math.multiplyExact(e, (long) batches), Math.multiplyExact(env.ticks(), batches), 0, "", dimHint))) {
                    continue;
                }
                RouteAccounting.creditOutputs(env.outputs(), batches, key, deficit, virtualStock);
                return true;
            }
        }

        if (visiting.contains(key) || visiting.size() >= MAX_DEPTH) {
            if (renewableOnly) return false;
            rawFeedNeed.merge(key, deficit, Math::addExact);
            return true;
        }

        // 2. Chemical process recipes (prefer synergy processes that also yield other overallWanted substances,
        //    and non-transmutation / lower field processes!)
        List<ProcessRecipe> candidates = idx.candidates(key, visiting, overallWanted);

        if (candidates.isEmpty()) {
            if (renewableOnly) return false;
            rawFeedNeed.merge(key, deficit, Math::addExact);
            return true;
        }

        Set<SubstanceKey> nextVisiting = new HashSet<>(visiting);
        nextVisiting.add(key);

        for (ProcessRecipe recipe : candidates) {
            if (remainingBranches[0]-- <= 0) return false;
            long yield = recipe.outputs().getOrDefault(key, 0L);
            if (yield <= 0L) continue;
            long rawBatches = RouteAccounting.ceilDiv(deficit, yield);
            if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) continue;
            int batches = (int) rawBatches;
            Map<SubstanceKey, Long> branchStock = new HashMap<>(virtualStock);
            LinkedHashMap<String, ProcessStep> branchSteps = new LinkedHashMap<>(mergedSteps);
            Map<SubstanceKey, Long> branchRaw = new TreeMap<>(rawFeedNeed);
            int[] branchField = {Math.max(maxField[0], recipe.minField())};

            boolean ok = true;
            for (var in : recipe.inputs().entrySet()) {
                long inNeed = Math.multiplyExact(in.getValue(), (long) batches);
                if (!resolveSubstanceViaMachine(ctx, idx, in.getKey(), inNeed, overallWanted, nextVisiting,
                        branchStock, branchSteps, branchRaw, branchField, renewableOnly, remainingBranches)) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;

            MachineKind machine = MachineRouting.primary(recipe);
            if (!RouteAccounting.mergeStepBounded(branchSteps, new ProcessStep(machine, recipe.id().toString(), batches,
                    Math.multiplyExact(recipe.energy(), (long) batches),
                    Math.multiplyExact(recipe.ticks(), batches), recipe.minField(), recipe.catalyst(), ""))) {
                continue;
            }
            RouteAccounting.creditOutputs(recipe.outputs(), batches, key, deficit, branchStock);

            virtualStock.clear();
            virtualStock.putAll(branchStock);
            mergedSteps.clear();
            mergedSteps.putAll(branchSteps);
            rawFeedNeed.clear();
            rawFeedNeed.putAll(branchRaw);
            maxField[0] = branchField[0];
            return true;
        }

        if (renewableOnly) return false;
        rawFeedNeed.merge(key, deficit, Math::addExact);
        return true;
    }
}
