package dev.latrox.rematter.content.planning;

import static dev.latrox.rematter.content.SynthesisRoutePlanner.DEFAULT_SOURCE_LIMIT;
import static dev.latrox.rematter.content.SynthesisRoutePlanner.MAX_QUANTITY;
import static dev.latrox.rematter.content.SynthesisRoutePlanner.isFeedstockCandidate;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisConfig;
import dev.latrox.rematter.chemistry.SynthesisPolicy;
import dev.latrox.rematter.chemistry.SynthesisRequirement;
import dev.latrox.rematter.content.SynthesisRoutePlanner.AcquisitionRoute;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Context;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RouteKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RoutePlan;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Status;
import dev.latrox.rematter.content.SynthesisRoutePlanner.SubstanceSourceOption;
import dev.latrox.rematter.content.SynthesisRoutePlanner.UnlockGuide;
import dev.latrox.rematter.content.SynthesisRoutePlanner.UnlockSubstanceStep;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.planning.FeedstockIndex.ItemGroup;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/** Resolves targets, unlock guidance and the order of alternatives for the synthesis route finder. */
public final class AcquisitionPlanner {
    private AcquisitionPlanner() {}

    /** Plans acquisition routes for an item, fluid, or substance target. */
    public static RoutePlan plan(
            Context ctx,
            TerminalBatchPlanner.TargetKind kind,
            String targetId,
            String phaseName,
            int requestedQuantity) {
        int qty = Math.clamp(requestedQuantity, 1, MAX_QUANTITY);
        var chemistry = ctx.chemistry();
        var policy = chemistry.synthesisPolicy();

        return switch (kind) {
            case SYNTHESIS_ITEM -> planItem(ctx, chemistry, policy, targetId, qty);
            case SYNTHESIS_FLUID -> planFluid(ctx, chemistry, policy, targetId, qty);
            case SUBSTANCE -> planSubstance(ctx, chemistry, targetId, phaseName, qty);
        };
    }

    /** Top grouped sources for a single substance — used both in Route Finder and SubstanceDetailsScreen. */
    public static List<SubstanceSourceOption> topSourcesForSubstance(
            Context ctx,
            SubstanceKey key,
            Set<String> excludedItems,
            int limit) {
        if (key == null || ReservedSubstances.reserved(key)) return List.of();
        return RouteSources.collectSubstanceSources(ctx, FeedstockIndex.of(ctx.chemistry()), key, Set.of(key),
                excludedItems == null ? Set.of() : excludedItems, Math.max(1, limit));
    }

    /**
     * Suggests the best non-family item to learn any still-unknown substance of a locked research family.
     * Prefers a single item teaching multiple missing substances (e.g. Raw Porkchop for Slime),
     * then the cleanest/cheapest pure item outside the target's own family.
     */
    public static String bestUnlockSampleOutsideFamily(
            ChemistryRegistry chemistry,
            ResearchCatalogue catalogue,
            MaterialResearch family,
            Predicate<SubstanceKey> knownSubstance,
            Predicate<String> itemExists) {
        Set<SubstanceKey> missing = new TreeSet<>();
        for (SubstanceKey key : family.substances()) {
            if (!knownSubstance.test(key)) missing.add(key);
        }
        if (missing.isEmpty()) return "";
        Set<String> excluded = new HashSet<>(family.items());
        var idx = FeedstockIndex.of(chemistry);
        var modRanks = RouteSources.modRankMap(SynthesisConfig.modPriority());

        String bestId = "";
        double bestScore = Double.NEGATIVE_INFINITY;
        for (ItemGroup group : idx.groups) {
            int covered = group.coveredCount(missing);
            if (covered <= 0) continue;
            var rep = RouteSources.pickRepresentative(group, excluded, id -> isFeedstockCandidate(chemistry.synthesisPolicy(), itemExists, id), Map.of(), modRanks);
            if (rep == null) continue;
            if (group.unwantedExoticCount(missing) > 0) continue;
            double score = covered * 200.0
                    + group.purityPercent(missing) * 1.5
                    - (group.energy() / 2000.0)
                    - (group.itemCount() > 1 ? 20.0 : 0.0)
                    + (RouteSources.isVanilla(rep.id()) ? 15.0 : 0.0);
            if (score > bestScore || (score == bestScore && rep.id().compareTo(bestId) < 0)) {
                bestScore = score;
                bestId = rep.id();
            }
        }
        return bestId;
    }

    private static RoutePlan planItem(
            Context ctx, ChemistryRegistry chemistry, SynthesisPolicy policy, String rawItemId, int qty) {
        if (rawItemId == null || rawItemId.isBlank()) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "", "", qty);
        }
        String canonical = policy.canonicalTarget(rawItemId);
        String resolvedId = policy.allowsItem(rawItemId) ? rawItemId
                : (policy.allowsItem(canonical) ? canonical : rawItemId);
        if (!policy.allowsItem(resolvedId)) {
            return empty(Status.NOT_SYNTHESIZABLE, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, rawItemId, "", qty);
        }
        MaterialProfile profile = chemistry.profile(resolvedId).orElse(null);
        if (profile == null) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, resolvedId, "", qty);
        }
        SynthesisRequirement req = policy.requirement(resolvedId);
        Map<SubstanceKey, Long> required;
        long synthEnergy;
        int synthTicks;
        try {
            required = scale(profile.synthesisMatter(), qty);
            synthEnergy = Math.multiplyExact(profile.synthesisEnergy(), (long) qty);
            synthTicks = Math.multiplyExact(profile.ticks(), qty);
        } catch (ArithmeticException overflow) {
            return empty(Status.BATCH_LIMIT_EXCEEDED, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, resolvedId, "", qty);
        }
        Set<String> excluded = buildExcludedItems(ctx, resolvedId, profile.matter());
        UnlockGuide unlock = buildUnlockGuide(ctx, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, resolvedId, profile.synthesisMatter(), excluded);
        return buildPlan(ctx, TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, resolvedId, "", qty,
                profile.itemCount(), required, synthEnergy,
                synthTicks, req.tier(), req.advancement(), excluded, unlock);
    }

    private static RoutePlan planFluid(
            Context ctx, ChemistryRegistry chemistry, SynthesisPolicy policy, String fluidId, int qty) {
        if (fluidId == null || fluidId.isBlank()) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, "", "", qty);
        }
        if (!policy.allowsFluid(fluidId)) {
            return empty(Status.NOT_SYNTHESIZABLE, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, fluidId, "", qty);
        }
        FluidProfile profile = chemistry.fluidProfile(fluidId).orElse(null);
        if (profile == null) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, fluidId, "", qty);
        }
        SynthesisRequirement req = policy.requirement(fluidId);
        Map<SubstanceKey, Long> required;
        long synthEnergy;
        int synthTicks;
        try {
            required = scale(profile.matter(), qty);
            synthEnergy = Math.multiplyExact(profile.synthesisEnergy(), (long) qty);
            synthTicks = Math.multiplyExact(profile.ticks(), qty);
        } catch (ArithmeticException overflow) {
            return empty(Status.BATCH_LIMIT_EXCEEDED, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, fluidId, "", qty);
        }
        Set<String> excluded = new LinkedHashSet<>(FeedstockIndex.of(ctx.chemistry()).production.sameComposition(profile.matter()));
        UnlockGuide unlock = buildUnlockGuide(ctx, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, fluidId, profile.matter(), excluded);
        return buildPlan(ctx, TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID, fluidId, "", qty,
                profile.amount(), required, synthEnergy,
                synthTicks, req.tier(), req.advancement(), excluded, unlock);
    }

    private static RoutePlan planSubstance(
            Context ctx, ChemistryRegistry chemistry, String idText, String phaseText, int qty) {
        SubstanceKey targetKey;
        try {
            Phase phase = Phase.valueOf(phaseText.toUpperCase(Locale.ROOT));
            targetKey = new SubstanceKey(SubstanceId.parse(idText), phase);
        } catch (IllegalArgumentException | NullPointerException invalid) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                    idText == null ? "" : idText, phaseText == null ? "" : phaseText, qty);
        }
        if (ReservedSubstances.reserved(targetKey) || !chemistry.isKnown(targetKey)) {
            return empty(Status.UNKNOWN_TARGET, TerminalBatchPlanner.TargetKind.SUBSTANCE, idText, phaseText, qty);
        }
        long units;
        try {
            units = Math.multiplyExact(1000L, (long) qty);
        } catch (ArithmeticException overflow) {
            return empty(Status.BATCH_LIMIT_EXCEEDED, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                    targetKey.id().toString(), targetKey.phase().name().toLowerCase(Locale.ROOT), qty);
        }
        Map<SubstanceKey, Long> required = Map.of(targetKey, units);
        UnlockGuide unlock = buildUnlockGuide(ctx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                targetKey.id().toString(), required, Set.of());
        return buildPlan(ctx, TerminalBatchPlanner.TargetKind.SUBSTANCE,
                targetKey.id().toString(), targetKey.phase().name().toLowerCase(Locale.ROOT),
                qty, 1000, required, 0L, 0, 1, "", Set.of(), unlock);
    }

    private static RoutePlan buildPlan(
            Context ctx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            String phase,
            int qty,
            int outputPerBatch,
            Map<SubstanceKey, Long> required,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            String requiredAdvancement,
            Set<String> excluded,
            UnlockGuide unlock) {
        var idx = FeedstockIndex.of(ctx.chemistry());
        Map<SubstanceKey, Long> deficit = new TreeMap<>();
        for (var e : required.entrySet()) {
            long have = ctx.networkStock().getOrDefault(e.getKey(), 0L);
            long need = Math.max(0L, e.getValue() - have);
            if (need > 0L) deficit.put(e.getKey(), need);
        }

        var target = new RouteTarget(targetKind, targetId, qty, required, deficit,
                synthEnergy, synthTicks, requiredPressure, excluded);
        Set<SubstanceKey> wantedKeys = target.needed().keySet();

        Map<SubstanceKey, List<SubstanceSourceOption>> sourcesBySub = new LinkedHashMap<>();
        for (SubstanceKey key : required.keySet()) {
            sourcesBySub.put(key, RouteSources.collectSubstanceSources(ctx, idx, key, wantedKeys, excluded, DEFAULT_SOURCE_LIMIT));
        }

        List<AcquisitionRoute> quick = new ArrayList<>();
        // 1. Inventory route (if player carries matching non-circular feedstocks)
        InventoryRoutes.direct(ctx, target)
                .ifPresent(quick::add);
        // 1b. Mixed or intermediate inventory + chemical process route when direct bag decomposition cannot cover 100%
        if (quick.stream().noneMatch(AcquisitionRoute::feedableFromInventory)) {
            InventoryRoutes.chain(ctx, idx, target)
                    .ifPresent(quick::add);
        }

        // 2. 1-item multi-substance synergy route (e.g. Raw Porkchop -> Protein + Water for Slimeball)
        if (wantedKeys.size() >= 2) {
            DecompositionRoutes.synergy(ctx, idx, target)
                    .ifPresent(quick::add);
        }

        // 3. Cleanest bulk decomposer combination (high yield & purity, minimal waste)
        DecompositionRoutes.combination(ctx, idx, target, false)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 4. Low-cost / early-game pure decomposer combination (e.g. Rotten Flesh + Water)
        DecompositionRoutes.combination(ctx, idx, target, true)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 5. Primal Converter shortcut (when at least one needed element is Primal-eligible)
        DecompositionRoutes.primalShortcut(ctx, idx, target)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 6. Chemistry chain + feedstock fallback (crucial for targets like Diamond with zero non-circular decomp sources!)
        Optional<AcquisitionRoute> chemChain = MachineRoutes.chain(ctx, idx, target, false);
        if (quick.stream().noneMatch(r -> r.kind() != RouteKind.INVENTORY)) {
            chemChain.ifPresent(route -> addIfDistinct(quick, route));
        } else if (chemChain.isPresent() && chemChain.get().feedstocks().stream().anyMatch(f -> !f.fluid())) {
            // Also include when chemistry chain is clearly the primary non-circular path for a substance
            if (quick.stream().noneMatch(r -> r.kind() == RouteKind.CLEAN_DECOMPOSE || r.kind() == RouteKind.SYNERGY_DECOMPOSE)) {
                addIfDistinct(quick, chemChain.get());
            }
        }

        // Automated / renewable routes tab
        List<AcquisitionRoute> automated = new ArrayList<>();
        MachineRoutes.chain(ctx, idx, target, true)
                .ifPresent(automated::add);
        if (automated.isEmpty()) {
            chemChain.ifPresent(automated::add);
        }

        // Sample excluded items to display transparently in the UI ("Anti-circular filter")
        List<String> excludedSamples = selectExcludedSamples(targetId, excluded, ctx.itemExists());

        return new RoutePlan(
                Status.OK,
                targetKind,
                targetId,
                phase,
                qty,
                outputPerBatch,
                required,
                deficit,
                synthEnergy,
                synthTicks,
                requiredPressure,
                requiredAdvancement,
                excludedSamples,
                excluded.size(),
                unlock,
                quick,
                automated,
                sourcesBySub);
    }

    private static Set<String> buildExcludedItems(Context ctx, String targetId, Map<SubstanceKey, Long> targetMatter) {
        Set<String> excluded = new LinkedHashSet<>();
        excluded.add(targetId);
        var policy = ctx.chemistry().synthesisPolicy();
        String canonical = policy.canonicalTarget(targetId);
        excluded.add(canonical);
        // Same research family (e.g. slime_ball + slime_block, all 19 diamond items, blaze_rod + blaze_powder + blaze_block)
        ctx.research().forItem(targetId).ifPresent(family -> excluded.addAll(family.items()));
        ctx.research().forItem(canonical).ifPresent(family -> excluded.addAll(family.items()));
        var index = FeedstockIndex.of(ctx.chemistry()).production;
        excluded.addAll(index.equivalents(canonical));
        excluded.addAll(index.sameComposition(targetMatter));
        return excluded;
    }

    private static UnlockGuide buildUnlockGuide(
            Context ctx,
            TerminalBatchPlanner.TargetKind kind,
            String targetId,
            Map<SubstanceKey, Long> matter,
            Set<String> excluded) {
        if (!ctx.researchEnabled()) return UnlockGuide.UNLOCKED;
        boolean known = switch (kind) {
            case SYNTHESIS_ITEM, SYNTHESIS_FLUID -> ctx.allowsSynthesis().test(targetId);
            case SUBSTANCE -> matter.keySet().stream().allMatch(ctx.knowsSubstance());
        };
        if (known) return UnlockGuide.UNLOCKED;

        var chemistry = ctx.chemistry();
        var idx = FeedstockIndex.of(chemistry);
        var modRanks = RouteSources.modRankMap(ctx.modPriority());

        MaterialResearch family = kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM
                ? ctx.research().forItem(targetId).orElse(null)
                : null;
        String familyId = family != null ? family.id() : "";
        String familyName = family != null ? family.name() : "";
        boolean derivable = family != null && family.derive();
        long deriveMatterSum = RouteAccounting.sumMatterExact(matter).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
        long derivePrimal = family != null ? family.derivePrimal()
                : (deriveMatterSum > 0L ? MaterialResearch.derivePrice(deriveMatterSum) : 0L);
        int discoveryTier = family != null && family.discoveryTier() != null ? family.discoveryTier().ordinal() + 1 : 0;
        String reqDim = family != null ? family.requiredDimension() : "";

        Set<SubstanceKey> missingSubs = new LinkedHashSet<>();
        List<UnlockSubstanceStep> steps = new ArrayList<>();
        for (SubstanceKey key : matter.keySet()) {
            boolean subKnown = ctx.knowsSubstance().test(key);
            if (!subKnown) missingSubs.add(key);
            String sampleId = "";
            int sampleVariants = 0;
            List<String> sampleVariantIds = List.of();
            boolean sampleInv = false;
            if (!subKnown) {
                var best = RouteSources.findBestSingleSubstanceItem(ctx, idx, key, matter.keySet(), excluded, modRanks, false);
                if (best != null) {
                    sampleId = best.rep().id();
                    sampleVariants = best.rep().extraVariants();
                    sampleVariantIds = best.rep().variantIds();
                    sampleInv = best.rep().inInventory();
                }
            }
            steps.add(new UnlockSubstanceStep(key, subKnown, sampleId, sampleVariants, sampleVariantIds, sampleInv));
        }

        // Look for a single non-family item that teaches multiple missing substances at once (e.g. Raw Porkchop!)
        String oneItemId = "";
        int oneItemVariants = 0;
        List<String> oneItemVariantIds = List.of();
        boolean oneItemInv = false;
        if (!missingSubs.isEmpty()) {
            Predicate<String> allowedFeed = id -> isFeedstockCandidate(chemistry.synthesisPolicy(), ctx.itemExists(), id);
            double bestScore = Double.NEGATIVE_INFINITY;
            for (ItemGroup group : idx.groups) {
                int covered = group.coveredCount(missingSubs);
                if (covered <= 0) continue;
                var rep = RouteSources.pickRepresentative(group, excluded, allowedFeed, ctx.playerInventory(), modRanks);
                if (rep == null) continue;
                if (group.unwantedExoticCount(missingSubs) > 0) continue;
                double score = covered * 250.0
                        + (rep.inInventory() ? 90.0 : 0.0)
                        + group.purityPercent(missingSubs) * 1.4
                        - (group.energy() / 2000.0)
                        - (group.itemCount() > 1 ? 20.0 : 0.0)
                        + (RouteSources.isVanilla(rep.id()) ? 15.0 : 0.0);
                if (score > bestScore) {
                    bestScore = score;
                    oneItemId = rep.id();
                    oneItemVariants = rep.extraVariants();
                    oneItemVariantIds = rep.variantIds();
                    oneItemInv = rep.inInventory();
                }
            }
        }

        String fallbackSample = "";
        if (family != null && oneItemId.isEmpty()) {
            fallbackSample = family.items().stream()
                    .filter(ctx.itemExists())
                    .min(Comparator.comparing((String id) -> !id.equals(targetId)).thenComparing(Comparator.naturalOrder()))
                    .orElse(targetId);
        }

        return new UnlockGuide(true, familyId, familyName, derivable, derivePrimal, discoveryTier, reqDim,
                steps, oneItemId, oneItemVariants, oneItemVariantIds, oneItemInv, fallbackSample);
    }

    private static List<String> selectExcludedSamples(String targetId, Set<String> excluded, Predicate<String> itemExists) {
        List<String> list = new ArrayList<>();
        if (!targetId.isEmpty() && excluded.contains(targetId)) list.add(targetId);
        excluded.stream()
                .filter(id -> !id.equals(targetId) && itemExists.test(id))
                .sorted(Comparator.comparingInt((String id) -> RouteSources.isVanilla(id) ? 0 : 1).thenComparing(Comparator.naturalOrder()))
                .limit(3)
                .forEach(list::add);
        return List.copyOf(list);
    }

    private static void addIfDistinct(List<AcquisitionRoute> list, AcquisitionRoute candidate) {
        List<String> candSig = candidate.feedstocks().stream().map(f -> (f.fluid() ? "f:" : "i:") + f.id()).toList();
        List<String> candSteps = candidate.steps().stream().map(s -> s.machine() + ":" + s.choiceId()).toList();
        for (var existing : list) {
            if (existing.kind() == RouteKind.INVENTORY) continue;
            List<String> exSig = existing.feedstocks().stream().map(f -> (f.fluid() ? "f:" : "i:") + f.id()).toList();
            List<String> exSteps = existing.steps().stream().map(s -> s.machine() + ":" + s.choiceId()).toList();
            if (exSig.equals(candSig) && exSteps.equals(candSteps)) return;
        }
        list.add(candidate);
    }

    private static Map<SubstanceKey, Long> scale(Map<SubstanceKey, Long> base, int qty) {
        Map<SubstanceKey, Long> out = new TreeMap<>();
        for (var e : base.entrySet()) {
            out.put(e.getKey(), Math.multiplyExact(e.getValue(), (long) qty));
        }
        return out;
    }

    private static RoutePlan empty(
            Status status, TerminalBatchPlanner.TargetKind kind, String id, String phase, int qty) {
        return new RoutePlan(status, kind, id, phase, qty, 1, Map.of(), Map.of(), 0L, 0, 1, "",
                List.of(), 0, UnlockGuide.UNLOCKED, List.of(), List.of(), Map.of());
    }
}
