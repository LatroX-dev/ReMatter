package dev.latrox.rematter.content.generation;

import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Verifies the closed nine-crystal fuel set, exclusive recipes, non-loop clay/synthesis guards, and audited yields. */
class CrystalFuelAuditTest {
    private static final Path ROOT = Path.of("src/main/resources/data/rematter");
    private static final long MAX_AUDITED_YIELD = 1_000_000L;
    private static final Map<String, String> ADDITIVE_PREP_RECIPES = Map.of(
            "ice_matrix_crystal", "recipe/silith.json",
            "copper_matrix_crystal", "recipe/copper_dust.json",
            "amber_matrix_crystal", "recipe/gold_dust.json",
            "ember_matrix_crystal", "",
            "violet_matrix_crystal", "recipe/amethyst_dust.json",
            "blue_matrix_crystal", "recipe/lapis_dust.json",
            "leaf_matrix_crystal", "recipe/emerald_dust.json",
            "mint_matrix_crystal", "recipe/diamond_powder.json");

    private static JsonObject read(String path) throws Exception { return JsonParser.parseString(Files.readString(ROOT.resolve(path))).getAsJsonObject(); }
    private static boolean isChemistryEnabled(JsonObject json) {
        return !(json.has("disabled") && json.get("disabled").getAsBoolean());
    }

    @Test void enabledCrystalFuelsYieldNetSurplusWithinAuditedBoundsAndRequireNonRenewableClay() throws Exception {
        var silith = read("recipe/silith.json"); assertEquals("minecraft:sand", silith.get("primary").getAsString()); assertEquals(1, silith.getAsJsonObject("result").get("count").getAsInt());
        var argil = read("recipe/argil.json"); assertEquals("minecraft:clay_ball", argil.get("primary").getAsString()); assertEquals(1, argil.getAsJsonObject("result").get("count").getAsInt());
        var blend = read("recipe/matrix_blend.json");
        assertEquals("rematter:silith", blend.get("primary").getAsString()); assertEquals("rematter:argil", blend.get("secondary").getAsString());
        int outputs = blend.getAsJsonObject("result").get("count").getAsInt(); assertEquals(4, outputs);
        var core = read("recipe/matrix_crystal.json");
        assertEquals("rematter:preparation", core.get("type").getAsString());
        assertEquals("rematter:matrix_blend", core.get("primary").getAsString()); assertEquals(1, core.getAsJsonObject("result").get("count").getAsInt());
        long basePrepNominal = (silith.get("energy").getAsLong() + argil.get("energy").getAsLong() + blend.get("energy").getAsLong()) / outputs
                + core.get("energy").getAsLong();

        var baseCrystalFuel = CrystalFuelData.parse(read("rematter/crystal_fuel/matrix_crystal.json")).orElseThrow();
        var clayProfile = read("rematter/material_profile/vanilla/clay_ball.json");
        assertTrue(isChemistryEnabled(clayProfile), "minecraft:clay_ball profile must stay active");
        int clayItemCount = clayProfile.has("item_count") ? clayProfile.get("item_count").getAsInt() : 1;
        long clayPerBatch = 0L;
        var clayInputs = clayProfile.has("synthesis_matter") ? clayProfile.getAsJsonArray("synthesis_matter") : clayProfile.getAsJsonArray("matter");
        for (var entry : clayInputs) {
            var obj = entry.getAsJsonObject();
            if ("rematter:clay".equals(obj.get("substance").getAsString())
                    && (!obj.has("phase") || "solid".equals(obj.get("phase").getAsString()))) {
                clayPerBatch += obj.get("amount").getAsLong();
            }
        }
        assertTrue(clayItemCount >= 1 && clayPerBatch > 0L, "minecraft:clay_ball must specify positive clay feedstock ratio");

        try (var paths = Files.walk(ROOT.resolve("rematter/environment_source"))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".json")).toList()) {
                var doc = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (!isChemistryEnabled(doc) || !doc.has("outputs")) continue;
                doc.getAsJsonArray("outputs").forEach(entry -> assertNotEquals("rematter:clay",
                        entry.getAsJsonObject().get("substance").getAsString(),
                        "Enabled environment source must not output rematter:clay: " + file));
            }
        }
        try (var paths = Files.walk(ROOT.resolve("rematter/process"))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".json")).toList()) {
                var doc = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (!isChemistryEnabled(doc) || !doc.has("outputs")) continue;
                long clayOut = 0L;
                for (var entry : doc.getAsJsonArray("outputs")) {
                    var obj = entry.getAsJsonObject();
                    if ("rematter:clay".equals(obj.get("substance").getAsString())) {
                        clayOut += obj.get("amount").getAsLong();
                    }
                }
                if (clayOut <= 0L) continue;
                assertTrue(doc.has("industrial") && doc.get("industrial").isJsonObject(),
                        "Enabled clay process must be industrial: " + file);
                var ind = doc.getAsJsonObject("industrial");
                assertTrue(ind.has("min_field") && ind.get("min_field").getAsInt() >= 4,
                        "Enabled clay process must require min_field >= 4: " + file);
                assertTrue(ind.has("requires_known_outputs") && ind.get("requires_known_outputs").getAsBoolean(),
                        "Enabled clay process must require known outputs: " + file);
                long energy = doc.get("energy").getAsLong();
                long discounted = energy - energy / 4L;
                assertTrue(discounted * clayPerBatch * baseCrystalFuel.count() >= clayOut * clayItemCount * outputs * baseCrystalFuel.energy(),
                        "Discounted clay process energy must cover base matrix_crystal burn yield: " + file);
            }
        }

        Set<Long> distinctYields = new HashSet<>();
        long baseYield = Long.MAX_VALUE;
        long maxTier0 = Long.MIN_VALUE;
        long minTier1 = Long.MAX_VALUE;
        for (String id : CrystalFuelData.ALLOWED) {
            String shortId = id.substring("rematter:".length());
            var data = read("rematter/crystal_fuel/" + shortId + ".json");
            var fuel = CrystalFuelData.parse(data).orElseThrow();
            assertEquals(1, fuel.count());
            assertTrue(distinctYields.add(fuel.energy()), "Each Matrix Crystal must have its own distinct burn yield: " + id);
            var synth = read("rematter/synthesis/compat/rematter/" + shortId + ".json");
            assertTrue(synth.get("disabled").getAsBoolean(), "Crystal fuel must stay disabled for Material Synthesizer: " + id);

            var prep = read("recipe/" + shortId + ".json");
            int minTier = prep.get("minimum_tier").getAsInt();
            long prepEnergy = prep.get("energy").getAsLong();
            long additivePrep = 0L;
            if (!shortId.equals("matrix_crystal")) {
                String additivePath = ADDITIVE_PREP_RECIPES.get(shortId);
                assertNotNull(additivePath, "Missing additive mapping for " + shortId);
                if (!additivePath.isEmpty()) additivePrep = read(additivePath).get("energy").getAsLong();
            }
            long fullPrepNominal = shortId.equals("matrix_crystal") ? basePrepNominal : basePrepNominal + additivePrep + prepEnergy;
            assertTrue(fuel.energy() > fullPrepNominal, "Burn yield must exceed full nominal preparation chain: " + id);
            assertTrue(fuel.energy() <= MAX_AUDITED_YIELD, "Burn yield exceeds audited ceiling: " + id);
            if (shortId.equals("matrix_crystal")) baseYield = fuel.energy();
            if (minTier == 0) maxTier0 = Math.max(maxTier0, fuel.energy());
            else minTier1 = Math.min(minTier1, fuel.energy());
        }
        assertEquals(9, distinctYields.size());
        assertTrue(minTier1 > maxTier0, "Tier-1 crystal fuels must yield strictly more than Tier-0 fuels");
        assertEquals(baseYield, distinctYields.stream().mapToLong(Long::longValue).min().orElseThrow(),
                "Plain Matrix Crystal must have the lowest burn yield");
    }
    @Test void allOwnCoreProducersAndReclaimsAreExplicitAndOneForOne() throws Exception {
        Map<String, Set<String>> actual = new HashMap<>();
        try (var paths = Files.walk(ROOT.resolve("recipe"))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".json")).toList()) {
                var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                var results = new java.util.ArrayList<JsonObject>();
                if (json.has("result") && json.get("result").isJsonObject()) results.add(json.getAsJsonObject("result"));
                if (json.has("results")) json.getAsJsonArray("results").forEach(value -> results.add(value.getAsJsonObject()));
                for (var result : results) {
                    String output = result.get("id").getAsString();
                    if (CrystalFuelData.ALLOWED.contains(output)) actual.computeIfAbsent(output, ignored -> new HashSet<>())
                            .add(ROOT.resolve("recipe").relativize(file).toString());
                }
            }
        }
        Set<String> expected = new HashSet<>(); expected.add("matrix_crystal.json");
        for (String fuel : CrystalFuelData.ALLOWED) if (!fuel.equals("rematter:matrix_crystal")) {
            String name = fuel.substring("rematter:".length()); expected.add(name + "_reclaim.json");
            var preparation = read("recipe/" + name + ".json");
            assertEquals("rematter:preparation", preparation.get("type").getAsString());
            assertEquals("rematter:matrix_crystal", preparation.get("primary").getAsString());
            assertFalse(preparation.has("primary_count"));
            assertEquals(1, preparation.getAsJsonObject("result").get("count").getAsInt());
            var reclaim = read("recipe/" + name + "_reclaim.json"); assertEquals(fuel, reclaim.get("primary").getAsString());
            assertEquals("rematter:preparation", reclaim.get("type").getAsString());
            assertEquals(2, reclaim.get("minimum_tier").getAsInt());
            assertEquals(2, reclaim.getAsJsonArray("results").size());
            assertEquals("rematter:matrix_crystal", reclaim.getAsJsonArray("results").get(0).getAsJsonObject().get("id").getAsString());
            assertEquals(1, reclaim.getAsJsonArray("results").get(0).getAsJsonObject().get("count").getAsInt());
            assertEquals(1, reclaim.getAsJsonArray("results").get(1).getAsJsonObject().get("count").getAsInt());
            String additive = preparation.get("secondary").getAsString();
            String returned = reclaim.getAsJsonArray("results").get(1).getAsJsonObject().get("id").getAsString();
            if (additive.startsWith("#")) {
                String[] tag = additive.substring(1).split(":", 2);
                var values = JsonParser.parseString(Files.readString(ROOT.getParent().resolve(tag[0] + "/tags/item/" + tag[1] + ".json")))
                        .getAsJsonObject().getAsJsonArray("values");
                assertTrue(values.asList().stream().anyMatch(value -> value.isJsonPrimitive() && value.getAsString().equals(returned)),
                        "Reclaim must return one item of the original additive tag");
            } else assertEquals(additive, returned);
            assertEquals(Set.of(name + ".json"), actual.get(fuel), "A coloured core has no other single- or multi-result producer");
        }
        assertEquals(expected, actual.get("rematter:matrix_crystal"), "A new source of matrix cores requires a fresh closed-cycle audit");
        assertEquals(CrystalFuelData.ALLOWED, actual.keySet());
    }

    @Test void everyCrystalHasExactlyOnePreparationSourceWithinAuditedYieldCeiling() throws Exception {
        Set<String> creation = new HashSet<>();
        try (var paths = Files.walk(ROOT.resolve("recipe"))) {
            for (Path file : paths.filter(p -> p.toString().endsWith(".json")).toList()) {
                var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                if (!json.has("result") || !json.get("result").isJsonObject()) continue;
                var result = json.getAsJsonObject("result");
                String output = result.get("id").getAsString();
                if (!CrystalFuelData.ALLOWED.contains(output)) continue;
                assertTrue(creation.add(output), "More than one direct producer of " + output);
                String id = output.substring("rematter:".length());
                assertEquals(id + ".json", ROOT.resolve("recipe").relativize(file).toString());
                assertEquals("rematter:preparation", json.get("type").getAsString());
                assertEquals(1, result.get("count").getAsInt());
                assertEquals(4000, json.get("energy").getAsInt());
                assertEquals(320, json.get("ticks").getAsInt());
                int tier = Set.of("matrix_crystal", "ice_matrix_crystal", "copper_matrix_crystal", "amber_matrix_crystal", "ember_matrix_crystal").contains(id) ? 0 : 1;
                assertEquals(tier, json.get("minimum_tier").getAsInt());
                long yield = CrystalFuelData.parse(read("rematter/crystal_fuel/" + id + ".json")).orElseThrow().energy();
                assertTrue(yield > json.get("energy").getAsLong(), "Crystal fuel must pay back its own preparation step: " + id);
                assertTrue(yield <= MAX_AUDITED_YIELD, "Crystal fuel exceeds audited ceiling: " + id);
                assertFalse(json.has("tertiary"));
            }
        }
        assertEquals(CrystalFuelData.ALLOWED, creation, "All nine cores have their reviewed exclusive preparation route");
    }
}
