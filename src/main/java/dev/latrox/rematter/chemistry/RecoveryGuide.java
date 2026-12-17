package dev.latrox.rematter.chemistry;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Display-only examples of what the matter in a standard batch can buy. No recipes or permissions
 * are created here. Both sides use the effective profiles from the same immutable catalogue.
 */
public final class RecoveryGuide {
    public record Example(String targetId, long inputs, long outputs, String processId, long cycles) {
        public Example(String targetId, long inputs, long outputs) {
            this(targetId, inputs, outputs, "", 0);
        }

        public Optional<ProcessRecipe> process(ChemistryRegistry registry) {
            return processId.isEmpty() ? Optional.empty() : registry.recipe(SubstanceId.parse(processId));
        }

        public Example repeat(int quantity) {
            if (quantity < 1) throw new IllegalArgumentException("Expected a positive batch count");
            return new Example(targetId, Math.multiplyExact(inputs, quantity), Math.multiplyExact(outputs, quantity),
                    processId, Math.multiplyExact(cycles, quantity));
        }
    }

    private static final Map<ChemistryRegistry, RecoveryGuide> INDEXES = new WeakHashMap<>();
    private final Map<String, MaterialProfile> byId = new HashMap<>();
    private final Map<SubstanceKey, List<MaterialProfile>> byIngredient = new HashMap<>();
    private final Map<String, Optional<Example>> examples = new HashMap<>();

    private final List<ProcessRecipe> conversions;

    private RecoveryGuide(ChemistryRegistry registry) {
        conversions = registry.processes().stream().filter(recipe ->
                recipe.id().toString().startsWith("rematter:recover_")
                || recipe.id().toString().equals("rematter:graphite_synthesis")).toList();
        for (String id : registry.synthesisPolicy().entries().keySet()) {
            if (!registry.synthesisPolicy().allowsItem(id)) continue;
            MaterialProfile target = registry.profile(id).orElseThrow();
            byId.put(id, target);
            // Any complete match must contain this first key. Index a target only once.
            SubstanceKey first = target.synthesisMatter().keySet().iterator().next();
            byIngredient.computeIfAbsent(first, ignored -> new ArrayList<>()).add(target);
        }
    }

    /** Only known profiles are cached. A reload drops the index with its registry. */
    public static synchronized Optional<Example> forItem(ChemistryRegistry registry, String id) {
        MaterialProfile source = registry.profile(id).orElse(null);
        if (source == null || registry.synthesisPolicy().allowsItem(id)) return Optional.empty();
        RecoveryGuide guide = INDEXES.computeIfAbsent(registry, RecoveryGuide::new);
        return guide.examples.computeIfAbsent(id, ignored -> guide.find(source));
    }

    private Optional<Example> find(MaterialProfile source) {
        Optional<Example> direct = findDirect(source.itemId(), source.itemCount(), source.matter());
        if (direct.isPresent()) return direct;
        // Only designated recovery steps, with all ingredients paid from the source alone.
        for (ProcessRecipe recipe : conversions) {
            if (!source.matter().keySet().containsAll(recipe.inputs().keySet())) continue;
            var target = findDirect(source.itemId(), 1, recipe.outputs());
            if (target.isEmpty()) continue;
            Example output = target.get();
            try {
                long batches = 1;
                for (var cost : recipe.inputs().entrySet()) {
                    long needed = Math.multiplyExact(cost.getValue(), output.inputs());
                    batches = Math.max(batches, Math.ceilDiv(needed, source.matter().get(cost.getKey())));
                }
                Math.multiplyExact(MatterAmounts.total(source.matter()), batches);
                long cycles = Long.MAX_VALUE;
                for (var cost : recipe.inputs().entrySet()) {
                    long stock = Math.multiplyExact(source.matter().get(cost.getKey()), batches);
                    cycles = Math.min(cycles, stock / cost.getValue());
                }
                Example result = yieldFor(1, recipe.outputs(), cycles,
                        byId.get(output.targetId()));
                return Optional.of(new Example(output.targetId(), Math.multiplyExact(batches, source.itemCount()),
                        result.outputs(), recipe.id().toString(), cycles));
            } catch (ArithmeticException tooLarge) {
                // Ignore unusable custom data and try another conversion.
            }
        }
        return Optional.empty();
    }

    private Optional<Example> findDirect(String sourceId, int count, Map<SubstanceKey, Long> matter) {
        String path = path(sourceId);
        if (sourceId.startsWith("supplementaries:") && matter.size() == 1) {
            MaterialProfile timber = waySignTimber(path);
            if (timber != null && matter.keySet().containsAll(timber.synthesisMatter().keySet())) {
                Example result = batch(count, matter, timber);
                if (result != null) return Optional.of(result);
            }
        }
        Example best = null;
        int bestKeys = 0;
        int bestRank = -1;
        for (SubstanceKey key : matter.keySet()) {
            for (MaterialProfile target : byIngredient.getOrDefault(key, List.of())) {
                int keys = target.synthesisMatter().size();
                // A smithing upgrade still contains the diamond core. The full alloy cost
                // would otherwise suggest consuming eight tools for a single ingot.
                if (path.contains("netherite") && target.itemId().equals("minecraft:diamond")) keys += 2;
                if (keys < bestKeys || !matter.keySet().containsAll(target.synthesisMatter().keySet())) continue;
                int rank = preference(sourceId, path, target.itemId());
                if (keys == bestKeys && (rank < bestRank || rank == bestRank && best != null
                        && target.itemId().compareTo(best.targetId()) >= 0)) continue;
                Example result = batch(count, matter, target);
                if (result != null) {
                    best = result;
                    bestKeys = keys;
                    bestRank = rank;
                }
            }
        }
        return Optional.ofNullable(best);
    }

    // Supplementaries names modded signs <wood namespace>/way_sign_<species>.
    // Only search the existing synthesis allowlist. Unavailable species use the normal fallback.
    private MaterialProfile waySignTimber(String path) {
        int slash = path.indexOf('/');
        String marker = "way_sign_";
        if (!path.startsWith(marker, slash + 1)) return null;
        String namespace = slash < 0 ? "minecraft" : path.substring(0, slash);
        String wood = namespace + ":" + path.substring(slash + 1 + marker.length());
        if (wood.equals("minecraft:bamboo")) return byId.get("minecraft:bamboo_block");
        MaterialProfile log = byId.get(wood + "_log");
        return log != null ? log : byId.get(wood + "_stem");
    }

    /** First whole input batch count that pays for at least one output batch, including any surcharges. */
    private static Example batch(int count, Map<SubstanceKey, Long> matter, MaterialProfile target) {
        long batches = 1;
        for (var cost : target.synthesisMatter().entrySet()) {
            batches = Math.max(batches, Math.ceilDiv(cost.getValue(), matter.get(cost.getKey())));
        }
        try {
            return yieldFor(count, matter, batches, target);
        } catch (ArithmeticException tooLarge) {
            return null;
        }
    }

    private static Example yieldFor(int count, Map<SubstanceKey, Long> matter, long batches,
                                    MaterialProfile target) {
        Math.multiplyExact(MatterAmounts.total(matter), batches);
        long yields = Long.MAX_VALUE;
        for (var cost : target.synthesisMatter().entrySet()) {
            long available = Math.multiplyExact(matter.get(cost.getKey()), batches);
            yields = Math.min(yields, available / cost.getValue());
        }
        return new Example(target.itemId(), Math.multiplyExact(batches, count),
                Math.multiplyExact(yields, target.itemCount()));
    }

    // Names break ties between already permitted, affordable targets. Prefer the original wood
    // species, the named stone and basic ingots over unrelated plants, ores or storage blocks.
    private static int preference(String source, String path, String id) {
        String name = path(id);
        if (name.endsWith("_log") || name.endsWith("_stem") || id.equals("minecraft:bamboo_block")) {
            String wood = name.substring(0, name.lastIndexOf('_'));
            String prefix = id.substring(0, id.indexOf(':') + 1);
            if ((source.startsWith(prefix) || source.startsWith("rechiseled:") && prefix.equals("minecraft:"))
                    && (path.startsWith(wood + "_") || path.startsWith("stripped_" + wood + "_"))) {
                return 1000 + wood.length();
            }
            return id.equals("minecraft:oak_log") ? 500 : 100;
        }
        if (id.equals("minecraft:quartz") && path.contains("quartz_")
                || id.equals("minecraft:lapis_lazuli") && path.contains("lapis_")
                || id.equals("minecraft:flint") && path.contains("flint_")) return 900;
        if (name.endsWith("_ingot")) return id.startsWith("minecraft:") ? 800 : 790;
        if (path.startsWith(name + "_") || path.endsWith("_" + name)) return 600 + name.length();
        return switch (id) {
            case "ae2:certus_quartz_crystal", "mysticalagriculture:imperium_essence",
                 "forbidden_arcanus:arcane_crystal", "minecraft:stone", "minecraft:glass", "minecraft:quartz", "minecraft:bone",
                 "minecraft:diamond", "minecraft:emerald", "minecraft:lapis_lazuli", "minecraft:amethyst_shard",
                 "minecraft:redstone", "minecraft:prismarine_shard", "minecraft:coal", "minecraft:dirt",
                 "minecraft:end_stone", "minecraft:netherrack", "minecraft:wheat", "minecraft:apple" -> 450;
            default -> name.endsWith("_dust") ? 300 : id.startsWith("minecraft:") ? 200 : 0;
        };
    }

    private static String path(String id) { return id.substring(id.indexOf(':') + 1); }
}
