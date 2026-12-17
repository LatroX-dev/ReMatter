package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.data.ChemistryDocuments;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EquipmentCompositionTest {
    private static final JsonObject PARTS = ShippedChemistry.read(Path.of("tools/data/equipment_components.json"));
    private static final ChemistryRegistry REGISTRY = ShippedChemistry.standalone();
    private static final SubstanceKey WOOD = solid("cellulose");
    private static final SubstanceKey IRON = solid("iron");
    private static final SubstanceKey DIAMOND = solid("diamond");
    private static final SubstanceKey GOLD = solid("gold");
    private static final SubstanceKey NETHERIUM = solid("netherium");
    private static final SubstanceKey PROTEIN = solid("protein");

    private static SubstanceKey solid(String name) {
        return SubstanceKey.of("rematter:" + name, Phase.SOLID);
    }

    private static Map<SubstanceKey, Long> full(String id) {
        return REGISTRY.profile(id).orElseThrow(() -> new AssertionError(id)).matter();
    }

    private static JsonObject document(String id) {
        var path = id.startsWith("minecraft:") ? "vanilla/" + id.substring("minecraft:".length())
                : "compat/" + id.replace(':', '/');
        return ShippedChemistry.read(ShippedChemistry.MAIN_RESOURCES.resolve(
                "data/rematter/rematter/material_profile/" + path + ".json"));
    }

    @Test
    void allEquipmentRemainsRecoveryOnlyAndUsesOnlyTheDeclaredConditionalDiscounts() {
        int upgrades = 0;
        assertEquals(309, PARTS.size());
        for (String id : PARTS.keySet()) {
            JsonObject spec = PARTS.getAsJsonObject(id);
            assertFalse(spec.get("source").getAsString().isBlank(), id);
            assertFalse(REGISTRY.synthesisPolicy().allowsItem(id), id);
            assertEquals(1, REGISTRY.profile(id).orElseThrow().itemCount(), id);
            if (spec.has("base")) {
                String base = spec.get("base").getAsString();
                assertTrue(PARTS.has(base), id);
                var upgraded = new TreeMap<>(full(base));
                upgraded.merge(GOLD, 500L, Long::sum);
                upgraded.merge(NETHERIUM, 1_000L, Long::sum);
                assertEquals(upgraded, full(id), id);
                spec = PARTS.getAsJsonObject(base);
                upgrades++;
            }
            JsonObject data = document(id);
            var original = ChemistryDocuments.materialProfile(data, mod -> false).matter();
            for (Set<String> mods : Set.of(Set.of("apotheosis"), Set.of("mekanism"), Set.of("apotheosis", "mekanism"))) {
                var expected = new TreeMap<>(original);
                if (spec.has("sticks") && mods.contains("mekanism")) {
                    long discount = spec.get("sticks").getAsBigDecimal().multiply(java.math.BigDecimal.valueOf(80)).longValueExact();
                    expected.merge(WOOD, -discount, Long::sum);
                }
                if (spec.has("cap_with_mod") && mods.contains("apotheosis")) {
                    SubstanceKey key = solid(spec.getAsJsonObject("cap_with_mod").get("substance").getAsString());
                    assertTrue(original.get(key) > 4_000L, id);
                    expected.put(key, 4_000L);
                }
                var loaded = ChemistryDocuments.materialProfile(data, mods::contains);
                assertEquals(expected, loaded.matter(), id + " " + mods);
                assertEquals(original, loaded.synthesisMatter(), id);
                if (mods.size() == 2) assertEquals(expected, full(id), id);
            }
        }
        assertEquals(66, upgrades);
    }

    @Test
    void handlesFollowTheirRecipeIncludingMetalHandlesAndHalfOfAHook() {
        assertEquals(Map.of(IRON, 2_000L, WOOD, 20L), full("minecraft:iron_sword"));
        assertEquals(Map.of(IRON, 3_000L, WOOD, 40L), full("minecraft:iron_pickaxe"));
        assertEquals(Map.of(GOLD, 3_000L, WOOD, 40L), full("minecraft:golden_axe"));
        assertEquals(Map.of(WOOD, 340L), full("minecraft:wooden_pickaxe"));
        assertEquals(Map.of(IRON, 5_000L), full("mekanismtools:steel_pickaxe"));
        assertEquals(Map.of(solid("copper"), 1_000L, PROTEIN, 250L, WOOD, 20L), full("minecraft:brush"));
        assertEquals(Map.of(IRON, 1_000L, WOOD, 600L), full("minecraft:shield"));
        assertEquals(Map.of(WOOD, 60L, PROTEIN, 750L), full("minecraft:bow"));
        assertEquals(Map.of(WOOD, 60L, PROTEIN, 500L), full("minecraft:fishing_rod"));
        assertEquals(Map.of(IRON, 1_500L, PROTEIN, 500L, WOOD, 120L), full("minecraft:crossbow"));
        assertEquals(Map.of(IRON, 1_500L, PROTEIN, 500L, WOOD, 400L),
                ChemistryDocuments.materialProfile(document("minecraft:crossbow"), mod -> false).matter());
    }

    @Test
    void diamondAndNetheriteKeepTheCoreIncludingTheCheaperArmorUpgradePath() {
        Map.of("sword", 2, "axe", 3, "pickaxe", 3, "hoe", 2, "shovel", 1, "spear", 1)
                .forEach((name, pieces) -> {
                    long handle = name.equals("sword") ? 20L : 40L;
                    assertEquals(Map.of(DIAMOND, 1_000L * pieces, WOOD, handle), full("minecraft:diamond_" + name));
                    assertEquals(Map.of(DIAMOND, 1_000L * pieces, WOOD, handle, GOLD, 500L, NETHERIUM, 1_000L),
                            full("minecraft:netherite_" + name));
                });
        Map.of("helmet", 5, "chestplate", 8, "leggings", 7, "boots", 4).forEach((name, pieces) -> {
            assertEquals(Map.of(DIAMOND, 4_000L), full("minecraft:diamond_" + name));
            assertEquals(Map.of(DIAMOND, 4_000L, GOLD, 500L, NETHERIUM, 1_000L), full("minecraft:netherite_" + name));
            assertEquals(Map.of(DIAMOND, 1_000L * pieces, GOLD, 500L, NETHERIUM, 1_000L),
                    ChemistryDocuments.materialProfile(document("minecraft:netherite_" + name), mod -> false).matter());
            assertEquals(Map.of(solid("copper"), 1_000L * pieces), full("minecraft:copper_" + name));
        });
        assertEquals(Map.of(DIAMOND, 2_000L, WOOD, 60L), full("mysticalagriculture:diamond_scythe"));
        assertEquals(Map.of(DIAMOND, 3_000L, GOLD, 2_500L, NETHERIUM, 1_000L), full("paladins:netherite_holy_staff"));
    }

    @Test
    void equipmentCanCarryLiquidAndGasWithoutConvertingThemToSolids() {
        var water = SubstanceKey.of("rematter:water", Phase.LIQUID);
        var nitrogen = SubstanceKey.of("rematter:nitrogen", Phase.GAS);
        assertEquals(Map.of(water, 500L, solid("cinderium"), 500L, IRON, 4_000L, GOLD, 3_500L, NETHERIUM, 1_000L),
                full("paladins:netherite_crusader_armor_chest"));
        assertEquals(Map.of(nitrogen, 500L, solid("sulfur"), 500L, solid("carbon"), 500L,
                        GOLD, 1_500L, NETHERIUM, 1_000L),
                full("wizards:wand_netherite_fire"));
        assertEquals(250L, full("wizards:wand_frost").get(solid("water")).longValue());
    }

    @Test
    void wearScalesTheEntireAssemblyOnceAndKeepsAnyPositiveRemainders() {
        var pick = full("minecraft:netherite_pickaxe");
        assertEquals(Map.of(DIAMOND, 1_500L, WOOD, 20L, GOLD, 250L, NETHERIUM, 500L),
                ToolSalvage.scaleMatter(pick, 50, 100).orElseThrow());
        assertEquals(Map.of(DIAMOND, 1L), ToolSalvage.scaleMatter(pick, 2_030, 2_031).orElseThrow());
        assertTrue(ToolSalvage.scaleMatter(pick, 2_031, 2_031).isEmpty());
        for (String id : PARTS.keySet()) {
            var matter = full(id);
            var expected = new TreeMap<SubstanceKey, Long>();
            matter.forEach((key, amount) -> {
                long scaled = amount * 44 / 101;
                if (scaled > 0) expected.put(key, scaled);
            });
            assertEquals(expected, ToolSalvage.scaleMatter(matter, 57, 101).orElseThrow(), id);
        }
    }
}
