package dev.latrox.rematter.content.planning;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.primal.PrimalPricing;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Grouped, immutable decomposition profiles for one chemistry registry. The cache keeps no player state. */
final class FeedstockIndex {
    private static final Set<String> PRECIOUS_BYPRODUCTS = Set.of(
            "rematter:diamond", "rematter:emerald", "rematter:netherite", "rematter:echo",
            "rematter:primal_matter", "rematter:amethyst", "rematter:sculk");

    private static final Map<ChemistryRegistry, FeedstockIndex> INDEX_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record GroupKey(int itemCount, Map<SubstanceKey, Long> matter, long energy, int ticks) {}

    record ItemGroup(
            int itemCount,
            Map<SubstanceKey, Long> matter,
            BigInteger totalMatter,
            long energy,
            int ticks,
            List<String> memberIds) {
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
            return RouteAccounting.purityPercentExact(usefulAmount(wanted), totalMatter, 0);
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

    final List<ItemGroup> groups;
    final Map<SubstanceKey, List<ItemGroup>> groupsBySubstance;
    final Map<SubstanceKey, List<FluidProfile>> fluidsBySubstance;
    final ProductionIndex production;

    private FeedstockIndex(ChemistryRegistry chemistry) {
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
            BigInteger total = RouteAccounting.sumMatterExact(key.matter());
            var ids = List.copyOf(entry.getValue());
            var group = new ItemGroup(key.itemCount(), key.matter(), total, key.energy(), key.ticks(), ids);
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
        this.production = ProductionIndex.of(chemistry);
        this.groups = List.copyOf(groupList);
        this.groupsBySubstance = freeze(bySub);
        this.fluidsBySubstance = freeze(fluidMap);
    }

    static FeedstockIndex of(ChemistryRegistry chemistry) {
        return INDEX_CACHE.computeIfAbsent(chemistry, FeedstockIndex::new);
    }

    static boolean isExoticSubstance(SubstanceKey key) {
        if (PRECIOUS_BYPRODUCTS.contains(key.id().toString())) return true;
        return PrimalPricing.grade(key.id()).map(g -> g == PrimalPricing.Grade.INVENTED).orElse(false);
    }

    private static <T> Map<SubstanceKey, List<T>> freeze(Map<SubstanceKey, List<T>> index) {
        index.replaceAll((key, entries) -> List.copyOf(entries));
        return Map.copyOf(index);
    }

    List<ProcessRecipe> candidates(
            SubstanceKey key, Set<SubstanceKey> visiting, Set<SubstanceKey> overallWanted) {
        return production.recipes(key).stream()
                .filter(r -> r.inputs().keySet().stream().noneMatch(visiting::contains))
                .sorted(Comparator
                        .comparingInt((ProcessRecipe r) -> r.type() == ProcessType.TRANSMUTATION ? 1 : 0)
                        .thenComparingInt((ProcessRecipe r) -> -countOverlap(r.outputs().keySet(), overallWanted))
                        .thenComparingInt(ProcessRecipe::minField)
                        .thenComparingLong(ProcessRecipe::energy)
                        .thenComparing(r -> r.id().toString()))
                .toList();
    }

    private static int countOverlap(Set<SubstanceKey> a, Set<SubstanceKey> b) {
        int c = 0;
        for (var k : a) if (b.contains(k)) c++;
        return c;
    }
}
