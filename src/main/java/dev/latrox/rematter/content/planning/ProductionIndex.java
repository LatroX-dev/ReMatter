package dev.latrox.rematter.content.planning;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.ProcessRecipe;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

/**
 * Reverse lookups shared by both planners. Values preserve registry order for deterministic tie breaks.
 * A reload gets a fresh index. No registry, player, live inventory or unlock state is retained by its value.
 */
public final class ProductionIndex {
    private static final Map<ChemistryRegistry, ProductionIndex> CACHE = new WeakHashMap<>();

    public static synchronized ProductionIndex of(ChemistryRegistry registry) {
        return CACHE.computeIfAbsent(registry, ProductionIndex::new);
    }

    private final Map<SubstanceKey, List<EnvironmentSource>> sources = new HashMap<>();
    private final Map<SubstanceKey, List<ProcessRecipe>> recipes = new HashMap<>();
    private final Map<String, List<String>> equivalents = new HashMap<>();
    private final Map<Map<SubstanceKey, Long>, List<String>> compositions = new HashMap<>();

    private ProductionIndex(ChemistryRegistry registry) {
        for (var source : registry.environmentSources()) {
            for (var key : source.outputs().keySet()) add(sources, key, source);
        }
        for (var recipe : registry.processes()) {
            for (var key : recipe.outputs().keySet()) add(recipes, key, recipe);
        }
        for (var profile : registry.profiles()) {
            String id = profile.itemId();
            add(equivalents, registry.synthesisPolicy().canonicalTarget(id), id);
            add(compositions, ratio(profile.matter()), id);
        }
        sources.replaceAll((key, list) -> List.copyOf(list));
        recipes.replaceAll((key, list) -> List.copyOf(list));
        equivalents.replaceAll((key, list) -> List.copyOf(list));
        compositions.replaceAll((key, list) -> List.copyOf(list));
    }

    private static <K, V> void add(Map<K, List<V>> map, K key, V value) {
        map.computeIfAbsent(key, unused -> new ArrayList<>()).add(value);
    }

    public List<EnvironmentSource> sources(SubstanceKey key) {
        return sources.getOrDefault(key, List.of());
    }

    public List<ProcessRecipe> recipes(SubstanceKey key) {
        return recipes.getOrDefault(key, List.of());
    }

    public List<String> equivalents(String canonical) {
        return equivalents.getOrDefault(canonical, List.of());
    }

    public List<String> sameComposition(Map<SubstanceKey, Long> matter) {
        return compositions.getOrDefault(ratio(matter), List.of());
    }

    // Quantities in a validated profile are positive. Reducing the complete vector by its GCD
    // compares arbitrary rational multiples exactly, without cross-products or floating point.
    private static Map<SubstanceKey, Long> ratio(Map<SubstanceKey, Long> matter) {
        long divisor = 0;
        for (long amount : matter.values()) {
            if (amount <= 0) return Map.of();
            while (amount != 0) {
                long remainder = divisor % amount;
                divisor = amount;
                amount = remainder;
            }
        }
        if (divisor <= 1) return matter;
        var reduced = new TreeMap<SubstanceKey, Long>();
        for (var entry : matter.entrySet()) reduced.put(entry.getKey(), entry.getValue() / divisor);
        return reduced;
    }
}
