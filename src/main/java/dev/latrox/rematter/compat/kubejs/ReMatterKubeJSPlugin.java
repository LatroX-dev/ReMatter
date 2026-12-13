package dev.latrox.rematter.compat.kubejs;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.latrox.rematter.api.ReMatterApi;
import dev.latrox.rematter.api.SubstanceView;
import dev.latvian.mods.kubejs.plugin.KubeJSPlugin;
import dev.latvian.mods.kubejs.script.BindingRegistry;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Optional KubeJS plugin exposing {@code ReMatter} schema-v1 datapack builders and read-only chemistry inspection
 * to pack scripts. All generated documents pass through ReMatter's full server-side conservation, phase,
 * energy-bound, and synthesis-allowlist validators on reload.
 */
public final class ReMatterKubeJSPlugin implements KubeJSPlugin {
    @Override
    public void registerBindings(BindingRegistry bindings) {
        bindings.add("ReMatter", Bindings.INSTANCE);
    }

    public static final class Bindings {
        public static final Bindings INSTANCE = new Bindings();

        private Bindings() {}

        public Collection<SubstanceView> substances() {
            return ReMatterApi.substances();
        }

        /** Builds a schema_version=1 chemical process JSON document for use with KubeJS server data generation. */
        public JsonObject process(String type, List<Map<String, Object>> inputs, List<Map<String, Object>> outputs,
                                  long energy, int ticks, String catalyst) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            doc.addProperty("type", type);
            doc.add("inputs", matterArray(inputs));
            doc.add("outputs", matterArray(outputs));
            doc.addProperty("energy", energy);
            doc.addProperty("ticks", ticks);
            if (catalyst != null && !catalyst.isEmpty()) {
                doc.addProperty("catalyst", catalyst);
            }
            return doc;
        }

        /** Builds a schema_version=1 decomposition/synthesis material profile JSON document. */
        public JsonObject materialProfile(String itemId, int itemCount, List<Map<String, Object>> matter,
                                          long decompositionEnergy, long synthesisEnergy, int ticks) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            doc.addProperty("item", itemId);
            if (itemCount != 1) doc.addProperty("item_count", itemCount);
            doc.add("matter", matterArray(matter));
            doc.addProperty("decomposition_energy", decompositionEnergy);
            doc.addProperty("synthesis_energy", synthesisEnergy);
            doc.addProperty("ticks", ticks);
            return doc;
        }

        /** Builds a schema_version=1 fluid profile JSON document. */
        public JsonObject fluidProfile(String fluidId, int amountMb, List<Map<String, Object>> matter,
                                       long decompositionEnergy, long synthesisEnergy, int ticks) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            doc.addProperty("fluid", fluidId);
            doc.addProperty("amount", amountMb);
            doc.add("matter", matterArray(matter));
            doc.addProperty("decomposition_energy", decompositionEnergy);
            doc.addProperty("synthesis_energy", synthesisEnergy);
            doc.addProperty("ticks", ticks);
            return doc;
        }

        /** Builds a schema_version=1 Energy Reactor matter fuel JSON document. */
        public JsonObject energyReactorFuel(String id, long fePerCorePerTick, List<Map<String, Object>> inputs) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            doc.addProperty("id", id);
            doc.addProperty("fe_per_core_per_tick", fePerCorePerTick);
            doc.add("inputs", matterArray(inputs));
            return doc;
        }

        /** Builds a schema_version=1 Primal Reactor condensation tier JSON document. */
        public JsonObject primalCondensation(String id, String translationKey, List<Map<String, Object>> inputs,
                                             long primalOutput, long energy, int ticks) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            doc.addProperty("id", id);
            doc.addProperty("translation_key", translationKey);
            doc.add("inputs", matterArray(inputs));
            doc.addProperty("primal_output", primalOutput);
            doc.addProperty("energy", energy);
            doc.addProperty("ticks", ticks);
            return doc;
        }

        /** Builds a disabled tombstone document to cleanly remove an existing datapack entry. */
        public JsonObject disable(String targetField, String targetId) {
            JsonObject doc = new JsonObject();
            doc.addProperty("schema_version", 1);
            if (targetField != null && !targetField.isEmpty()) {
                doc.addProperty(targetField, targetId);
            }
            doc.addProperty("disabled", true);
            return doc;
        }

        private static final long MAX_SAFE_JS_INT = 9_007_199_254_740_991L;

        private static JsonArray matterArray(List<Map<String, Object>> entries) {
            JsonArray arr = new JsonArray();
            if (entries == null) return arr;
            for (int index = 0; index < entries.size(); index++) {
                Map<String, Object> entry = entries.get(index);
                if (entry == null) {
                    throw new IllegalArgumentException("Matter entry at index " + index + " must not be null");
                }
                String substance = String.valueOf(entry.get("substance"));
                JsonObject obj = new JsonObject();
                obj.addProperty("substance", substance);
                obj.addProperty("phase", String.valueOf(entry.getOrDefault("phase", "solid")));
                obj.addProperty("amount", parseExactPositiveLong(entry.get("amount"), substance, index));
                arr.add(obj);
            }
            return arr;
        }

        private static long parseExactPositiveLong(Object raw, String substance, int index) {
            if (raw == null) {
                throw new IllegalArgumentException(
                        "Missing amount for substance '" + substance + "' at index " + index);
            }
            long parsed;
            if (raw instanceof Byte || raw instanceof Short || raw instanceof Integer || raw instanceof Long) {
                parsed = ((Number) raw).longValue();
            } else if (raw instanceof java.math.BigInteger bi) {
                try {
                    parsed = bi.longValueExact();
                } catch (ArithmeticException overflow) {
                    throw new IllegalArgumentException(
                            "Amount out of range for substance '" + substance + "' at index " + index + ": " + raw, overflow);
                }
            } else if (raw instanceof java.math.BigDecimal bd) {
                try {
                    parsed = bd.longValueExact();
                } catch (ArithmeticException invalid) {
                    throw new IllegalArgumentException(
                            "Non-integer or out-of-range amount for substance '" + substance + "' at index " + index + ": " + raw, invalid);
                }
            } else if (raw instanceof Number n) {
                double d = n.doubleValue();
                if (!Double.isFinite(d) || Math.rint(d) != d || Math.abs(d) > MAX_SAFE_JS_INT) {
                    throw new IllegalArgumentException(
                            "Amount must be a finite exact integer within safe JS range for substance '"
                                    + substance + "' at index " + index + ": " + raw);
                }
                parsed = (long) d;
            } else {
                String text = String.valueOf(raw).trim();
                try {
                    parsed = Long.parseLong(text);
                } catch (NumberFormatException invalid) {
                    throw new IllegalArgumentException(
                            "Invalid integer amount for substance '" + substance + "' at index " + index + ": " + raw, invalid);
                }
            }
            if (parsed <= 0L) {
                throw new IllegalArgumentException(
                        "Amount must be positive for substance '" + substance + "' at index " + index + ": " + parsed);
            }
            return parsed;
        }
    }
}
