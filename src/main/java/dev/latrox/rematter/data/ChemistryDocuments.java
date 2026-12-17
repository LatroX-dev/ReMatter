package dev.latrox.rematter.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.*;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Reads single chemistry documents into definitions. The reload listener adds the resource stack, dependency guards
 * and registry checks; every reader of shipped or pack data uses these same rules.
 */
public final class ChemistryDocuments {
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_PROFILE_TICKS = Integer.MAX_VALUE / 4;
    public static final long MAX_PROFILE_ENERGY = Long.MAX_VALUE / 16L;
    public static final long MAX_MATTER_TOTAL = Long.MAX_VALUE / 16L;

    private ChemistryDocuments() {}

    public static void requireSchema(JsonObject json) {
        if (positiveLong(json, "schema_version") != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported chemistry schema version");
        }
    }

    /** An override that removes the definition at its path; the field must be a JSON boolean. */
    public static boolean disabled(JsonObject json) {
        if (!json.has("disabled")) {
            return false;
        }
        JsonElement value = json.get("disabled");
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected boolean: disabled");
        }
        return value.getAsBoolean();
    }

    public static SubstanceDefinition substance(SubstanceId id, JsonObject json) {
        Map<SubstanceId, Long> composition = new TreeMap<>();
        object(json, "composition").entrySet().forEach(e ->
                composition.put(SubstanceId.parse(e.getKey()), positiveLong(e.getValue(), "composition")));
        EnumSet<Phase> phases = EnumSet.noneOf(Phase.class);
        for (JsonElement phase : array(json, "phases")) {
            phases.add(enumValue(Phase.class, phase.getAsString()));
        }
        return new SubstanceDefinition(id, string(json, "translation_key"),
                json.has("symbol") ? string(json, "symbol") : "", enumValue(SubstanceKind.class, string(json, "kind")),
                new Composition(composition), phases);
    }

    private static boolean reductionActive(JsonObject rule, Predicate<String> loaded) {
        String mod = string(rule, "mod");
        if (!mod.matches("[a-z][a-z0-9_]{1,63}")) throw new IllegalArgumentException("Invalid recovery mod " + mod);
        return loaded.test(mod);
    }

    public static MaterialProfile materialProfile(JsonObject json) {
        return materialProfile(json, mod -> false);
    }

    private static Map<SubstanceKey, Long> synthesisCost(JsonObject json, Predicate<String> loaded,
                                                         Map<SubstanceKey, Long> base) {
        String field = "synthesis_matter_requires_mods";
        if (!json.has(field)) return json.has("synthesis_matter") ? boundedAmounts(json, "synthesis_matter") : base;
        // Validate the alternative even on a server that currently lacks the other machines.
        var cost = boundedAmounts(json, "synthesis_matter");
        for (var entry : base.entrySet()) {
            if (cost.getOrDefault(entry.getKey(), 0L) < entry.getValue()) {
                throw new IllegalArgumentException("Conditional synthesis cost below base amount for " + string(json, "item"));
            }
        }
        var ids = array(json, field);
        if (ids.isEmpty() || ids.size() > 32) throw new IllegalArgumentException("Expected 1 to 32 synthesis mod IDs");
        var seen = new java.util.HashSet<String>();
        boolean active = true;
        for (var id : ids) {
            if (!id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()
                    || !id.getAsString().matches("[a-z][a-z0-9_]{1,63}") || !seen.add(id.getAsString())) {
                throw new IllegalArgumentException("Invalid or repeated synthesis mod ID");
            }
            active &= loaded.test(id.getAsString());
        }
        return active ? cost : base;
    }

    /** Apply exact whole-batch reductions before synchronization. They cannot lower the synthesis cost. */
    public static MaterialProfile materialProfile(JsonObject json, Predicate<String> loaded) {
        Map<SubstanceKey, Long> matter = boundedAmounts(json, "matter");
        Map<SubstanceKey, Long> synthesisMatter = synthesisCost(json, loaded, matter);
        if (json.has("recovery_divisor_with_mod")) {
            JsonObject rule = object(json, "recovery_divisor_with_mod");
            Map<SubstanceKey, Long> portion = rule.has("portion") ? boundedAmounts(rule, "portion") : matter;
            long divisor = positiveLong(rule, "divisor");
            if (divisor < 2 || portion.isEmpty()) throw new IllegalArgumentException("Invalid recovery divisor or portion");
            boolean active = reductionActive(rule, loaded);
            var reduced = new TreeMap<>(matter);
            for (var entry : portion.entrySet()) {
                long part = entry.getValue();
                long total = matter.getOrDefault(entry.getKey(), 0L);
                if (part > total || part % divisor != 0) {
                    throw new IllegalArgumentException("Invalid recovery portion for " + string(json, "item"));
                }
                if (active) reduced.put(entry.getKey(), total - part + part / divisor);
            }
            matter = reduced;
        }
        if (json.has("recovery_cap_with_mod")) {
            JsonObject rule = object(json, "recovery_cap_with_mod");
            SubstanceKey key = SubstanceKey.of(string(rule, "substance"), enumValue(Phase.class, string(rule, "phase")));
            long cap = positiveLong(rule, "amount");
            if (cap > matter.getOrDefault(key, 0L)) {
                throw new IllegalArgumentException("Recovery cap exceeds the profile for " + string(json, "item"));
            }
            if (reductionActive(rule, loaded)) {
                var reduced = new TreeMap<>(matter);
                reduced.put(key, cap);
                matter = reduced;
            }
        }
        return new MaterialProfile(string(json, "item"),
                json.has("item_count") ? Math.toIntExact(positiveLong(json, "item_count")) : 1, matter, synthesisMatter,
                boundedEnergy(json, "decomposition_energy"), boundedEnergy(json, "synthesis_energy"),
                boundedTicks(json, "ticks"));
    }

    public static FluidProfile fluidProfile(JsonObject json) {
        return new FluidProfile(string(json, "fluid"), Math.toIntExact(positiveLong(json, "amount")),
                boundedAmounts(json, "matter"), boundedEnergy(json, "decomposition_energy"),
                boundedEnergy(json, "synthesis_energy"), boundedTicks(json, "ticks"));
    }

    public static ProcessRecipe process(SubstanceId id, JsonObject json) {
        JsonObject industrial=json.has("industrial")?object(json,"industrial"):null;
        boolean known=false;
        if(industrial!=null&&industrial.has("requires_known_outputs")){
            var value=industrial.get("requires_known_outputs");
            if(!value.isJsonPrimitive()||!value.getAsJsonPrimitive().isBoolean())throw new IllegalArgumentException("Expected boolean: requires_known_outputs");
            known=value.getAsBoolean();
        }
        String catalyst = optionalString(json, "catalyst",
                industrial == null ? "" : optionalString(industrial, "catalyst", ""));
        return new ProcessRecipe(id, enumValue(ProcessType.class, string(json, "type")),
                boundedAmounts(json, "inputs"), boundedAmounts(json, "outputs"), boundedEnergy(json, "energy"),
                boundedTicks(json, "ticks"), optionalString(json, "requires_advancement", ""),
                industrial==null?0:Math.toIntExact(positiveLong(industrial,"min_field")),known,
                industrial==null?null:SubstanceId.parse(string(industrial,"product")),
                catalyst);
    }

    public static SynthesisRequirement synthesisRequirement(JsonObject json) {
        return new SynthesisRequirement(optionalString(json, "synthesis_machine", "material_synthesizer"),
                json.has("crystallization_tier") ? Math.toIntExact(positiveLong(json, "crystallization_tier")) : 1,
                optionalString(json, "requires_advancement", ""));
    }

    public static EnvironmentSource environmentSource(SubstanceId id, JsonObject json) {
        if (!json.has("renewable") || !json.get("renewable").isJsonPrimitive()
                || !json.get("renewable").getAsJsonPrimitive().isBoolean() || !json.get("renewable").getAsBoolean())
            throw new IllegalArgumentException("Environment sources must explicitly be renewable");
        Set<String> dimensions = new HashSet<>();
        for (JsonElement value : array(json, "dimensions")) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !dimensions.add(value.getAsString()))
                throw new IllegalArgumentException("Invalid source dimensions");
        }
        boolean requiresOpenAir = true;
        if (json.has("requires_open_air")) {
            JsonElement openAir = json.get("requires_open_air");
            if (!openAir.isJsonPrimitive() || !openAir.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("Expected boolean: requires_open_air");
            }
            requiresOpenAir = openAir.getAsBoolean();
        }
        Set<String> biomes = optionalStringSet(json, "biomes", 64);
        Set<String> biomeTags = optionalStringSet(json, "biome_tags", 32);
        int minY = json.has("min_y") ? signedInt(json, "min_y") : EnvironmentSource.UNBOUNDED_MIN_Y;
        int maxY = json.has("max_y") ? signedInt(json, "max_y") : EnvironmentSource.UNBOUNDED_MAX_Y;
        return new EnvironmentSource(id, boundedAmounts(json, "outputs"), boundedEnergy(json, "energy"),
                boundedTicks(json, "ticks"), dimensions, requiresOpenAir,
                optionalString(json, "probe_below", ""), biomes, biomeTags, minY, maxY);
    }

    private static Set<String> optionalStringSet(JsonObject json, String field, int maxEntries) {
        if (!json.has(field)) return Set.of();
        Set<String> out = new HashSet<>();
        JsonArray entries = array(json, field);
        if (entries.size() > maxEntries) {
            throw new IllegalArgumentException(field + " exceeds maximum of " + maxEntries);
        }
        for (JsonElement value : entries) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || !out.add(value.getAsString())) {
                throw new IllegalArgumentException("Invalid " + field + " entry");
            }
        }
        return out;
    }

    private static int signedInt(JsonObject json, String field) {
        JsonElement value = json.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected integer: " + field);
        }
        long raw = value.getAsBigDecimal().longValueExact();
        if (raw < -2048L || raw > 2048L) {
            throw new IllegalArgumentException(field + " out of altitude bounds [-2048, 2048]");
        }
        return (int) raw;
    }

    public static boolean modsMet(JsonObject json, Predicate<String> loaded) {
        if (json.has("required_mod") && !loaded.test(string(json, "required_mod"))) return false;
        if (!json.has("unavailable_with_mods")) return true;
        var entries = array(json, "unavailable_with_mods");
        if (entries.size() > 32) throw new IllegalArgumentException("Too many excluded mods");
        boolean present = false;
        for (var value : entries) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                    || !value.getAsString().matches("[a-z][a-z0-9_]{1,63}"))
                throw new IllegalArgumentException("Invalid excluded mod ID");
            present |= loaded.test(value.getAsString());
        }
        return !present;
    }

    public static String optionalString(JsonObject json, String field, String fallback) {
        return json.has(field) ? string(json, field) : fallback;
    }

    public static Set<String> passiveComponents(JsonObject json) {
        JsonArray entries = array(json, "components");
        if (entries.isEmpty() || entries.size() > PassiveComponents.MAX_ENTRIES) {
            throw new IllegalArgumentException("components must contain 1.." + PassiveComponents.MAX_ENTRIES + " entries");
        }
        Set<String> result = new java.util.TreeSet<>();
        for (JsonElement element : entries) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Expected string in components");
            }
            String id = PassiveComponents.validateAllowlistId(element.getAsString());
            if (!result.add(id)) {
                throw new IllegalArgumentException("Duplicate passive component in document: " + id);
            }
        }
        return java.util.Collections.unmodifiableSet(result);
    }

    public static SynthesisCategory synthesisCategory(JsonObject json) {
        return enumValue(SynthesisCategory.class, string(json, "category"));
    }

    public static String synthesisGroup(JsonObject json) {
        if (!json.has("synthesis_group")) return "";
        String group = string(json, "synthesis_group");
        if (group.isEmpty() || group.length() > 128 || !group.matches("[a-z0-9_.:/-]+")) {
            throw new IllegalArgumentException("Invalid synthesis_group: " + group);
        }
        return group;
    }

    public static String string(JsonObject json, String field) {
        JsonElement value = json.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected string: " + field);
        }
        return value.getAsString();
    }

    static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
    }

    private static int boundedTicks(JsonObject json, String field) {
        long ticks = positiveLong(json, field);
        if (ticks > MAX_PROFILE_TICKS) {
            throw new IllegalArgumentException(field + " exceeds maximum: " + MAX_PROFILE_TICKS);
        }
        return (int) ticks;
    }

    private static long boundedEnergy(JsonObject json, String field) {
        long energy = positiveLong(json, field);
        if (energy > MAX_PROFILE_ENERGY) {
            throw new IllegalArgumentException(field + " exceeds maximum: " + MAX_PROFILE_ENERGY);
        }
        return energy;
    }

    private static Map<SubstanceKey, Long> boundedAmounts(JsonObject json, String field) {
        Map<SubstanceKey, Long> result = amounts(json, field);
        long total = 0L;
        for (long amount : result.values()) {
            if (amount > MAX_MATTER_TOTAL || total > MAX_MATTER_TOTAL - amount) {
                throw new IllegalArgumentException(field + " total exceeds maximum: " + MAX_MATTER_TOTAL);
            }
            total += amount;
        }
        return result;
    }

    private static Map<SubstanceKey, Long> amounts(JsonObject json, String field) {
        TreeMap<SubstanceKey, Long> result = new TreeMap<>();
        for (JsonElement element : array(json, field)) {
            JsonObject entry = element.getAsJsonObject();
            SubstanceKey key = SubstanceKey.of(string(entry, "substance"), enumValue(Phase.class, string(entry, "phase")));
            long amount = positiveLong(entry, "amount");
            if (result.putIfAbsent(key, amount) != null) {
                throw new IllegalArgumentException("Duplicate substance/phase in " + field + ": " + key);
            }
        }
        return result;
    }

    private static JsonObject object(JsonObject json, String field) {
        if (!json.has(field) || !json.get(field).isJsonObject()) {
            throw new IllegalArgumentException("Expected object: " + field);
        }
        return json.getAsJsonObject(field);
    }

    private static JsonArray array(JsonObject json, String field) {
        if (!json.has(field) || !json.get(field).isJsonArray()) {
            throw new IllegalArgumentException("Expected array: " + field);
        }
        return json.getAsJsonArray(field);
    }

    private static long positiveLong(JsonObject json, String field) {
        return positiveLong(json.get(field), field);
    }

    private static long positiveLong(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected integer: " + field);
        }
        long result = value.getAsBigDecimal().longValueExact();
        if (result <= 0) {
            throw new IllegalArgumentException("Expected positive integer: " + field);
        }
        return result;
    }
}
