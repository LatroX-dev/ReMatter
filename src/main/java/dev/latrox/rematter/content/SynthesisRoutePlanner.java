package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisConfig;
import dev.latrox.rematter.chemistry.SynthesisPolicy;
import dev.latrox.rematter.chemistry.SynthesisRequirement;
import dev.latrox.rematter.primal.PrimalPricing;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.function.Predicate;

/**
 * Pure, deterministic, cycle-safe route planner that recommends the fastest non-circular ways
 * to acquire any allowlisted synthesis item/fluid or chemistry substance — combining existing
 * network stock, player inventory feedstocks, grouped Decomposer profiles, renewable environment
 * sources, multi-step chemical processes, and Primal Converter shortcuts.
 */
public final class SynthesisRoutePlanner {
    public static final int MAX_DEPTH = 6;
    public static final int MAX_QUANTITY = TerminalBatchPlanner.MAX_REQUEST_BATCHES;
    public static final int DEFAULT_SOURCE_LIMIT = 8;

    private static final Set<String> PRECIOUS_BYPRODUCTS = Set.of(
            "rematter:diamond", "rematter:emerald", "rematter:netherite", "rematter:echo",
            "rematter:primal_matter", "rematter:amethyst", "rematter:sculk");

    private static final Map<ChemistryRegistry, CachedIndex> INDEX_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    public enum Status {
        OK,
        NOT_SYNTHESIZABLE,
        UNKNOWN_TARGET,
        BATCH_LIMIT_EXCEEDED
    }

    public enum RouteKind {
        INVENTORY,
        SYNERGY_DECOMPOSE,
        CLEAN_DECOMPOSE,
        EARLY_DECOMPOSE,
        PRIMAL_SHORTCUT,
        CHEMISTRY_CHAIN,
        AUTOMATED
    }

    public enum SourceType {
        DECOMPOSE_ITEM,
        DECOMPOSE_FLUID,
        ENVIRONMENT,
        PROCESS,
        PRIMAL
    }

    public record Context(
            ChemistryRegistry chemistry,
            ResearchCatalogue research,
            Predicate<String> itemExists,
            Predicate<String> fluidExists,
            List<String> modPriority,
            Map<SubstanceKey, Long> networkStock,
            Map<String, Integer> playerInventory,
            boolean researchEnabled,
            Predicate<String> allowsSynthesis,
            Predicate<SubstanceKey> knowsSubstance,
            String currentDimension) {
        public Context {
            Objects.requireNonNull(chemistry, "chemistry");
            research = research == null ? ResearchCatalogue.EMPTY : research;
            itemExists = itemExists == null ? id -> true : itemExists;
            fluidExists = fluidExists == null ? id -> true : fluidExists;
            modPriority = modPriority == null ? SynthesisConfig.modPriority() : List.copyOf(modPriority);
            networkStock = networkStock == null ? Map.of() : Map.copyOf(networkStock);
            playerInventory = playerInventory == null ? Map.of() : Map.copyOf(playerInventory);
            allowsSynthesis = allowsSynthesis == null ? id -> true : allowsSynthesis;
            knowsSubstance = knowsSubstance == null ? key -> true : knowsSubstance;
            currentDimension = currentDimension == null ? "" : currentDimension;
        }
    }

    public record FeedstockUse(
            boolean fluid,
            String id,
            int count,
            int extraVariants,
            List<String> variantIds,
            int batches,
            long energy,
            int ticks,
            boolean inInventory,
            int ownedCount) {
        public FeedstockUse {
            Objects.requireNonNull(id, "id");
            variantIds = List.copyOf(variantIds);
        }
    }

    public record ProcessStep(
            MachineKind machine,
            String choiceId,
            int batches,
            long energy,
            int ticks,
            int minField,
            String catalyst,
            String dimensionHint) {
        public ProcessStep {
            Objects.requireNonNull(machine, "machine");
            Objects.requireNonNull(choiceId, "choiceId");
            catalyst = catalyst == null ? "" : catalyst;
            dimensionHint = dimensionHint == null ? "" : dimensionHint;
        }
    }

    public record AcquisitionRoute(
            RouteKind kind,
            String tagKey,
            List<FeedstockUse> feedstocks,
            List<ProcessStep> steps,
            Map<SubstanceKey, Long> surplus,
            long totalEnergy,
            int totalTicks,
            int purityPercent,
            boolean fullyCoveredByBag,
            boolean renewable,
            int requiredField,
            int requiredPressure,
            String noteKey) {
        public AcquisitionRoute {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(tagKey, "tagKey");
            feedstocks = List.copyOf(feedstocks);
            steps = List.copyOf(steps);
            surplus = Map.copyOf(surplus);
            noteKey = noteKey == null ? "" : noteKey;
        }

        /** True when every non-fluid feedstock in this route is available in the player's inventory and covers the full deficit. */
        public boolean feedableFromInventory() {
            if (kind == RouteKind.INVENTORY && !fullyCoveredByBag) return false;
            if (feedstocks.isEmpty() || feedstocks.size() > dev.latrox.rematter.network.RouteJobPayload.MAX_FEEDS) {
                return false;
            }
            Map<String, Long> neededById = new HashMap<>();
            Map<String, Integer> ownedById = new HashMap<>();
            for (var feed : feedstocks) {
                if (feed.fluid() || !feed.inInventory() || feed.count() <= 0
                        || feed.count() > dev.latrox.rematter.network.RouteJobPayload.FeedEntry.MAX_FEED_COUNT) {
                    return false;
                }
                neededById.merge(feed.id(), (long) feed.count(), Long::sum);
                ownedById.merge(feed.id(), feed.ownedCount(), Math::min);
            }
            for (var e : neededById.entrySet()) {
                long need = e.getValue();
                if (need > ownedById.getOrDefault(e.getKey(), 0)
                        || need > dev.latrox.rematter.network.RouteJobPayload.FeedEntry.MAX_FEED_COUNT) {
                    return false;
                }
            }
            return true;
        }

        /** True when this route only requires decomposing feedstocks without downstream processing or synthesis jobs. */
        public boolean isPureDecompose() {
            return !steps.isEmpty() && steps.stream().allMatch(s -> s.machine() == MachineKind.DECOMPOSER);
        }
    }

    public record UnlockSubstanceStep(
            SubstanceKey key,
            boolean known,
            String sampleItemId,
            int sampleVariants,
            List<String> sampleVariantIds,
            boolean sampleInInventory) {
        public UnlockSubstanceStep {
            sampleVariantIds = sampleVariantIds == null ? List.of() : List.copyOf(sampleVariantIds);
        }
    }

    public record UnlockGuide(
            boolean locked,
            String familyId,
            String familyName,
            boolean derivable,
            long derivePrimal,
            int discoveryTier,
            String requiredDimension,
            List<UnlockSubstanceStep> substances,
            String bestOneItemSample,
            int bestOneItemVariants,
            List<String> bestOneItemVariantIds,
            boolean bestOneItemInInventory,
            String fallbackSample) {
        public static final UnlockGuide UNLOCKED = new UnlockGuide(
                false, "", "", false, 0L, 0, "", List.of(), "", 0, List.of(), false, "");

        public UnlockGuide {
            substances = List.copyOf(substances);
            familyId = familyId == null ? "" : familyId;
            familyName = familyName == null ? "" : familyName;
            requiredDimension = requiredDimension == null ? "" : requiredDimension;
            bestOneItemSample = bestOneItemSample == null ? "" : bestOneItemSample;
            bestOneItemVariantIds = bestOneItemVariantIds == null ? List.of() : List.copyOf(bestOneItemVariantIds);
            fallbackSample = fallbackSample == null ? "" : fallbackSample;
        }

        public boolean allSubstancesKnown() {
            return !substances.isEmpty() && substances.stream().allMatch(UnlockSubstanceStep::known);
        }
    }

    public record SubstanceSourceOption(
            SourceType type,
            String id,
            boolean fluid,
            int extraVariants,
            List<String> variantIds,
            long yieldPerBatch,
            int inputBatchCount,
            long energy,
            int ticks,
            int purityPercent,
            boolean inInventory,
            int ownedCount,
            int minField,
            String dimensionHint,
            Map<SubstanceKey, Long> extraOutputs) {
        public SubstanceSourceOption(
                SourceType type, String id, boolean fluid, int extraVariants, long yieldPerBatch,
                int inputBatchCount, long energy, int ticks, int purityPercent, boolean inInventory,
                int ownedCount, int minField, String dimensionHint, Map<SubstanceKey, Long> extraOutputs) {
            this(type, id, fluid, extraVariants, List.of(), yieldPerBatch, inputBatchCount, energy, ticks,
                    purityPercent, inInventory, ownedCount, minField, dimensionHint, extraOutputs);
        }
        public SubstanceSourceOption {
            variantIds = variantIds == null ? List.of() : List.copyOf(variantIds);
            extraOutputs = Map.copyOf(extraOutputs);
            dimensionHint = dimensionHint == null ? "" : dimensionHint;
        }
    }

    public record RoutePlan(
            Status status,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            String phase,
            int quantity,
            int outputPerBatch,
            Map<SubstanceKey, Long> requiredMatter,
            Map<SubstanceKey, Long> deficitMatter,
            long synthesisEnergy,
            int synthesisTicks,
            int requiredPressure,
            String requiredAdvancement,
            List<String> excludedSampleIds,
            int excludedTotalCount,
            UnlockGuide unlock,
            List<AcquisitionRoute> quickRoutes,
            List<AcquisitionRoute> automatedRoutes,
            Map<SubstanceKey, List<SubstanceSourceOption>> sourcesBySubstance) {
        public RoutePlan {
            requiredMatter = Map.copyOf(requiredMatter);
            deficitMatter = Map.copyOf(deficitMatter);
            excludedSampleIds = List.copyOf(excludedSampleIds);
            quickRoutes = List.copyOf(quickRoutes);
            automatedRoutes = List.copyOf(automatedRoutes);
            sourcesBySubstance = Map.copyOf(sourcesBySubstance);
            requiredAdvancement = requiredAdvancement == null ? "" : requiredAdvancement;
            phase = phase == null ? "" : phase;
        }
    }

    private record GroupKey(int itemCount, Map<SubstanceKey, Long> matter, long energy, int ticks) {}

    private record ItemGroup(
            int itemCount,
            Map<SubstanceKey, Long> matter,
            BigInteger totalMatter,
            long energy,
            int ticks,
            List<String> memberIds,
            int exoticCount) {
        boolean pureFor(Set<SubstanceKey> wanted) {
            return wanted.containsAll(matter.keySet());
        }

        BigInteger usefulAmount(Set<SubstanceKey> wanted) {
            BigInteger sum = BigInteger.ZERO;
            for (var e : matter.entrySet()) {
                if (wanted.contains(e.getKey()) && e.getValue() > 0L) {
                    sum = sum.add(BigInteger.valueOf(e.getValue()));
                }
            }
            return sum;
        }

        int purityPercent(Set<SubstanceKey> wanted) {
            return purityPercentExact(usefulAmount(wanted), totalMatter, 0);
        }

        int unwantedExoticCount(Set<SubstanceKey> wanted) {
            int count = 0;
            for (var key : matter.keySet()) {
                if (!wanted.contains(key) && isExoticSubstance(key)) count++;
            }
            return count;
        }

        int coveredCount(Set<SubstanceKey> wanted) {
            int count = 0;
            for (var key : wanted) {
                if (matter.containsKey(key)) count++;
            }
            return count;
        }
    }

    private static final class CachedIndex {
        final List<ItemGroup> groups;
        final Map<SubstanceKey, List<ItemGroup>> groupsBySubstance;
        final Map<SubstanceKey, List<FluidProfile>> fluidsBySubstance;
        final Map<SubstanceKey, List<EnvironmentSource>> envBySubstance;
        final Map<SubstanceKey, List<ProcessRecipe>> processesBySubstance;

        CachedIndex(ChemistryRegistry chemistry) {
            Map<GroupKey, List<String>> grouped = new LinkedHashMap<>();
            for (MaterialProfile profile : chemistry.profiles()) {
                if (profile.matter().keySet().stream().anyMatch(ReservedSubstances::reserved)) continue;
                var key = new GroupKey(profile.itemCount(), profile.matter(), profile.decompositionEnergy(), profile.ticks());
                grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(profile.itemId());
            }
            List<ItemGroup> groupList = new ArrayList<>(grouped.size());
            Map<SubstanceKey, List<ItemGroup>> bySub = new HashMap<>();
            for (var entry : grouped.entrySet()) {
                var key = entry.getKey();
                BigInteger total = BigInteger.ZERO;
                int exotic = 0;
                for (var m : key.matter().entrySet()) {
                    if (m.getValue() > 0L) total = total.add(BigInteger.valueOf(m.getValue()));
                    if (isExoticSubstance(m.getKey())) exotic++;
                }
                var ids = List.copyOf(entry.getValue());
                var group = new ItemGroup(key.itemCount(), key.matter(), total, key.energy(), key.ticks(), ids, exotic);
                groupList.add(group);
                for (SubstanceKey sk : key.matter().keySet()) {
                    bySub.computeIfAbsent(sk, ignored -> new ArrayList<>()).add(group);
                }
            }
            Map<SubstanceKey, List<FluidProfile>> fluidMap = new HashMap<>();
            for (FluidProfile fp : chemistry.fluidProfiles()) {
                for (SubstanceKey sk : fp.matter().keySet()) {
                    fluidMap.computeIfAbsent(sk, ignored -> new ArrayList<>()).add(fp);
                }
            }
            Map<SubstanceKey, List<EnvironmentSource>> envMap = new HashMap<>();
            for (EnvironmentSource src : chemistry.environmentSources()) {
                for (SubstanceKey sk : src.outputs().keySet()) {
                    envMap.computeIfAbsent(sk, ignored -> new ArrayList<>()).add(src);
                }
            }
            Map<SubstanceKey, List<ProcessRecipe>> procMap = new HashMap<>();
            for (ProcessRecipe recipe : chemistry.processes()) {
                for (SubstanceKey sk : recipe.outputs().keySet()) {
                    procMap.computeIfAbsent(sk, ignored -> new ArrayList<>()).add(recipe);
                }
            }
            this.groups = List.copyOf(groupList);
            this.groupsBySubstance = bySub;
            this.fluidsBySubstance = fluidMap;
            this.envBySubstance = envMap;
            this.processesBySubstance = procMap;
        }
    }

    private SynthesisRoutePlanner() {}

    private static CachedIndex indexFor(ChemistryRegistry chemistry) {
        return INDEX_CACHE.computeIfAbsent(chemistry, CachedIndex::new);
    }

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
        return collectSubstanceSources(ctx, indexFor(ctx.chemistry()), key, Set.of(key),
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
        var idx = indexFor(chemistry);
        var modRanks = modRankMap(SynthesisConfig.modPriority());

        String bestId = "";
        double bestScore = Double.NEGATIVE_INFINITY;
        for (ItemGroup group : idx.groups) {
            int covered = group.coveredCount(missing);
            if (covered <= 0) continue;
            var rep = pickRepresentative(group, excluded, id -> isFeedstockCandidate(chemistry.synthesisPolicy(), itemExists, id), Map.of(), modRanks);
            if (rep == null) continue;
            if (group.unwantedExoticCount(missing) > 0) continue;
            double score = covered * 200.0
                    + group.purityPercent(missing) * 1.5
                    - (group.energy() / 2000.0)
                    - (group.itemCount() > 1 ? 20.0 : 0.0)
                    + (isVanilla(rep.id()) ? 15.0 : 0.0);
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
        Set<String> excluded = buildExcludedItemsForMatter(ctx, "", profile.matter());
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
        var idx = indexFor(ctx.chemistry());
        Map<SubstanceKey, Long> deficit = new TreeMap<>();
        for (var e : required.entrySet()) {
            long have = ctx.networkStock().getOrDefault(e.getKey(), 0L);
            long need = Math.max(0L, e.getValue() - have);
            if (need > 0L) deficit.put(e.getKey(), need);
        }

        // For route recommendations, always plan against the full required matter if network stock is empty,
        // or against the remaining deficit if partial stock is present (keep full required when already 100% stocked
        // so the player can still inspect routes for future batches).
        Map<SubstanceKey, Long> planningNeed = deficit.isEmpty() ? required : deficit;
        Set<SubstanceKey> wantedKeys = planningNeed.keySet();

        Map<SubstanceKey, List<SubstanceSourceOption>> sourcesBySub = new LinkedHashMap<>();
        for (SubstanceKey key : required.keySet()) {
            sourcesBySub.put(key, collectSubstanceSources(ctx, idx, key, wantedKeys, excluded, DEFAULT_SOURCE_LIMIT));
        }

        List<AcquisitionRoute> quick = new ArrayList<>();
        // 1. Inventory route (if player carries matching non-circular feedstocks)
        buildInventoryRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded)
                .ifPresent(quick::add);
        // 1b. Mixed or intermediate inventory + chemical process route when direct bag decomposition cannot cover 100%
        if (quick.stream().noneMatch(AcquisitionRoute::feedableFromInventory)) {
            buildInventoryChainRoute(ctx, idx, targetKind, targetId, qty, required, deficit, planningNeed,
                    synthEnergy, synthTicks, requiredPressure, excluded)
                    .ifPresent(quick::add);
        }

        // 2. 1-item multi-substance synergy route (e.g. Raw Porkchop -> Protein + Water for Slimeball)
        if (planningNeed.size() >= 2) {
            buildSynergyDecomposeRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded)
                    .ifPresent(quick::add);
        }

        // 3. Cleanest bulk decomposer combination (high yield & purity, minimal waste)
        buildDecomposeComboRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded, false)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 4. Low-cost / early-game pure decomposer combination (e.g. Rotten Flesh + Water)
        buildDecomposeComboRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded, true)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 5. Primal Converter shortcut (when at least one needed element is Primal-eligible)
        buildPrimalShortcutRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded)
                .ifPresent(route -> addIfDistinct(quick, route));

        // 6. Chemistry chain + feedstock fallback (crucial for targets like Diamond with zero non-circular decomp sources!)
        Optional<AcquisitionRoute> chemChain = buildChemistryChainRoute(
                ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded, false);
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
        buildChemistryChainRoute(ctx, idx, targetKind, targetId, qty, planningNeed, synthEnergy, synthTicks, requiredPressure, excluded, true)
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
        // Any profile unified to the same canonical target
        for (MaterialProfile profile : ctx.chemistry().profiles()) {
            if (policy.canonicalTarget(profile.itemId()).equals(canonical)) {
                excluded.add(profile.itemId());
            }
        }
        excluded.addAll(buildExcludedItemsForMatter(ctx, targetId, targetMatter));
        return excluded;
    }

    private static Set<String> buildExcludedItemsForMatter(Context ctx, String targetId, Map<SubstanceKey, Long> targetMatter) {
        Set<String> excluded = new LinkedHashSet<>();
        if (targetMatter.isEmpty()) return excluded;
        for (MaterialProfile profile : ctx.chemistry().profiles()) {
            if (profile.itemId().equals(targetId)) {
                excluded.add(profile.itemId());
                continue;
            }
            if (isExactMultiple(profile.matter(), targetMatter)) {
                excluded.add(profile.itemId());
            }
        }
        return excluded;
    }

    /** True when candidate has the exact same substance keys and a constant positive ratio to target. */
    static boolean isExactMultiple(Map<SubstanceKey, Long> candidate, Map<SubstanceKey, Long> target) {
        if (candidate.size() != target.size() || candidate.isEmpty()) return false;
        if (!candidate.keySet().equals(target.keySet())) return false;
        long firstCand = -1L;
        long firstTarg = -1L;
        for (var e : target.entrySet()) {
            long c = candidate.getOrDefault(e.getKey(), 0L);
            long t = e.getValue();
            if (c <= 0L || t <= 0L) return false;
            if (firstCand < 0L) {
                firstCand = c;
                firstTarg = t;
            } else {
                // Cross-multiply to compare c / t == firstCand / firstTarg without floating point error
                if (java.math.BigInteger.valueOf(c).multiply(java.math.BigInteger.valueOf(firstTarg))
                        .compareTo(java.math.BigInteger.valueOf(firstCand).multiply(java.math.BigInteger.valueOf(t))) != 0) {
                    return false;
                }
            }
        }
        return true;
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
        var idx = indexFor(chemistry);
        var modRanks = modRankMap(ctx.modPriority());

        MaterialResearch family = kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM
                ? ctx.research().forItem(targetId).orElse(null)
                : null;
        String familyId = family != null ? family.id() : "";
        String familyName = family != null ? family.name() : "";
        boolean derivable = family != null && family.derive();
        long deriveMatterSum = sumMatterExact(matter).min(BigInteger.valueOf(Long.MAX_VALUE)).longValue();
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
                var best = findBestSingleSubstanceItem(ctx, idx, key, matter.keySet(), excluded, modRanks, false);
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
                var rep = pickRepresentative(group, excluded, allowedFeed, ctx.playerInventory(), modRanks);
                if (rep == null) continue;
                if (group.unwantedExoticCount(missingSubs) > 0) continue;
                double score = covered * 250.0
                        + (rep.inInventory() ? 90.0 : 0.0)
                        + group.purityPercent(missingSubs) * 1.4
                        - (group.energy() / 2000.0)
                        - (group.itemCount() > 1 ? 20.0 : 0.0)
                        + (isVanilla(rep.id()) ? 15.0 : 0.0);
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

    private static Optional<AcquisitionRoute> buildInventoryRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> needed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded) {
        if (ctx.playerInventory().isEmpty()) return Optional.empty();
        var modRanks = modRankMap(ctx.modPriority());

        Map<SubstanceKey, Long> remaining = new TreeMap<>(needed);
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
                    if (owned <= 0 || usedItemIds.contains(itemId) || excluded.contains(itemId)) continue;
                    if (!isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), itemId)) continue;
                    MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
                    if (profile == null || owned < profile.itemCount() || profile.matter().size() > 4) continue;
                    int covered = 0;
                    for (SubstanceKey k : remKeys) {
                        if (profile.matter().containsKey(k)) covered++;
                    }
                    if (covered == 0) continue;
                    BigInteger totalMatter = sumMatterExact(profile.matter());
                    BigInteger useful = BigInteger.ZERO;
                    int unwantedExotic = 0;
                    for (var m : profile.matter().entrySet()) {
                        if (remKeys.contains(m.getKey())) {
                            if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                        } else if (isExoticSubstance(m.getKey())) {
                            unwantedExotic++;
                        }
                    }
                    if (unwantedExotic > 0) continue;
                    double purity = purityDoubleExact(useful, totalMatter);
                    double score = covered * 180.0 + purity * 1.5 - (profile.decompositionEnergy() / 4000.0);
                    if (score > bestScore) {
                        bestScore = score;
                        bestGroup = new ItemGroup(profile.itemCount(), profile.matter(), totalMatter,
                                profile.decompositionEnergy(), profile.ticks(), List.of(itemId), 0);
                        bestRep = new Rep(itemId, 0, List.of(itemId), true, owned);
                    }
                }
                if (bestGroup == null || bestRep == null) break;
                usedItemIds.add(bestRep.id());

                int cappedOwned = Math.min(bestRep.ownedCount(), dev.latrox.rematter.network.RouteJobPayload.FeedEntry.MAX_FEED_COUNT);
                int maxOwnedBatches = cappedOwned / bestGroup.itemCount();
                int neededBatches = 0;
                for (var e : remaining.entrySet()) {
                    long yield = bestGroup.matter().getOrDefault(e.getKey(), 0L);
                    if (yield > 0L) {
                        neededBatches = Math.max(neededBatches, (int) Math.min(Integer.MAX_VALUE, ceilDiv(e.getValue(), yield)));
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
            // If only liquid water remains missing, check if water fluid can cover it cleanly (note as fluid needed)
            boolean allCovered = remaining.isEmpty();
            if (!allCovered && remaining.size() == 1 && remaining.containsKey(SubstanceKey.of("rematter:water", Phase.LIQUID))) {
                var waterFluid = ctx.chemistry().fluidProfile("minecraft:water").orElse(null);
                if (waterFluid != null && ctx.fluidExists().test("minecraft:water")) {
                    long wNeed = remaining.get(SubstanceKey.of("rematter:water", Phase.LIQUID));
                    long wYield = waterFluid.matter().getOrDefault(SubstanceKey.of("rematter:water", Phase.LIQUID), 1000L);
                    if (wYield <= 0L) return Optional.empty();
                    int wBatches = Math.toIntExact(ceilDiv(wNeed, wYield));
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
            int totalDecompBatches = sumFeedBatchesExact(feeds);
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose", totalDecompBatches, decompEnergy, decompTicks, 0, "", ""));
            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);
            int purity = purityPercentExact(totalUseful, totalRaw, 100);
            String noteKey = allCovered ? "screen.rematter.route.note.inv_full" : "screen.rematter.route.note.inv_partial";
            return Optional.of(new AcquisitionRoute(
                    RouteKind.INVENTORY,
                    "screen.rematter.route.tag.inventory",
                    feeds, steps, surplus,
                    Math.addExact(decompEnergy, synthEnergy),
                    Math.addExact(decompTicks, synthTicks),
                    purity,
                    allCovered,
                    false,
                    0,
                    requiredPressure,
                    noteKey));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /**
     * Builds a fully covered inventory + chemical process chain when direct bag decomposition alone cannot satisfy
     * {@code planningNeed}. Supports both mixed direct+chain routes (e.g. Sand + Dirt for 2,000 Silica) and
     * intermediate feedstocks carried in the bag (e.g. Sand -> Silica -> Silicon via Silica Electrolysis).
     * Never falls back to environment extractors or fluid feeds so partial inventory coverage remains unfeedable.
     */
    private static Optional<AcquisitionRoute> buildInventoryChainRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> required,
            Map<SubstanceKey, Long> deficit,
            Map<SubstanceKey, Long> planningNeed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded) {
        if (ctx.playerInventory().isEmpty() || planningNeed.isEmpty()) return Optional.empty();

        Map<String, Integer> bagRemaining = new LinkedHashMap<>();
        for (var entry : ctx.playerInventory().entrySet()) {
            String itemId = entry.getKey();
            int owned = entry.getValue();
            if (owned <= 0 || excluded.contains(itemId)) continue;
            if (!isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), itemId)) continue;
            MaterialProfile profile = ctx.chemistry().profile(itemId).orElse(null);
            if (profile == null || owned < profile.itemCount() || profile.matter().size() > 4) continue;
            int cappedOwned = Math.min(owned, dev.latrox.rematter.network.RouteJobPayload.FeedEntry.MAX_FEED_COUNT);
            if (cappedOwned >= profile.itemCount()) {
                bagRemaining.put(itemId, cappedOwned);
            }
        }
        if (bagRemaining.isEmpty()) return Optional.empty();

        Map<SubstanceKey, Long> remaining = new TreeMap<>(planningNeed);
        Map<SubstanceKey, Long> virtualStock = new HashMap<>();
        if (!deficit.isEmpty()) {
            for (var entry : ctx.networkStock().entrySet()) {
                long have = entry.getValue();
                long reservedForTopLevel = Math.min(have, required.getOrDefault(entry.getKey(), 0L));
                long freeStock = have - reservedForTopLevel;
                if (freeStock > 0L) virtualStock.put(entry.getKey(), freeStock);
            }
        }
        Map<String, Integer> usedBatchesByItem = new LinkedHashMap<>();
        LinkedHashMap<String, ProcessStep> mergedSteps = new LinkedHashMap<>();
        int maxProcessSteps = (targetKind == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM
                || targetKind == TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID)
                ? TerminalBatchPlanner.MAX_STEPS - 1
                : TerminalBatchPlanner.MAX_STEPS;
        int[] maxField = {0};
        int[] budget = {128};

        try {
            // Phase 1: consume direct non-circular feedstocks from the player's inventory first.
            consumeDirectFromBag(ctx, remaining, bagRemaining, usedBatchesByItem, virtualStock);

            // Phase 2: resolve leftover needs via chemical process chains backed exclusively by virtualStock + bag.
            Set<SubstanceKey> overallWanted = planningNeed.keySet();
            for (var entry : remaining.entrySet()) {
                if (budget[0] <= 0
                        || !resolveSubstanceFromBag(ctx, idx, entry.getKey(), entry.getValue(), overallWanted,
                                new HashSet<>(), bagRemaining, usedBatchesByItem, virtualStock, mergedSteps,
                                maxProcessSteps, maxField, budget)) {
                    return Optional.empty();
                }
            }
            if (usedBatchesByItem.isEmpty() || mergedSteps.isEmpty()
                    || usedBatchesByItem.size() > dev.latrox.rematter.network.RouteJobPayload.MAX_FEEDS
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
                        || count > dev.latrox.rematter.network.RouteJobPayload.FeedEntry.MAX_FEED_COUNT) {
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
            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);
            totalEnergy = Math.addExact(totalEnergy, synthEnergy);
            totalTicks = Math.addExact(totalTicks, synthTicks);

            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            for (var e : virtualStock.entrySet()) {
                long initialFree = deficit.isEmpty() ? 0L
                        : Math.max(0L, ctx.networkStock().getOrDefault(e.getKey(), 0L)
                                - Math.min(ctx.networkStock().getOrDefault(e.getKey(), 0L), required.getOrDefault(e.getKey(), 0L)));
                long created = e.getValue() - initialFree;
                if (created > 0L) surplus.put(e.getKey(), created);
            }
            BigInteger totalNeededUnits = sumMatterExact(planningNeed);
            BigInteger totalSurplus = sumMatterExact(surplus);
            int purity = purityPercentExact(totalNeededUnits, totalNeededUnits.add(totalSurplus), 100);

            AcquisitionRoute route = new AcquisitionRoute(
                    RouteKind.CHEMISTRY_CHAIN,
                    "screen.rematter.route.tag.chemistry",
                    feeds, steps, surplus,
                    totalEnergy, totalTicks,
                    purity, true, false, maxField[0], requiredPressure,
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
                BigInteger totalMatter = sumMatterExact(profile.matter());
                BigInteger useful = BigInteger.ZERO;
                int unwantedExotic = 0;
                for (var m : profile.matter().entrySet()) {
                    if (remKeys.contains(m.getKey())) {
                        if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                    } else if (isExoticSubstance(m.getKey())) {
                        unwantedExotic++;
                    }
                }
                if (unwantedExotic > 0) continue;
                double purity = purityDoubleExact(useful, totalMatter);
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
                    neededBatches = Math.max(neededBatches, (int) Math.min(Integer.MAX_VALUE, ceilDiv(e.getValue(), yield)));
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
                BigInteger totalMatter = sumMatterExact(profile.matter());
                BigInteger useful = BigInteger.ZERO;
                int unwantedExotic = 0;
                for (var m : profile.matter().entrySet()) {
                    if (wanted.contains(m.getKey())) {
                        if (m.getValue() > 0L) useful = useful.add(BigInteger.valueOf(m.getValue()));
                    } else if (isExoticSubstance(m.getKey())) {
                        unwantedExotic++;
                    }
                }
                if (unwantedExotic > 0) continue;
                double purity = purityDoubleExact(useful, totalMatter);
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
            int neededBatches = (int) Math.min(Integer.MAX_VALUE, ceilDiv(deficit, yield));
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
            CachedIndex idx,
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

        List<ProcessRecipe> candidates = idx.processesBySubstance.getOrDefault(key, List.of()).stream()
                .filter(r -> r.inputs().keySet().stream().noneMatch(visiting::contains))
                .sorted(Comparator
                        .comparingInt((ProcessRecipe r) -> r.type() == ProcessType.TRANSMUTATION ? 1 : 0)
                        .thenComparingInt((ProcessRecipe r) -> -countOverlap(r.outputs().keySet(), overallWanted))
                        .thenComparingInt(ProcessRecipe::minField)
                        .thenComparingLong(ProcessRecipe::energy)
                        .thenComparing(r -> r.id().toString()))
                .toList();
        if (candidates.isEmpty()) return false;

        Set<SubstanceKey> nextVisiting = new HashSet<>(visiting);
        nextVisiting.add(key);

        for (ProcessRecipe recipe : candidates) {
            if (budget[0] <= 0) return false;
            long yield = recipe.outputs().getOrDefault(key, 0L);
            if (yield <= 0L) continue;
            long rawBatches = ceilDiv(deficit, yield);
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
            if (!mergeStepBounded(branchSteps, new ProcessStep(machine, recipe.id().toString(), batches,
                    Math.multiplyExact(recipe.energy(), (long) batches),
                    Math.multiplyExact(recipe.ticks(), batches),
                    recipe.minField(), recipe.catalyst(), ""))) {
                continue;
            }
            if (branchSteps.size() > maxProcessSteps
                    || branchUsed.size() > dev.latrox.rematter.network.RouteJobPayload.MAX_FEEDS) {
                continue;
            }
            creditOutputs(recipe.outputs(), batches, key, deficit, branchStock);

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

    private static boolean mergeStepBounded(LinkedHashMap<String, ProcessStep> map, ProcessStep step) {
        String key = step.machine().name() + ":" + step.choiceId();
        ProcessStep prev = map.get(key);
        if (prev == null) {
            if (step.batches() <= 0 || step.batches() > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
            map.put(key, step);
            return true;
        }
        long sumBatches = (long) prev.batches() + (long) step.batches();
        if (sumBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
        map.put(key, new ProcessStep(
                prev.machine(), prev.choiceId(),
                (int) sumBatches,
                Math.addExact(prev.energy(), step.energy()),
                Math.addExact(prev.ticks(), step.ticks()),
                Math.max(prev.minField(), step.minField()),
                prev.catalyst().isEmpty() ? step.catalyst() : prev.catalyst(),
                prev.dimensionHint().isEmpty() ? step.dimensionHint() : prev.dimensionHint()));
        return true;
    }

    private static Optional<AcquisitionRoute> buildSynergyDecomposeRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> needed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded) {
        var modRanks = modRankMap(ctx.modPriority());
        Set<SubstanceKey> wantedKeys = needed.keySet();

        ItemGroup bestGroup = null;
        Rep bestRep = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        Predicate<String> allowedFeed = id -> isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), id);
        for (ItemGroup group : idx.groups) {
            int covered = group.coveredCount(wantedKeys);
            if (covered < 2) continue;
            var rep = pickRepresentative(group, excluded, allowedFeed, ctx.playerInventory(), modRanks);
            if (rep == null) continue;
            if (group.unwantedExoticCount(wantedKeys) > 0) continue;
            int purity = group.purityPercent(wantedKeys);
            if (purity < 50) continue;
            double score = covered * 300.0
                    + (covered == wantedKeys.size() ? 250.0 : 0.0)
                    + purity * 2.0
                    - (group.energy() / 2500.0)
                    - (group.itemCount() > 1 ? 25.0 : 0.0)
                    + (isVanilla(rep.id()) ? 20.0 : 0.0);
            if (score > bestScore) {
                bestScore = score;
                bestGroup = group;
                bestRep = rep;
            }
        }
        if (bestGroup == null || bestRep == null) return Optional.empty();

        // Compute batches needed to cover all substances this synergy item supplies
        int batches = 1;
        for (var e : needed.entrySet()) {
            long yield = bestGroup.matter().getOrDefault(e.getKey(), 0L);
            if (yield > 0L) {
                long rawBatches = ceilDiv(e.getValue(), yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) {
                    return Optional.empty();
                }
                batches = Math.max(batches, (int) rawBatches);
            }
        }
        try {
            Map<SubstanceKey, Long> remaining = new TreeMap<>(needed);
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
                if (!fillRemainingWithDecomposer(ctx, idx, remaining, wantedKeys, excluded, modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
                energy = sumFeedEnergyExact(feeds);
                ticks = sumFeedTicksExact(feeds);
            }

            List<ProcessStep> steps = new ArrayList<>();
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                    sumFeedBatchesExact(feeds), energy, ticks, 0, "", ""));
            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);
            int purity = purityPercentExact(totalUseful, totalRaw, 100);
            return Optional.of(new AcquisitionRoute(
                    RouteKind.SYNERGY_DECOMPOSE,
                    "screen.rematter.route.tag.synergy",
                    feeds, steps, surplus,
                    Math.addExact(energy, synthEnergy), Math.addExact(ticks, synthTicks),
                    purity, false, false, 0, requiredPressure,
                    "screen.rematter.route.note.synergy"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static Optional<AcquisitionRoute> buildDecomposeComboRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> needed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded,
            boolean preferLowCost) {
        var modRanks = modRankMap(ctx.modPriority());
        Map<SubstanceKey, Long> remaining = new TreeMap<>(needed);
        Map<SubstanceKey, Long> surplus = new TreeMap<>();
        List<FeedstockUse> feeds = new ArrayList<>();

        try {
            if (!fillRemainingWithDecomposer(ctx, idx, remaining, needed.keySet(), excluded, modRanks, preferLowCost, feeds, surplus)) {
                return Optional.empty();
            }
            if (feeds.isEmpty()) return Optional.empty();

            long energy = sumFeedEnergyExact(feeds);
            int ticks = sumFeedTicksExact(feeds);
            BigInteger totalNeededUnits = sumMatterExact(needed);
            BigInteger totalSurplus = sumMatterExact(surplus);
            int purity = purityPercentExact(totalNeededUnits, totalNeededUnits.add(totalSurplus), 100);

            List<ProcessStep> steps = new ArrayList<>();
            steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                    sumFeedBatchesExact(feeds), energy, ticks, 0, "", ""));
            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);

            return Optional.of(new AcquisitionRoute(
                    preferLowCost ? RouteKind.EARLY_DECOMPOSE : RouteKind.CLEAN_DECOMPOSE,
                    preferLowCost ? "screen.rematter.route.tag.early" : "screen.rematter.route.tag.clean_bulk",
                    feeds, steps, surplus,
                    Math.addExact(energy, synthEnergy), Math.addExact(ticks, synthTicks),
                    purity, false, false, 0, requiredPressure,
                    surplus.isEmpty() ? "screen.rematter.route.note.zero_waste" : "screen.rematter.route.note.decomp"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static boolean fillRemainingWithDecomposer(
            Context ctx,
            CachedIndex idx,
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
            FluidProfile bestFluid = findBestFluidProfile(ctx, idx, key, wantedKeys);
            PickedItem bestItem = findBestSingleSubstanceItem(ctx, idx, key, wantedKeys, excluded, modRanks, preferLowCost);

            boolean useFluid = bestFluid != null && (bestItem == null || key.phase() == Phase.LIQUID);
            if (useFluid) {
                long yield = bestFluid.matter().getOrDefault(key, 0L);
                if (yield <= 0L) return false;
                long rawBatches = ceilDiv(need, yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
                int batches = (int) rawBatches;
                long eCost = Math.multiplyExact(bestFluid.decompositionEnergy(), (long) batches);
                int tCost = Math.multiplyExact(bestFluid.ticks(), batches);
                feeds.add(new FeedstockUse(true, bestFluid.fluidId(), Math.multiplyExact(batches, bestFluid.amount()), 0,
                        List.of(bestFluid.fluidId()), batches, eCost, tCost, false, 0));
                applyProduction(bestFluid.matter(), batches, remaining, surplus);
                continue;
            }
            if (bestItem == null) return false;

            long yield = bestItem.group().matter().getOrDefault(key, 0L);
            if (yield <= 0L) return false;
            long rawBatches = ceilDiv(need, yield);
            if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) return false;
            int batches = (int) rawBatches;
            long eCost = Math.multiplyExact(bestItem.group().energy(), (long) batches);
            int tCost = Math.multiplyExact(bestItem.group().ticks(), batches);
            feeds.add(new FeedstockUse(false, bestItem.rep().id(), Math.multiplyExact(batches, bestItem.group().itemCount()),
                    bestItem.rep().extraVariants(), bestItem.rep().variantIds(), batches, eCost, tCost,
                    bestItem.rep().inInventory(), bestItem.rep().ownedCount()));
            applyProduction(bestItem.group().matter(), batches, remaining, surplus);
        }
        return remaining.isEmpty();
    }

    private static Optional<AcquisitionRoute> buildPrimalShortcutRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> needed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded) {
        var chemistry = ctx.chemistry();
        var modRanks = modRankMap(ctx.modPriority());

        try {
            Map<SubstanceKey, Long> remaining = new TreeMap<>(needed);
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
                        || findBestSingleSubstanceItem(ctx, idx, key, needed.keySet(), excluded, modRanks, false) == null;
                if (!worthShortcut) continue;

                long output = Math.max(PrimalPricing.MINIMUM_OUTPUT, ceilMultiple(need, PrimalPricing.MINIMUM_OUTPUT));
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
                if (!fillRemainingWithDecomposer(ctx, idx, remaining, needed.keySet(), excluded, modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
                long decompE = sumFeedEnergyExact(feeds);
                int decompT = sumFeedTicksExact(feeds);
                steps.add(0, new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                        sumFeedBatchesExact(feeds), decompE, decompT, 0, "", ""));
                totalEnergy = Math.addExact(totalEnergy, decompE);
                totalTicks = Math.addExact(totalTicks, decompT);
            }

            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);
            return Optional.of(new AcquisitionRoute(
                    RouteKind.PRIMAL_SHORTCUT,
                    "screen.rematter.route.tag.primal",
                    feeds, steps, surplus,
                    Math.addExact(totalEnergy, synthEnergy), Math.addExact(totalTicks, synthTicks),
                    100, false, false, 0, requiredPressure,
                    "screen.rematter.route.note.primal"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static Optional<AcquisitionRoute> buildChemistryChainRoute(
            Context ctx,
            CachedIndex idx,
            TerminalBatchPlanner.TargetKind targetKind,
            String targetId,
            int qty,
            Map<SubstanceKey, Long> needed,
            long synthEnergy,
            int synthTicks,
            int requiredPressure,
            Set<String> excluded,
            boolean renewableOnly) {
        var modRanks = modRankMap(ctx.modPriority());
        try {
            Map<SubstanceKey, Long> virtualStock = new HashMap<>();
            LinkedHashMap<String, ProcessStep> mergedSteps = new LinkedHashMap<>();
            Map<SubstanceKey, Long> rawFeedNeed = new TreeMap<>();
            int[] maxField = {0};

            // Check for multi-substance synergy process first (e.g. Void Condensate Refining -> Enderion + Silica!)
            for (var entry : needed.entrySet()) {
                if (!resolveSubstanceViaMachine(ctx, idx, entry.getKey(), entry.getValue(), needed.keySet(),
                        new HashSet<>(), virtualStock, mergedSteps, rawFeedNeed, maxField, renewableOnly)) {
                    return Optional.empty();
                }
            }
            if (mergedSteps.isEmpty()) return Optional.empty();

            List<FeedstockUse> feeds = new ArrayList<>();
            Map<SubstanceKey, Long> surplus = new TreeMap<>();
            for (var e : virtualStock.entrySet()) {
                if (e.getValue() > 0L) surplus.put(e.getKey(), e.getValue());
            }
            if (!rawFeedNeed.isEmpty()) {
                if (renewableOnly) return Optional.empty();
                Map<SubstanceKey, Long> rem = new TreeMap<>(rawFeedNeed);
                if (!fillRemainingWithDecomposer(ctx, idx, rem, rawFeedNeed.keySet(), excluded, modRanks, false, feeds, surplus)) {
                    return Optional.empty();
                }
            }

            List<ProcessStep> steps = new ArrayList<>();
            long totalEnergy = 0L;
            int totalTicks = 0;
            if (!feeds.isEmpty()) {
                long decompE = sumFeedEnergyExact(feeds);
                int decompT = sumFeedTicksExact(feeds);
                steps.add(new ProcessStep(MachineKind.DECOMPOSER, "decompose",
                        sumFeedBatchesExact(feeds), decompE, decompT, 0, "", ""));
                totalEnergy = Math.addExact(totalEnergy, decompE);
                totalTicks = Math.addExact(totalTicks, decompT);
            }
            for (ProcessStep s : mergedSteps.values()) {
                steps.add(s);
                totalEnergy = Math.addExact(totalEnergy, s.energy());
                totalTicks = Math.addExact(totalTicks, s.ticks());
            }
            appendFinalSynthesisStep(steps, targetKind, targetId, qty, synthEnergy, synthTicks);

            boolean isRenewable = feeds.stream().allMatch(FeedstockUse::fluid);
            return Optional.of(new AcquisitionRoute(
                    isRenewable ? RouteKind.AUTOMATED : RouteKind.CHEMISTRY_CHAIN,
                    isRenewable ? "screen.rematter.route.tag.automated" : "screen.rematter.route.tag.chemistry",
                    feeds, steps, surplus,
                    Math.addExact(totalEnergy, synthEnergy), Math.addExact(totalTicks, synthTicks),
                    85, false, isRenewable, maxField[0], requiredPressure,
                    isRenewable ? "screen.rematter.route.note.automated" : "screen.rematter.route.note.chemistry"));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    private static boolean resolveSubstanceViaMachine(
            Context ctx,
            CachedIndex idx,
            SubstanceKey key,
            long neededUnits,
            Set<SubstanceKey> overallWanted,
            Set<SubstanceKey> visiting,
            Map<SubstanceKey, Long> virtualStock,
            LinkedHashMap<String, ProcessStep> mergedSteps,
            Map<SubstanceKey, Long> rawFeedNeed,
            int[] maxField,
            boolean renewableOnly) {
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
                long rawBatches = ceilDiv(deficit, y);
                if (rawBatches > 0L && rawBatches <= TerminalBatchPlanner.MAX_STEP_BATCHES) {
                    int batches = (int) rawBatches;
                    if (mergeStepBounded(mergedSteps, new ProcessStep(MachineKind.DECOMPOSER, MachineChoices.fluidChoiceId("minecraft:water"),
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
        List<EnvironmentSource> envSources = idx.envBySubstance.getOrDefault(key, List.of());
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
                long rawBatches = ceilDiv(deficit, yield);
                if (rawBatches <= 0L || rawBatches > TerminalBatchPlanner.MAX_STEP_BATCHES) continue;
                int batches = (int) rawBatches;
                MachineKind machine = env.deepExtraction() ? MachineKind.DEEP_EXTRACTOR : MachineKind.ATMOSPHERIC_COLLECTOR;
                long e = machine == MachineKind.ATMOSPHERIC_COLLECTOR ? Math.max(1L, env.energy() / 2L) : env.energy();
                String dimHint = env.dimensions().stream().sorted().findFirst().orElse("");
                if (!mergeStepBounded(mergedSteps, new ProcessStep(machine, env.id().toString(), batches,
                        Math.multiplyExact(e, (long) batches), Math.multiplyExact(env.ticks(), batches), 0, "", dimHint))) {
                    continue;
                }
                creditOutputs(env.outputs(), batches, key, deficit, virtualStock);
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
        List<ProcessRecipe> candidates = idx.processesBySubstance.getOrDefault(key, List.of()).stream()
                .filter(r -> r.inputs().keySet().stream().noneMatch(visiting::contains))
                .sorted(Comparator
                        .comparingInt((ProcessRecipe r) -> r.type() == ProcessType.TRANSMUTATION ? 1 : 0)
                        .thenComparingInt((ProcessRecipe r) -> -countOverlap(r.outputs().keySet(), overallWanted))
                        .thenComparingInt(ProcessRecipe::minField)
                        .thenComparingLong(ProcessRecipe::energy)
                        .thenComparing(r -> r.id().toString()))
                .toList();

        if (candidates.isEmpty()) {
            if (renewableOnly) return false;
            rawFeedNeed.merge(key, deficit, Math::addExact);
            return true;
        }

        Set<SubstanceKey> nextVisiting = new HashSet<>(visiting);
        nextVisiting.add(key);

        for (ProcessRecipe recipe : candidates) {
            long yield = recipe.outputs().getOrDefault(key, 0L);
            if (yield <= 0L) continue;
            long rawBatches = ceilDiv(deficit, yield);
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
                        branchStock, branchSteps, branchRaw, branchField, renewableOnly)) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;

            MachineKind machine = MachineRouting.primary(recipe);
            if (!mergeStepBounded(branchSteps, new ProcessStep(machine, recipe.id().toString(), batches,
                    Math.multiplyExact(recipe.energy(), (long) batches),
                    Math.multiplyExact(recipe.ticks(), batches), recipe.minField(), recipe.catalyst(), ""))) {
                continue;
            }
            creditOutputs(recipe.outputs(), batches, key, deficit, branchStock);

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

    private static List<SubstanceSourceOption> collectSubstanceSources(
            Context ctx,
            CachedIndex idx,
            SubstanceKey key,
            Set<SubstanceKey> wantedKeys,
            Set<String> excluded,
            int limit) {
        var modRanks = modRankMap(ctx.modPriority());
        List<SubstanceSourceOption> result = new ArrayList<>();

        // Fluid profile(s) (e.g. minecraft:water)
        for (FluidProfile fp : idx.fluidsBySubstance.getOrDefault(key, List.of())) {
            if (!ctx.fluidExists().test(fp.fluidId())) continue;
            long yield = fp.matter().getOrDefault(key, 0L);
            BigInteger total = sumMatterExact(fp.matter());
            int purity = purityPercentExact(BigInteger.valueOf(Math.max(0L, yield)), total, 100);
            result.add(new SubstanceSourceOption(SourceType.DECOMPOSE_FLUID, fp.fluidId(), true, 0,
                    yield, fp.amount(), fp.decompositionEnergy(), fp.ticks(), purity, false, 0, 0, "",
                    extraOutputs(fp.matter(), key)));
        }

        // Top grouped item decomposition sources
        record ScoredItem(ItemGroup group, Rep rep, double score, int purity) {}
        List<ScoredItem> items = new ArrayList<>();
        Predicate<String> allowedFeed = id -> isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), id);
        for (ItemGroup group : idx.groupsBySubstance.getOrDefault(key, List.of())) {
            int purity = group.purityPercent(wantedKeys);
            int unwantedExotic = group.unwantedExoticCount(wantedKeys);
            if (!viableFeedstock(group, purity, unwantedExotic)) continue;
            var rep = pickRepresentative(group, excluded, allowedFeed, ctx.playerInventory(), modRanks);
            if (rep == null) continue;
            long yield = group.matter().getOrDefault(key, 0L);
            double yieldPerItem = yield / (double) group.itemCount();
            double score = (rep.inInventory() ? 140.0 : 0.0)
                    + (group.coveredCount(wantedKeys) > 1 ? 85.0 : 0.0)
                    + purity * 2.2
                    - unwantedExotic * 180.0
                    + Math.min(60.0, Math.log10(Math.max(10.0, yieldPerItem)) * 20.0)
                    - (group.energy() / 6000.0)
                    - (group.itemCount() > 1 ? 18.0 : 0.0)
                    + (isVanilla(rep.id()) ? 16.0 : 0.0);
            items.add(new ScoredItem(group, rep, score, purity));
        }
        items.sort(Comparator.comparingDouble(ScoredItem::score).reversed().thenComparing(s -> s.rep().id()));
        int itemCap = Math.max(3, limit - 2);
        for (int i = 0; i < Math.min(itemCap, items.size()); i++) {
            var s = items.get(i);
            long yield = s.group().matter().getOrDefault(key, 0L);
            result.add(new SubstanceSourceOption(SourceType.DECOMPOSE_ITEM, s.rep().id(), false, s.rep().extraVariants(),
                    s.rep().variantIds(), yield, s.group().itemCount(), s.group().energy(), s.group().ticks(), s.purity(),
                    s.rep().inInventory(), s.rep().ownedCount(), 0, "", extraOutputs(s.group().matter(), key)));
        }

        // Renewable environment sources
        for (EnvironmentSource env : idx.envBySubstance.getOrDefault(key, List.of())) {
            long yield = env.outputs().getOrDefault(key, 0L);
            String dim = env.dimensions().stream().sorted().findFirst().orElse("");
            result.add(new SubstanceSourceOption(SourceType.ENVIRONMENT, env.id().toString(), false, 0,
                    yield, 1, env.energy(), env.ticks(), 100, false, 0, 0, dim, extraOutputs(env.outputs(), key)));
        }

        // Chemical processes (top 2)
        idx.processesBySubstance.getOrDefault(key, List.of()).stream()
                .sorted(Comparator.comparingInt((ProcessRecipe r) -> r.type() == ProcessType.TRANSMUTATION ? 1 : 0)
                        .thenComparingInt(ProcessRecipe::minField)
                        .thenComparingLong(ProcessRecipe::energy))
                .limit(2)
                .forEach(r -> result.add(new SubstanceSourceOption(SourceType.PROCESS, r.id().toString(), false, 0,
                        r.outputs().getOrDefault(key, 0L), 1, r.energy(), r.ticks(), 100, false, 0,
                        r.minField(), "", extraOutputs(r.outputs(), key))));

        // Primal Converter option
        var grade = PrimalPricing.grade(key.id());
        if (grade.isPresent() && key.phase() == Phase.SOLID) {
            result.add(new SubstanceSourceOption(SourceType.PRIMAL, key.id().toString(), false, 0,
                    PrimalPricing.REFERENCE_OUTPUT, (int) (grade.get().primalPerUnit * PrimalPricing.REFERENCE_OUTPUT),
                    grade.get().energy, grade.get().ticks, 100, false, 0, 0, "", Map.of()));
        }

        return result.size() <= limit ? List.copyOf(result) : List.copyOf(result.subList(0, limit));
    }

    private record Rep(String id, int extraVariants, List<String> variantIds, boolean inInventory, int ownedCount) {}
    private record PickedItem(ItemGroup group, Rep rep) {}

    private static FluidProfile findBestFluidProfile(Context ctx, CachedIndex idx, SubstanceKey key, Set<SubstanceKey> wantedKeys) {
        return idx.fluidsBySubstance.getOrDefault(key, List.of()).stream()
                .filter(fp -> ctx.fluidExists().test(fp.fluidId()))
                .min(Comparator.comparingInt((FluidProfile fp) -> wantedKeys.containsAll(fp.matter().keySet()) ? 0 : 1)
                        .thenComparingLong(FluidProfile::decompositionEnergy)
                        .thenComparing(FluidProfile::fluidId))
                .orElse(null);
    }

    /** Only allowlisted raw/natural materials serve as recommended/auto-fed Decomposer feedstocks — never manufactured tools, crystals, or machines. */
    public static boolean isFeedstockCandidate(SynthesisPolicy policy, Predicate<String> itemExists, String itemId) {
        return itemExists.test(itemId) && policy.allowsItem(itemId);
    }

    private static boolean viableFeedstock(ItemGroup group, int purity, int unwantedExotic) {
        // Reject complex salvage-only machines/gadgets (e.g. 6-part reactors/tools) and items that waste
        // precious/exotic elements as unwanted byproducts.
        if (group.matter().size() > 4) return false;
        if (purity < 25) return false;
        if (unwantedExotic > 0) return false;
        return true;
    }

    private static PickedItem findBestSingleSubstanceItem(
            Context ctx,
            CachedIndex idx,
            SubstanceKey key,
            Set<SubstanceKey> wantedKeys,
            Set<String> excluded,
            Map<String, Integer> modRanks,
            boolean preferLowCost) {
        PickedItem best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        Predicate<String> allowedFeed = id -> isFeedstockCandidate(ctx.chemistry().synthesisPolicy(), ctx.itemExists(), id);
        for (ItemGroup group : idx.groupsBySubstance.getOrDefault(key, List.of())) {
            int purity = group.purityPercent(wantedKeys);
            int unwantedExotic = group.unwantedExoticCount(wantedKeys);
            if (!viableFeedstock(group, purity, unwantedExotic)) continue;
            var rep = pickRepresentative(group, excluded, allowedFeed, ctx.playerInventory(), modRanks);
            if (rep == null) continue;
            long yield = group.matter().getOrDefault(key, 0L);
            double yieldPerItem = yield / (double) group.itemCount();
            double score;
            if (preferLowCost) {
                // Early-game / cheap trash preference (e.g. Rotten Flesh 250 / 2k FE vs Wool 1000 / 8k FE)
                score = purity * 2.5
                        - unwantedExotic * 220.0
                        - (group.energy() / 500.0)
                        - (group.ticks() / 20.0)
                        - (group.itemCount() > 1 ? 25.0 : 0.0)
                        + (isVanilla(rep.id()) ? 20.0 : 0.0)
                        + Math.min(20.0, yieldPerItem / 25.0);
            } else {
                // Cleanest bulk preference (e.g. White Wool 1000 / 8k FE, Sandstone 4000 / 32k FE, Glowstone Dust 1000 / 8k FE)
                score = purity * 2.5
                        - unwantedExotic * 220.0
                        + Math.min(85.0, Math.log10(Math.max(10.0, yieldPerItem)) * 28.0)
                        - (group.energy() / 8000.0)
                        - (group.itemCount() > 1 ? 25.0 : 0.0)
                        + (isVanilla(rep.id()) ? 18.0 : 0.0);
            }
            if (score > bestScore || (score == bestScore && best != null && rep.id().compareTo(best.rep().id()) < 0)) {
                bestScore = score;
                best = new PickedItem(group, rep);
            }
        }
        return best;
    }

    private static Rep pickRepresentative(
            ItemGroup group,
            Set<String> excluded,
            Predicate<String> itemExists,
            Map<String, Integer> playerInventory,
            Map<String, Integer> modRanks) {
        List<String> valid = new ArrayList<>();
        for (String id : group.memberIds()) {
            if (!excluded.contains(id) && itemExists.test(id)) valid.add(id);
        }
        if (valid.isEmpty()) return null;
        int fallback = modRanks.size();
        int minBatch = Math.max(1, group.itemCount());
        valid.sort(Comparator
                .comparingInt((String id) -> playerInventory.getOrDefault(id, 0) >= minBatch ? 0 : 1)
                .thenComparingInt((String id) -> isVanilla(id) ? 0 : 1)
                .thenComparingInt((String id) -> modRanks.getOrDefault(namespace(id), fallback))
                .thenComparing(Comparator.naturalOrder()));
        String primary = valid.getFirst();
        int owned = playerInventory.getOrDefault(primary, 0);
        return new Rep(primary, valid.size() - 1, valid, owned >= minBatch, owned);
    }

    private static List<String> selectExcludedSamples(String targetId, Set<String> excluded, Predicate<String> itemExists) {
        List<String> list = new ArrayList<>();
        if (!targetId.isEmpty() && excluded.contains(targetId)) list.add(targetId);
        excluded.stream()
                .filter(id -> !id.equals(targetId) && itemExists.test(id))
                .sorted(Comparator.comparingInt((String id) -> isVanilla(id) ? 0 : 1).thenComparing(Comparator.naturalOrder()))
                .limit(3)
                .forEach(list::add);
        return List.copyOf(list);
    }

    private static void appendFinalSynthesisStep(
            List<ProcessStep> steps, TerminalBatchPlanner.TargetKind kind, String targetId, int qty, long energy, int ticks) {
        if (kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM) {
            steps.add(new ProcessStep(MachineKind.SYNTHESIZER, targetId, qty, energy, ticks, 0, "", ""));
        } else if (kind == TerminalBatchPlanner.TargetKind.SYNTHESIS_FLUID) {
            steps.add(new ProcessStep(MachineKind.SYNTHESIZER, MachineChoices.fluidChoiceId(targetId), qty, energy, ticks, 0, "", ""));
        }
    }

    private static void applyProduction(
            Map<SubstanceKey, Long> matter, int batches, Map<SubstanceKey, Long> remaining, Map<SubstanceKey, Long> surplus) {
        for (var m : matter.entrySet()) {
            long produced = Math.multiplyExact(m.getValue(), (long) batches);
            long req = remaining.getOrDefault(m.getKey(), 0L);
            long used = Math.min(req, produced);
            if (req > used) remaining.put(m.getKey(), req - used);
            else remaining.remove(m.getKey());
            long extra = produced - used;
            if (extra > 0L) surplus.merge(m.getKey(), extra, Math::addExact);
        }
    }

    private static void creditOutputs(
            Map<SubstanceKey, Long> outputs, int batches, SubstanceKey target, long consumed, Map<SubstanceKey, Long> stock) {
        for (var out : outputs.entrySet()) {
            long produced = Math.multiplyExact(out.getValue(), (long) batches);
            long leftover = out.getKey().equals(target) ? Math.max(0L, produced - consumed) : produced;
            if (leftover > 0L) stock.merge(out.getKey(), leftover, Math::addExact);
        }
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

    private static Map<SubstanceKey, Long> extraOutputs(Map<SubstanceKey, Long> all, SubstanceKey primary) {
        Map<SubstanceKey, Long> extra = new TreeMap<>();
        for (var e : all.entrySet()) {
            if (!e.getKey().equals(primary)) extra.put(e.getKey(), e.getValue());
        }
        return extra;
    }

    private static Map<SubstanceKey, Long> scale(Map<SubstanceKey, Long> base, int qty) {
        Map<SubstanceKey, Long> out = new TreeMap<>();
        for (var e : base.entrySet()) {
            out.put(e.getKey(), Math.multiplyExact(e.getValue(), (long) qty));
        }
        return out;
    }

    private static boolean isExoticSubstance(SubstanceKey key) {
        if (PRECIOUS_BYPRODUCTS.contains(key.id().toString())) return true;
        return PrimalPricing.grade(key.id()).map(g -> g == PrimalPricing.Grade.INVENTED).orElse(false);
    }

    private static int countOverlap(Set<SubstanceKey> a, Set<SubstanceKey> b) {
        int c = 0;
        for (var k : a) if (b.contains(k)) c++;
        return c;
    }

    private static boolean isVanilla(String id) {
        return id != null && id.startsWith("minecraft:");
    }

    private static String namespace(String id) {
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon) : "minecraft";
    }

    private static Map<String, Integer> modRankMap(List<String> priority) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < priority.size(); i++) map.putIfAbsent(priority.get(i), i);
        return map;
    }

    private static BigInteger sumMatterExact(Map<SubstanceKey, Long> matter) {
        BigInteger sum = BigInteger.ZERO;
        for (long v : matter.values()) {
            if (v > 0L) sum = sum.add(BigInteger.valueOf(v));
        }
        return sum;
    }

    private static int purityPercentExact(BigInteger useful, BigInteger totalRaw, int emptyDefault) {
        if (totalRaw.signum() <= 0) return emptyDefault;
        if (useful.signum() <= 0) return 0;
        BigInteger num = useful.multiply(BigInteger.valueOf(200L)).add(totalRaw);
        BigInteger den = totalRaw.shiftLeft(1);
        BigInteger pct = num.divide(den);
        if (pct.compareTo(BigInteger.valueOf(100L)) >= 0) return 100;
        return Math.max(0, pct.intValue());
    }

    private static double purityDoubleExact(BigInteger useful, BigInteger totalMatter) {
        if (totalMatter.signum() <= 0 || useful.signum() <= 0) return 0.0;
        return Math.clamp(useful.doubleValue() * 100.0 / totalMatter.doubleValue(), 0.0, 100.0);
    }

    private static long sumFeedEnergyExact(List<FeedstockUse> feeds) {
        long sum = 0L;
        for (var f : feeds) sum = Math.addExact(sum, f.energy());
        return sum;
    }

    private static int sumFeedTicksExact(List<FeedstockUse> feeds) {
        int sum = 0;
        for (var f : feeds) sum = Math.addExact(sum, f.ticks());
        return sum;
    }

    private static int sumFeedBatchesExact(List<FeedstockUse> feeds) {
        int sum = 0;
        for (var f : feeds) sum = Math.addExact(sum, f.batches());
        return sum;
    }

    private static long ceilDiv(long a, long b) {
        return a <= 0L ? 0L : (a - 1L) / b + 1L;
    }

    private static long ceilMultiple(long value, long unit) {
        return Math.multiplyExact(ceilDiv(value, unit), unit);
    }

    private static RoutePlan empty(
            Status status, TerminalBatchPlanner.TargetKind kind, String id, String phase, int qty) {
        return new RoutePlan(status, kind, id, phase, qty, 1, Map.of(), Map.of(), 0L, 0, 1, "",
                List.of(), 0, UnlockGuide.UNLOCKED, List.of(), List.of(), Map.of());
    }
}
