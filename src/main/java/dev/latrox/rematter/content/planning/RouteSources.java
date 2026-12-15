package dev.latrox.rematter.content.planning;

import static dev.latrox.rematter.content.SynthesisRoutePlanner.isFeedstockCandidate;

import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Context;
import dev.latrox.rematter.content.SynthesisRoutePlanner.SourceType;
import dev.latrox.rematter.content.SynthesisRoutePlanner.SubstanceSourceOption;
import dev.latrox.rematter.content.planning.FeedstockIndex.ItemGroup;
import dev.latrox.rematter.primal.PrimalPricing;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** Ranks compatible feedstocks and resolves the best available member of each interchangeable group. */
final class RouteSources {
    private RouteSources() {}

    record Rep(String id, int extraVariants, List<String> variantIds, boolean inInventory, int ownedCount) {}
    record PickedItem(ItemGroup group, Rep rep) {}

    static List<SubstanceSourceOption> collectSubstanceSources(
            Context ctx,
            FeedstockIndex idx,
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
            BigInteger total = RouteAccounting.sumMatterExact(fp.matter());
            int purity = RouteAccounting.purityPercentExact(BigInteger.valueOf(Math.max(0L, yield)), total, 100);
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
        for (EnvironmentSource env : idx.production.sources(key)) {
            long yield = env.outputs().getOrDefault(key, 0L);
            String dim = env.dimensions().stream().sorted().findFirst().orElse("");
            result.add(new SubstanceSourceOption(SourceType.ENVIRONMENT, env.id().toString(), false, 0,
                    yield, 1, env.energy(), env.ticks(), 100, false, 0, 0, dim, extraOutputs(env.outputs(), key)));
        }

        // Chemical processes (top 2)
        idx.production.recipes(key).stream()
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

    static FluidProfile findBestFluidProfile(Context ctx, FeedstockIndex idx, SubstanceKey key, Set<SubstanceKey> wantedKeys) {
        return idx.fluidsBySubstance.getOrDefault(key, List.of()).stream()
                .filter(fp -> ctx.fluidExists().test(fp.fluidId()))
                .min(Comparator.comparingInt((FluidProfile fp) -> wantedKeys.containsAll(fp.matter().keySet()) ? 0 : 1)
                        .thenComparingLong(FluidProfile::decompositionEnergy)
                        .thenComparing(FluidProfile::fluidId))
                .orElse(null);
    }

    private static boolean viableFeedstock(ItemGroup group, int purity, int unwantedExotic) {
        // Reject complex salvage-only machines/gadgets (e.g. 6-part reactors/tools) and items that waste
        // precious/exotic elements as unwanted byproducts.
        if (group.matter().size() > 4) return false;
        if (purity < 25) return false;
        if (unwantedExotic > 0) return false;
        return true;
    }

    static PickedItem findBestSingleSubstanceItem(
            Context ctx,
            FeedstockIndex idx,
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

    static Rep pickRepresentative(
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

    private static Map<SubstanceKey, Long> extraOutputs(Map<SubstanceKey, Long> all, SubstanceKey primary) {
        Map<SubstanceKey, Long> extra = new TreeMap<>();
        for (var e : all.entrySet()) {
            if (!e.getKey().equals(primary)) extra.put(e.getKey(), e.getValue());
        }
        return extra;
    }

    static boolean isVanilla(String id) {
        return id != null && id.startsWith("minecraft:");
    }

    private static String namespace(String id) {
        int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon) : "minecraft";
    }

    static Map<String, Integer> modRankMap(List<String> priority) {
        Map<String, Integer> map = new HashMap<>();
        for (int i = 0; i < priority.size(); i++) map.putIfAbsent(priority.get(i), i);
        return map;
    }
}
