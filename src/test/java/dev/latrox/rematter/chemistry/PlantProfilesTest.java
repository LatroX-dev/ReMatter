package dev.latrox.rematter.chemistry;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlantProfilesTest {
    private static final SubstanceKey FIBER = SubstanceKey.of("rematter:cellulose", Phase.SOLID);
    private static final SubstanceKey PIGMENT = SubstanceKey.of("rematter:pigment", Phase.SOLID);
    private static final SubstanceKey STARCH = SubstanceKey.of("rematter:starch", Phase.SOLID);
    private final ChemistryRegistry registry = ShippedChemistry.standalone();

    private void checkRecipe(String id, Map<SubstanceKey, Long> recovery, Map<SubstanceKey, Long> cost) {
        MaterialProfile profile = registry.profile(id).orElseThrow();
        assertEquals(1, profile.itemCount(), id);
        assertEquals(recovery, profile.matter(), id);
        assertEquals(cost, profile.synthesisMatter(), id);
        assertTrue(registry.synthesisPolicy().allowsItem(id), id);
        assertTrue(registry.synthesisPolicy().allowsMachine(id, "material_synthesizer"), id);
    }

    @Test
    void flowersRecoverOneDyeShareEvenWhenThePlantCanYieldMoreDyes() {
        var recovery = Map.of(FIBER, 200L, PIGMENT, 400L);
        for (String id : List.of("biomesoplenty:lavender", "regions_unexplored:aster", "regions_unexplored:blue_snowbelle")) {
            checkRecipe(id, recovery, Map.of(FIBER, 200L, PIGMENT, 2_400L));
        }
        checkRecipe("biomesoplenty:tall_lavender", recovery, Map.of(FIBER, 400L, PIGMENT, 4_800L));
    }

    @Test
    void plantCostsAccountForDropsAndProcessingIntoSeeds() {
        checkRecipe("biomesoplenty:fir_leaves", Map.of(FIBER, 200L), Map.of(FIBER, 800L));
        checkRecipe("biomesoplenty:fir_sapling", Map.of(FIBER, 400L), Map.of(FIBER, 400L));
        checkRecipe("croptopia:rice", Map.of(STARCH, 100L), Map.of(STARCH, 200L));
        checkRecipe("croptopia:tea_seed", Map.of(STARCH, 100L), Map.of(STARCH, 200L));
    }

    @Test
    void recoveryOfSpecialPlantsAndProfitableFoodChainsNeverGrantsProduction() {
        for (String id : List.of("minecraft:golden_dandelion", "productivefarming:amaryllis",
                "oritech:soul_flowers", "thaumaturge:cinderpearl", "croptopia:barley", "croptopia:corn",
                "croptopia:oat", "croptopia:onion", "croptopia:onion_seed", "productivefarming:honeydew_melon",
                "botania:endoflame", "growable_ores:diamond_cane")) {
            assertTrue(registry.profile(id).isPresent(), id);
            assertFalse(registry.synthesisPolicy().allowsItem(id), id);
        }
        for (String id : List.of("botania:hydroangeas", "botania:orechid", "mysticalagriculture:diamond_seeds")) {
            assertTrue(registry.profile(id).isEmpty(), id);
            assertFalse(registry.synthesisPolicy().allowsItem(id), id);
        }
    }

    @Test
    void missingPlantModLeavesNeitherRecoveryNorSynthesisEntries() {
        var without = ShippedChemistry.load(mod -> !mod.equals("biomesoplenty"), ShippedChemistry.MAIN_RESOURCES);
        assertTrue(without.profile("biomesoplenty:lavender").isEmpty());
        assertFalse(without.synthesisPolicy().allowsItem("biomesoplenty:lavender"));
        assertTrue(without.synthesisPolicy().allowsItem("regions_unexplored:aster"));
    }
}
