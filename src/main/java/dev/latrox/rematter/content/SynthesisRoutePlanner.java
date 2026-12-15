package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisConfig;
import dev.latrox.rematter.chemistry.SynthesisPolicy;
import dev.latrox.rematter.content.planning.AcquisitionPlanner;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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

    private SynthesisRoutePlanner() {}

    /** Plans acquisition routes for an item, fluid, or substance target. */
    public static RoutePlan plan(
            Context ctx,
            TerminalBatchPlanner.TargetKind kind,
            String targetId,
            String phaseName,
            int requestedQuantity) {
        return AcquisitionPlanner.plan(ctx, kind, targetId, phaseName, requestedQuantity);
    }

    /** Top grouped sources for a single substance — used both in Route Finder and SubstanceDetailsScreen. */
    public static List<SubstanceSourceOption> topSourcesForSubstance(
            Context ctx,
            SubstanceKey key,
            Set<String> excludedItems,
            int limit) {
        return AcquisitionPlanner.topSourcesForSubstance(ctx, key, excludedItems, limit);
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
        return AcquisitionPlanner.bestUnlockSampleOutsideFamily(chemistry, catalogue, family, knownSubstance, itemExists);
    }

    /** Only allowlisted raw/natural materials serve as recommended/auto-fed Decomposer feedstocks — never manufactured tools, crystals, or machines. */
    public static boolean isFeedstockCandidate(SynthesisPolicy policy, Predicate<String> itemExists, String itemId) {
        return itemExists.test(itemId) && policy.allowsItem(itemId);
    }
}
