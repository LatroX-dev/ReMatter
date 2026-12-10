package dev.latrox.rematter.chemistry;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/** Alloy profiles recover whole native batches without rounding and never undercut a native route through synthesis. */
class AlloyBatchTest {
    private static final SubstanceKey TIN = SubstanceKey.of("rematter:tin", Phase.SOLID);
    private static final SubstanceKey NICKEL = SubstanceKey.of("rematter:nickel", Phase.SOLID);
    private static final SubstanceKey NETHERIUM = SubstanceKey.of("rematter:netherium", Phase.SOLID);
    private static final ChemistryRegistry REGISTRY = ShippedChemistry.standalone();

    @Test
    void fourBronzeRecoverTheCheaperNativeBatchExactlyAndSinglePiecesAreNotRounded() {
        MaterialProfile ingot = profile("resourceunified:bronze_ingot");
        assertEquals(Map.of(BuiltinChemistry.COPPER, 3_000L, TIN, 125L), ChemistryFixtures.matterFor(ingot, 4));
        assertThrows(IllegalArgumentException.class, () -> ChemistryFixtures.matterFor(ingot, 1));
        assertEquals(ChemistryFixtures.matterFor(ingot, 36), ChemistryFixtures.matterFor(profile("resourceunified:bronze_block"), 4));
        assertEquals(ChemistryFixtures.matterFor(ingot, 4), ChemistryFixtures.matterFor(profile("resourceunified:bronze_nugget"), 36));
        assertTrue(REGISTRY.synthesisPolicy().allowsItem(ingot.itemId()));
        assertEquals(ingot.matter(), profile("alltheores:bronze_ingot").matter());
        assertEquals(ingot.itemId(), REGISTRY.synthesisPolicy().canonicalTarget("alltheores:bronze_ingot"));
    }

    @Test
    void invarAndFinishedNetheriteRequireWorstCaseSynthesisCostWhileKeepingDustsLocked() {
        MaterialProfile invar = profile("resourceunified:invar_ingot");
        assertEquals(Map.of(BuiltinChemistry.IRON, 1_500L, NICKEL, 1_000L), ChemistryFixtures.matterFor(invar, 3));
        assertEquals(Map.of(BuiltinChemistry.IRON, 2_000L, NICKEL, 1_500L), invar.synthesisMatter());
        assertEquals(ChemistryFixtures.matterFor(invar, 9), profile("resourceunified:invar_block").matter());
        assertEquals(Map.of(BuiltinChemistry.IRON, 6_000L, NICKEL, 4_500L), profile("resourceunified:invar_block").synthesisMatter());
        assertEquals(invar.matter(), profile("alltheores:invar_ingot").matter());
        assertEquals(invar.synthesisMatter(), profile("alltheores:invar_ingot").synthesisMatter());
        // Oritech alloys one iron and one nickel into two invar.
        assertTrue(ChemistryFixtures.matterFor(invar, 6).get(BuiltinChemistry.IRON) <= 3_000L);
        // Two iron and one nickel yield three invar elsewhere.
        assertTrue(ChemistryFixtures.matterFor(invar, 3).get(NICKEL) <= 1_000L);

        MaterialProfile netherite = profile("minecraft:netherite_ingot");
        assertEquals(Map.of(BuiltinChemistry.GOLD, 500L, NETHERIUM, 1_000L), netherite.matter());
        assertEquals(Map.of(BuiltinChemistry.GOLD, 4_000L, NETHERIUM, 4_000L), netherite.synthesisMatter());
        assertEquals(ChemistryFixtures.matterFor(netherite, 9), profile("minecraft:netherite_block").matter());
        assertEquals(Map.of(BuiltinChemistry.GOLD, 36_000L, NETHERIUM, 36_000L), profile("minecraft:netherite_block").synthesisMatter());

        assertTrue(REGISTRY.synthesisPolicy().allowsItem("resourceunified:invar_ingot"));
        assertTrue(REGISTRY.synthesisPolicy().allowsItem("resourceunified:invar_block"));
        assertEquals("resourceunified:invar_ingot", REGISTRY.synthesisPolicy().canonicalTarget("alltheores:invar_ingot"));
        assertEquals("resourceunified:invar_block", REGISTRY.synthesisPolicy().canonicalTarget("alltheores:invar_block"));
        assertTrue(REGISTRY.synthesisPolicy().allowsItem("minecraft:netherite_ingot"));
        assertTrue(REGISTRY.synthesisPolicy().allowsItem("minecraft:netherite_block"));
        for (String item : List.of("ftbic:invar_dust", "alltheores:invar_dust", "resourceunified:invar_dust",
                "mekanism:dust_netherite", "occultism:netherite_dust", "resourceunified:netherite_dust", "rematter:netherite_powder")) {
            assertFalse(REGISTRY.synthesisPolicy().category(item).isPresent(), item);
        }

        // Conservation guard: synthesisMatter must always cover recovered matter.
        assertThrows(IllegalArgumentException.class, () -> new MaterialProfile(
                "example:cheating_ingot", 1,
                Map.of(BuiltinChemistry.GOLD, 1_000L, NETHERIUM, 1_000L),
                Map.of(BuiltinChemistry.GOLD, 500L, NETHERIUM, 1_000L),
                1_000L, 2_000L, 20));
    }

    @Test
    void oneGoldAndOneScrapAlwaysCoverARecoveredNetheriteIngot() {
        Map<SubstanceKey, Long> oritechInputs = new TreeMap<>(profile("minecraft:gold_ingot").matter());
        profile("minecraft:netherite_scrap").matter().forEach((key, amount) -> oritechInputs.merge(key, amount, Math::addExact));
        profile("minecraft:netherite_ingot").matter().forEach((key, amount) ->
                assertTrue(amount <= oritechInputs.getOrDefault(key, 0L), "Netherite recovery creates " + key));
    }

    @Test
    void gooAlloysRecoverAtMostOneTwentiethOfTheirInputBlockPerIngot() {
        assertEquals(profile("minecraft:gold_block").matter(), ChemistryFixtures.matterFor(profile("justdirethings:blazegold_ingot"), 20));
        assertEquals(profile("minecraft:iron_block").matter(), ChemistryFixtures.matterFor(profile("justdirethings:ferricore_ingot"), 20));
        assertEquals(profile("minecraft:netherite_block").matter(), ChemistryFixtures.matterFor(profile("justdirethings:eclipsealloy_ingot"), 20));
        for (String alloy : List.of("blazegold", "ferricore", "eclipsealloy")) {
            assertEquals(ChemistryFixtures.matterFor(profile("justdirethings:" + alloy + "_ingot"), 5), profile("justdirethings:raw_" + alloy).matter());
        }
    }

    private static MaterialProfile profile(String item) {
        return REGISTRY.profile(item).orElseThrow(() -> new AssertionError("Missing profile " + item));
    }
}
