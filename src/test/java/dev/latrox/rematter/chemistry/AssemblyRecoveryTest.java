package dev.latrox.rematter.chemistry;

import com.google.gson.JsonObject;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AssemblyRecoveryTest {
    private static final ChemistryRegistry REGISTRY = ShippedChemistry.standalone();
    private static final SubstanceKey WOOD = solid("cellulose");
    private static final SubstanceKey IRON = solid("iron");

    private static SubstanceKey solid(String name) {
        return SubstanceKey.of("rematter:" + name, Phase.SOLID);
    }

    private static JsonObject document(String path) {
        return ShippedChemistry.read(ShippedChemistry.MAIN_RESOURCES.resolve("data/rematter/rematter/" + path + ".json"));
    }

    @Test
    void nestedRecipesCountEachConsumedPartOnceAndKeepWholeOutputLots() {
        var repeater = document("material_profile/vanilla/repeater");
        var expected = Map.of(WOOD, 40L, solid("arcanium"), 3_000L, solid("silica"), 6_000L,
                solid("calcium_oxide"), 3_000L, solid("alumina"), 3_000L);
        assertEquals(expected, ChemistryDocuments.materialProfile(repeater, "mekanism"::equals).matter());
        assertEquals(200L, ChemistryDocuments.materialProfile(repeater).matter().get(WOOD));
        var hook = REGISTRY.profile("minecraft:tripwire_hook").orElseThrow();
        assertEquals(2, hook.itemCount());
        assertEquals(Map.of(IRON, 1000L, WOOD, 120L), hook.matter());
        assertEquals(Map.of(IRON, 5000L, WOOD, 800L), REGISTRY.profile("minecraft:hopper").orElseThrow().matter());
        assertEquals(340L, REGISTRY.profile("minecraft:wooden_pickaxe").orElseThrow().matter().get(WOOD));
        assertEquals("minecraft:diamond", RecoveryGuide.forItem(REGISTRY, "minecraft:netherite_pickaxe")
                .orElseThrow().targetId());
    }

    @Test
    void acceleratorsAndGrindingBallsRecoverOnlyThePaidBatch() {
        assertLot("ae2:crafting_accelerator", 1, Map.of(solid("arcanium"), 1_000L,
                solid("certus_quartz"), 250L, IRON, 4_000L, solid("silica"), 1_500L));
        assertLot("oritech:motor", 6, Map.of(IRON, 4_000L, solid("nickel"), 5_000L));
        assertLot("oritech:magnetic_coil", 6, Map.of(IRON, 1_000L, solid("nickel"), 2_000L));
        assertLot("enderio:conductive_alloy_grinding_ball", 24, Map.of(solid("copper"), 2_500L, IRON, 2_500L));
    }

    @Test
    void reusableUtensilsAndPatternPlaceholdersContributeNoMatter() {
        var water = SubstanceKey.of("rematter:water", Phase.LIQUID);
        assertLot("croptopia:bacon", 1, Map.of(solid("protein"), 400L, water, 200L));
        assertLot("croptopia:macaron", 2, Map.of(solid("calcium_phosphate"), 100L,
                solid("protein"), 250L, solid("starch"), 200L, solid("sucrose"), 400L));
        assertLot("croptopia:olive_oil", 1, Map.of(solid("sucrose"), 200L, water, 200L));
        assertLot("croptopia:peanut_butter", 4, Map.of(solid("starch"), 400L));
        assertLot("infinity_nexus_mod:sliced_apple", 4, Map.of(solid("sucrose"), 200L, water, 200L));
        assertLot("botania:pattern_1_1", 1, Map.of(solid("arcanium"), 1_000L, solid("silica"), 1_000L));
    }

    private static void assertLot(String id, int count, Map<SubstanceKey, Long> contents) {
        var profile = REGISTRY.profile(id).orElseThrow();
        assertEquals(count, profile.itemCount(), id);
        assertEquals(contents, profile.matter(), id);
        assertFalse(REGISTRY.synthesisPolicy().allowsItem(id), id);
    }

    @Test
    void everyAssemblyHasAnExactProfileAndNoSynthesisPermission() {
        var rows = ShippedChemistry.read(Path.of("tools/data/assembly_components.json")).getAsJsonObject("items");
        assertTrue(rows.size() >= 11_784);
        for (var entry : rows.entrySet()) {
            var id = entry.getKey();
            var profile = REGISTRY.profile(id).orElseThrow(() -> new AssertionError(id));
            assertEquals(entry.getValue().getAsJsonObject().get("count").getAsInt(), profile.itemCount(), id);
            assertFalse(REGISTRY.synthesisPolicy().allowsItem(id), id);
            assertTrue(RecoveryGuide.forItem(REGISTRY, id).isPresent(), id);
        }
    }

    @Test
    void alternateRecipesAndMultiOutputBatchesOnlyReturnCommonPaidInputs() {
        assertEquals(Map.of(WOOD, 200L), REGISTRY.profile("growable_ores:diamond_cane").orElseThrow().matter());
        var processor = REGISTRY.profile("ae2:logic_processor").orElseThrow();
        assertEquals(Map.of(solid("arcanium"), 1_000L, solid("silica"), 1_000L), processor.matter());
        var gate = REGISTRY.profile("powah:ender_gate_basic").orElseThrow();
        assertEquals(12, gate.itemCount());
        assertEquals(Map.of(IRON, 1_000L, solid("alumina"), 3_072L, solid("silica"), 12_000L), gate.matter());
        var arches = REGISTRY.profile("terrariums:glass_arch").orElseThrow();
        assertEquals(4, arches.itemCount());
        assertEquals(Map.of(solid("silica"), 750L), arches.matter());
        var cookies = REGISTRY.profile("ecologics:maple_cookie").orElseThrow();
        assertEquals(8, cookies.itemCount());
        assertEquals(Map.of(solid("starch"), 800L), cookies.matter());
    }

    @Test
    void rodsAndWaySignsRecoverOnlyTheirPaidShare() {
        for (String id : new String[]{"powah:dielectric_rod", "powah:dielectric_rod_horizontal"}) {
            var rod = REGISTRY.profile(id).orElseThrow();
            assertEquals(8, rod.itemCount());
            assertEquals(Map.of(IRON, 1_125L, solid("clay"), 250L), rod.matter());
            assertFalse(REGISTRY.synthesisPolicy().allowsItem(id));
        }
        var sign = REGISTRY.profile("supplementaries:productivetrees/way_sign_ipe").orElseThrow();
        assertEquals(1, sign.itemCount());
        assertEquals(Map.of(WOOD, 100L), sign.matter());
        assertFalse(REGISTRY.synthesisPolicy().allowsItem(sign.itemId()));
    }

    @Test
    void advancedEquipmentDoesNotGrantDirectSynthesis() {
        var boots = REGISTRY.profile("botania:terrasteel_boots").orElseThrow();
        assertEquals(Map.of(WOOD, 4_800L, IRON, 3_000L, solid("diamond"), 3_000L,
                solid("enderion"), 3_000L, solid("silica"), 3_000L), boots.matter());
        assertFalse(REGISTRY.synthesisPolicy().allowsItem(boots.itemId()));
        var sword = REGISTRY.profile("mysticalagriculture:supremium_sword").orElseThrow();
        assertEquals(Map.of(IRON, 2_000L, solid("diamond"), 2_000L,
                solid("prosperity_essence"), 16_000L, solid("supremium_essence"), 8_000L), sword.matter());
        assertFalse(REGISTRY.synthesisPolicy().allowsItem(sword.itemId()));
    }

    @Test
    void coloredAndOxidizedPartsRetainTheSamePaidMaterials() {
        for (var pair : new String[][] {
                {"minecraft:white_shulker_box", "minecraft:shulker_box"},
                {"minecraft:black_bundle", "minecraft:bundle"},
                {"minecraft:waxed_oxidized_copper_bulb", "minecraft:copper_bulb"},
                {"enderio:fused_quartz_da_purple", "enderio:fused_quartz_d"},
                {"enderio:clear_glass_na_lime", "enderio:clear_glass"},
                {"mekanismadditions:aqua_plastic", "mekanism:hdpe_sheet"}}) {
            var variant = REGISTRY.profile(pair[0]).orElseThrow();
            var base = REGISTRY.profile(pair[1]).orElseThrow();
            assertEquals(base.itemCount(), variant.itemCount(), pair[0]);
            assertEquals(base.matter(), variant.matter(), pair[0]);
        }
        assertEquals(Map.of(solid("crystalline_silica"), 4_000L, solid("amethyst"), 4_000L),
                REGISTRY.profile("enderio:fused_quartz_da_purple").orElseThrow().matter());
        // Six planks and three books. A pair of books recovers three page shares.
        assertEquals(Map.of(WOOD, 1_200L + 3 * 6L),
                REGISTRY.profile("productivetrees:wenge_bookshelf").orElseThrow().matter());
        assertEquals(Map.of(WOOD, 1_200L),
                REGISTRY.profile("refurbished_furniture:oak_table").orElseThrow().matter());
        assertFalse(REGISTRY.profile("minecraft:flint_and_steel").orElseThrow().matter().containsKey(IRON));
    }

    @Test
    void framesUseOnlyWholeLotsAndTheStickAdjustmentAppliesJustOnce() {
        for (String part : new String[]{"framed_cube", "framed_slab", "framed_pyramid"}) {
            var json = document("material_profile/compat/framedblocks/" + part);
            var plain = ChemistryDocuments.materialProfile(json);
            var withSaw = ChemistryDocuments.materialProfile(json, "mekanism"::equals);
            assertEquals(switch (part) {
                case "framed_cube" -> 1;
                case "framed_slab" -> 2;
                default -> 4;
            }, plain.itemCount());
            assertEquals(plain.itemCount(), withSaw.itemCount());
            assertEquals(Map.of(WOOD, 200L), plain.matter());
            assertEquals(Map.of(WOOD, 120L), withSaw.matter());
        }
        var strip = REGISTRY.profile("framedblocks:framed_corner_strip").orElseThrow();
        assertEquals(64, strip.itemCount());
        assertEquals(Map.of(WOOD, 25L), strip.matter());
    }

    @Test
    void devicesAndCropsKeepTheirConstituentsWithoutGrantingManufacturedOutputs() {
        var core = Map.of(solid("silica"), 1_000L, solid("certus_quartz"), 500L);
        for (String id : new String[]{"ae2:red_smart_dense_cable", "ae2:white_smart_dense_cable"}) {
            assertEquals(core, REGISTRY.profile(id).orElseThrow().matter());
        }
        var cable = REGISTRY.profile("refinedstorage:cable").orElseThrow();
        assertEquals(12, cable.itemCount());
        assertEquals(4_500L, cable.matter().get(solid("copper")));
        var carrots = REGISTRY.profile("farmersdelight:carrot_crate").orElseThrow();
        assertEquals(Map.of(solid("starch"), 1_800L, solid("sucrose"), 900L,
                SubstanceKey.of("rematter:water", Phase.LIQUID), 900L), carrots.matter());
        for (String id : new String[]{"refinedstorage:controller", "refinedstorage:cable",
                "ae2:red_smart_dense_cable", "farmersdelight:carrot_crate", "framedblocks:framed_slab"}) {
            assertTrue(REGISTRY.profile(id).isPresent(), id);
            assertFalse(REGISTRY.synthesisPolicy().allowsItem(id), id);
        }
    }

    @Test
    void kitchenRecolorsKeepTheCommonMaterialsAndExcludeReturnedBuckets() {
        for (String color : new String[]{"", "red_", "white_", "light_blue_"}) {
            var sink = REGISTRY.profile("cookingforblockheads:" + color + "sink").orElseThrow();
            assertEquals(1, sink.itemCount());
            assertEquals(Map.of(IRON, 3_000L, solid("clay"), 20_000L), sink.matter());
            var chicken = REGISTRY.profile("cookingforblockheads:" + color + "chicken_sink").orElseThrow();
            assertEquals(Map.of(IRON, 3_000L, solid("clay"), 20_000L, WOOD, 200L,
                    solid("starch"), 7_200L), chicken.matter());
        }
        assertEquals(Map.of(IRON, 2_000L, WOOD, 800L),
                REGISTRY.profile("cookingforblockheads:red_fridge").orElseThrow().matter());
    }

    @Test
    void fungalFencesDiscountOnlySticksAndSlabsKeepTheirBatch() {
        var fence = document("material_profile/compat/regions_unexplored/blue_bioshroom_fence");
        var reduced = ChemistryDocuments.materialProfile(fence, "mekanism"::equals);
        assertEquals(3, reduced.itemCount());
        assertEquals(Map.of(WOOD, 440L), reduced.matter());
        assertEquals(Map.of(WOOD, 600L), ChemistryDocuments.materialProfile(fence).matter());
        var slabs = REGISTRY.profile("botania:blue_iridescent_slab").orElseThrow();
        assertEquals(6, slabs.itemCount());
        assertEquals(Map.of(WOOD, 600L), slabs.matter());
        var stairs = REGISTRY.profile("botania:white_pavement_stairs").orElseThrow();
        assertEquals(3, stairs.itemCount());
        assertEquals(REGISTRY.profile("botania:white_pavement").orElseThrow().matter(), stairs.matter());
    }

    @Test
    void transportersAndUpgradePathsUseOnlySharedIngredients() {
        var transporters = REGISTRY.profile("mekanism:basic_logistical_transporter").orElseThrow();
        var osmium = solid("osmium");
        assertEquals(8, transporters.itemCount());
        assertEquals(Map.of(IRON, 2_000L, osmium, 1_000L), transporters.matter());
        var expected = new java.util.HashMap<>(REGISTRY.profile("mekanism:basic_energy_cube").orElseThrow().matter());
        REGISTRY.profile("mekanism:alloy_infused").orElseThrow().matter().forEach(
                (key, units) -> expected.merge(key, units * 4, Long::sum));
        expected.merge(osmium, 2_000L, Long::sum);
        assertEquals(expected, REGISTRY.profile("mekanism:advanced_energy_cube").orElseThrow().matter(),
                "The installer path does not consume two additional energy tablets");
    }

    @Test
    void cableColorsAndModdedFurnitureUseTheEntirePaidBatch() {
        var cable = REGISTRY.profile("xnet:netcable_blue").orElseThrow();
        assertEquals(32, cable.itemCount());
        assertEquals(Map.of(solid("arcanium"), 3_000L, solid("silica"), 3_000L,
                solid("protein"), 1_000L), cable.matter());
        var door = REGISTRY.profile("mcwdoors:oak_stable_head_door").orElseThrow();
        assertEquals(3, door.itemCount());
        assertEquals(Map.of(WOOD, 800L, IRON, 750L), door.matter());
        var cans = REGISTRY.profile("stellaris:red_can").orElseThrow();
        assertEquals(9, cans.itemCount());
        assertEquals(Map.of(IRON, 5_000L), cans.matter());
    }

    @Test
    void moddedToolHandlesOnlyDiscountActualSticks() {
        var tool = document("material_profile/compat/stellaris/titanium_pickaxe");
        var titanium = solid("titanium");
        assertEquals(Map.of(WOOD, 200L, titanium, 3_000L), ChemistryDocuments.materialProfile(tool).matter());
        assertEquals(Map.of(WOOD, 40L, titanium, 3_000L),
                ChemistryDocuments.materialProfile(tool, "mekanism"::equals).matter());
        var pick = document("material_profile/compat/botania/manasteel_pick");
        assertEquals(Map.of(WOOD, 4_800L, IRON, 3_000L),
                ChemistryDocuments.materialProfile(pick, "mekanism"::equals).matter());
    }

    @Test
    void foodBatchesKeepLiquidWaterAndExcludeReusableContainers() {
        var soup = REGISTRY.profile("minecraft:beetroot_soup").orElseThrow();
        assertEquals(Map.of(solid("starch"), 600L, solid("sucrose"), 300L,
                SubstanceKey.of("rematter:water", Phase.LIQUID), 300L), soup.matter());
        var brittle = REGISTRY.profile("croptopia:almond_brittle").orElseThrow();
        assertEquals(2, brittle.itemCount());
        assertEquals(Map.of(solid("starch"), 100L, solid("sucrose"), 400L), brittle.matter());
        assertFalse(REGISTRY.synthesisPolicy().allowsItem(soup.itemId()));
    }

    @Test
    void rejectInexactOversizedOrEmptyPortionsEvenWhenOptionalModIsAbsent() {
        for (int bad : new int[]{0, 3, 201, 505}) {
            var json = document("material_profile/vanilla/wooden_pickaxe");
            var part = json.getAsJsonObject("recovery_divisor_with_mod").getAsJsonArray("portion");
            part.get(0).getAsJsonObject().addProperty("amount", bad);
            assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json));
        }
        var json = document("material_profile/vanilla/wooden_pickaxe");
        var portion = json.getAsJsonObject("recovery_divisor_with_mod").getAsJsonArray("portion");
        portion.add(portion.get(0).deepCopy());
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json));
        portion.remove(1);
        portion.remove(0);
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json));
        var helmet = document("material_profile/vanilla/diamond_helmet");
        helmet.getAsJsonObject("recovery_cap_with_mod").addProperty("amount", 5001);
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(helmet));
    }

    @Test
    void onlyExplicitNonSynthesizableSamplesCanCarryUnrelatedSecondaryIngredients() {
        JsonObject iron = document("material_research/iron");
        var family = ResearchCatalogue.parse("rematter:iron", iron, REGISTRY).orElseThrow();
        assertTrue(family.items().contains("minecraft:iron_pickaxe"));
        assertEquals(java.util.Set.of(IRON), family.substances());
        var invalid = iron.deepCopy();
        invalid.remove("component_samples");
        assertThrows(IllegalArgumentException.class, () -> ResearchCatalogue.parse("rematter:iron", invalid, REGISTRY));
        iron.getAsJsonArray("component_samples").add("minecraft:iron_ingot");
        assertThrows(IllegalArgumentException.class, () -> ResearchCatalogue.parse("rematter:iron", iron, REGISTRY));
    }
}
