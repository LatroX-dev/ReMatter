package dev.latrox.rematter.chemistry;

import com.google.gson.JsonParser;
import dev.latrox.rematter.data.ChemistryDocuments;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Worst-case alternative conversions, using whole profile batches. */
class AlternativeRecipeBalanceTest {
    private static final SubstanceKey STARCH = solid("starch");
    private static final SubstanceKey SALT = solid("salt");
    private static final SubstanceKey PIGMENT = solid("pigment");
    private static final SubstanceKey WOOD = solid("cellulose");

    private static SubstanceKey solid(String name) {
        return SubstanceKey.of("rematter:" + name, Phase.SOLID);
    }

    private static MaterialProfile profile(String id) {
        return ShippedChemistry.standalone().profile(id).orElseThrow(() -> new AssertionError(id));
    }

    private static MaterialProfile vanilla(String name, String... mods) throws IOException {
        var path = ShippedChemistry.MAIN_RESOURCES.resolve("data/rematter/rematter/material_profile/vanilla/" + name + ".json");
        var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        return ChemistryDocuments.materialProfile(json, Set.of(mods)::contains);
    }

    @Test
    void synthesisPaysForAllGuaranteedOutputsIncludingSeedsAndUnpackedSalt() {
        var pumpkin = profile("minecraft:pumpkin");
        var fruit = profile("minecraft:carved_pumpkin");
        assertEquals(fruit.matter(), pumpkin.matter());
        assertEquals(fruit.matter().get(STARCH) + 4 * profile("minecraft:pumpkin_seeds").matter().get(STARCH),
                pumpkin.synthesisMatter().get(STARCH));
        var salt = profile("mekanism:block_salt");
        long dust = profile("resourceunified:salt_dust").matter().get(SALT);
        assertEquals(4 * dust, salt.matter().get(SALT));
        assertEquals(9 * dust, salt.synthesisMatter().get(SALT));
        long powder = profile("minecraft:blaze_powder").matter().get(solid("cinderium"));
        assertEquals(5 * powder, profile("minecraft:blaze_rod").synthesisMatter().get(solid("cinderium")));
        assertEquals(3 * profile("minecraft:ghast_tear").matter().get(solid("cinderium"))
                        + profile("minecraft:soul_sand").matter().get(solid("cinderium")),
                profile("minecraft:dried_ghast").matter().get(solid("cinderium")));
    }

    @Test
    void higherCostRequiresAllProcessingProviders() throws IOException {
        var plain = vanilla("ender_pearl");
        var providers = List.of("enderio", "resourceunified", "ae2");
        for (int mask = 0; mask < 8; mask++) {
            var installed = new java.util.ArrayList<String>();
            for (int bit = 0; bit < 3; bit++) {
                if ((mask & (1 << bit)) != 0) installed.add(providers.get(bit));
            }
            var pearl = vanilla("ender_pearl", installed.toArray(String[]::new));
            assertEquals(plain.matter(), pearl.matter());
            for (var entry : plain.matter().entrySet()) {
                assertEquals((mask == 7 ? 9 : 1) * entry.getValue(), pearl.synthesisMatter().get(entry.getKey()));
            }
        }
        assertEquals(200L, vanilla("cactus").synthesisMatter().get(WOOD));
        assertEquals(1_200L, vanilla("cactus", "enderio").synthesisMatter().get(WOOD));
    }

    @Test
    void malformedConditionalCostsAreRejectedEvenWithNoOptionalMods() throws IOException {
        var path = ShippedChemistry.MAIN_RESOURCES.resolve("data/rematter/rematter/material_profile/vanilla/cactus.json");
        var json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        String field = "synthesis_matter_requires_mods";
        for (String invalid : List.of("[]", "[false]", "[\"bad:id\"]", "[\"abc\",\"abc\"]",
                "[\"absent\",null]", "[" + "\"abc\",".repeat(32) + "\"last\"]")) {
            var bad = json.deepCopy();
            bad.add(field, JsonParser.parseString(invalid));
            assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(bad));
        }
        json.getAsJsonArray("synthesis_matter").get(0).getAsJsonObject().addProperty("amount", 1);
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json));
        json.remove("synthesis_matter");
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json));
    }

    @Test
    void singleDyeCoversAllOutputsAndNestedWoolKeepsTheSameDiscount() throws IOException {
        long dye = profile("minecraft:magenta_dye").synthesisMatter().get(PIGMENT);
        assertEquals(4 * dye, profile("botania:fertilizer").matter().get(PIGMENT));
        for (String color : List.of("black", "blue", "brown", "cyan", "gray", "green", "light_blue", "light_gray",
                "lime", "magenta", "orange", "pink", "purple", "red", "yellow")) {
            String wool = color + "_wool";
            String carpet = color + "_carpet";
            var ordinary = vanilla(wool);
            var sawn = vanilla(wool, "mekanism");
            assertEquals(100L, ordinary.matter().get(PIGMENT));
            assertEquals(ordinary.synthesisMatter(), sawn.synthesisMatter());
            assertTrue(3 * sawn.matter().get(PIGMENT) <= dye);
            assertEquals(200L, vanilla(carpet).matter().get(PIGMENT));
            assertTrue(vanilla(carpet, "mekanism").matter().get(PIGMENT) <= 2 * sawn.matter().get(PIGMENT));
            for (var batch : List.of(vanilla(carpet, "wooltweaks"), vanilla(carpet, "wooltweaks", "mekanism"))) {
                assertEquals(3, batch.itemCount());
                assertTrue(8 * batch.matter().get(PIGMENT) <= 3 * dye);
                assertEquals(2_000L, batch.matter().get(solid("protein")));
            }
        }
        assertEquals(5 * profile("minecraft:gray_wool").matter().get(PIGMENT),
                profile("measurements:tape_measure").matter().get(PIGMENT));
    }

    @Test
    void strawAndMudCannotProduceExtraStrawViaSeedsAndBiofuel() throws IOException {
        long strawCost = profile("farmersdelight:straw").synthesisMatter().get(WOOD);
        long seedCost = profile("minecraft:pumpkin_seeds").synthesisMatter().get(STARCH);
        var fuel = profile("mekanism:bio_fuel");
        for (String name : List.of("packed_mud", "mud_bricks", "mud_brick_slab", "mud_brick_stairs", "mud_brick_wall")) {
            var ordinary = vanilla(name);
            var alternative = vanilla(name, "farmersdelight");
            assertEquals(400L, ordinary.matter().get(STARCH));
            assertEquals(ordinary.synthesisMatter(), alternative.synthesisMatter());
            assertTrue(2 * alternative.matter().get(STARCH) * fuel.matter().get(WOOD)
                    <= seedCost * strawCost * fuel.itemCount());
        }
        assertEquals(6 * profile("minecraft:mud_bricks").matter().get(STARCH),
                profile("waystones:mud_bricks_waystone").matter().get(STARCH));
    }

    @Test
    void eachPalisadeBatchIsBoundedByThePlankRecipe() {
        for (String wood : List.of("acacia", "bamboo", "birch", "cherry", "crimson", "dark_oak", "jungle",
                "mangrove", "oak", "spruce", "warped")) {
            var block = profile("decorative_blocks:" + wood + "_palisade");
            var plank = profile("minecraft:" + wood + "_planks");
            int perPlank = wood.equals("bamboo") ? 2 : 1;
            assertEquals(6, block.itemCount());
            assertEquals(block.itemCount() * plank.matter().get(WOOD), perPlank * block.matter().get(WOOD), wood);
        }
    }
}
