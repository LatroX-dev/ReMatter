package dev.latrox.rematter.chemistry;

import dev.latrox.rematter.network.CatalogWireCodec;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MineralProfilesTest {
    private final ChemistryRegistry registry = ShippedChemistry.standalone();

    private MaterialProfile profile(String id) {
        return registry.profile(id).orElseThrow(() -> new AssertionError(id));
    }

    private void recoveryOnly(String id, int count, String source) {
        var cut = profile(id);
        var original = profile(source);
        assertEquals(count, cut.itemCount(), id);
        assertEquals(original.matter(), cut.matter(), id);
        assertEquals(original.decompositionEnergy(), cut.decompositionEnergy(), id);
        assertEquals(original.ticks(), cut.ticks(), id);
        assertFalse(registry.synthesisPolicy().allowsItem(id), id);
    }

    @Test
    void cutsAndPanesNeedWholeBatchesEvenWhenTheirSourceCanBeSynthesized() {
        recoveryOnly("minecraft:stone_stairs", 1, "minecraft:stone");
        recoveryOnly("minecraft:stone_slab", 2, "minecraft:stone");
        recoveryOnly("minecraft:cut_copper", 4, "minecraft:copper_block");
        recoveryOnly("minecraft:waxed_oxidized_cut_copper_slab", 8, "minecraft:copper_block");
        recoveryOnly("rechiseled:andesite_brick_pattern_slab_connecting", 2, "minecraft:andesite");
        recoveryOnly("rechiseled:andesite_brick_pattern_stairs", 1, "minecraft:andesite");
        recoveryOnly("botania:blaze_quartz_stairs", 1, "botania:blaze_quartz");
        recoveryOnly("glassential:glass_slab", 2, "minecraft:glass");
        recoveryOnly("connectedglass:clear_glass_red_pane", 8, "minecraft:glass_pane");
        recoveryOnly("connectedglass:tinted_borderless_glass_black", 2, "minecraft:tinted_glass");
        recoveryOnly("yungscavebiomes:cut_ancient_sandstone_slab", 2, "minecraft:sandstone");
    }

    @Test
    void exactNaturalSamplesDoNotUnlockProcessedOrProgressionSensitiveVariants() {
        Map.of("regions_unexplored:peat_grass_block", "minecraft:grass_block",
                "regions_unexplored:peat_mud", "minecraft:mud",
                "yungscavebiomes:ancient_sand", "minecraft:sand",
                "aquaculture:bluegill", "minecraft:cod",
                "biomesoplenty:mossy_black_sand", "biomesoplenty:black_sand",
                "bakeries:raw_salt_block", "resourceunified:salt_block").forEach((id, base) -> {
            assertEquals(profile(base).matter(), profile(id).matter(), id);
            assertEquals(profile(base).synthesisMatter(), profile(id).synthesisMatter(), id);
            assertTrue(registry.synthesisPolicy().allowsMachine(id, "material_synthesizer"), id);
        });
        recoveryOnly("regions_unexplored:argillite_grass_block", 1, "regions_unexplored:argillite");
        recoveryOnly("regions_unexplored:cobalt_nylium", 1, "minecraft:blackstone");
        recoveryOnly("biomesoplenty:algal_end_stone", 1, "minecraft:end_stone");
        assertTrue(registry.profile("yungscavebiomes:suspicious_ancient_sand").isEmpty());
        assertEquals(Map.of(SubstanceKey.of("rematter:iron", Phase.SOLID), 1000L,
                SubstanceKey.of("rematter:cellulose", Phase.SOLID), 20L), profile("rechiseled:chisel").matter());
        assertFalse(registry.synthesisPolicy().allowsItem("rechiseled:chisel"));
    }

    @Test
    void sieveCompatibilityChangesOnlyTheFiveSpecifiedOutputPermissions() {
        var noSieve = ShippedChemistry.load(id -> !id.equals("exdeorum"), ShippedChemistry.MAIN_RESOURCES);
        for (String id : List.of("minecraft:crimson_nylium", "minecraft:warped_nylium",
                "regions_unexplored:brimsprout_nylium", "regions_unexplored:glistering_nylium",
                "regions_unexplored:mycotoxic_nylium")) {
            assertEquals(registry.profile(id), noSieve.profile(id), id);
            assertEquals(profile("minecraft:netherrack").matter(), profile(id).matter(), id);
            assertTrue(noSieve.synthesisPolicy().allowsItem(id), id);
            assertFalse(registry.synthesisPolicy().allowsItem(id), id);
        }
        assertFalse(noSieve.synthesisPolicy().allowsItem("regions_unexplored:cobalt_nylium"));
        for (var catalogue : List.of(registry, noSieve)) {
            var fish = catalogue.profile("aquaculture:arapaima").orElseThrow();
            assertEquals(2, fish.itemCount());
            assertEquals(profile("minecraft:cod").matter(), fish.matter());
            assertFalse(catalogue.synthesisPolicy().allowsItem(fish.itemId()));
        }
        assertTrue(registry.profile("farmersdelight:cod_slice").isEmpty());
    }

    @Test
    void allDecorativeVariantsStayRecoveryOnlyAfterCatalogueTransfer() throws Exception {
        var received = CatalogWireCodec.decode(CatalogWireCodec.encode(registry));
        Map.of("rechiseled:", 4159, "connectedglass:", 119).forEach((prefix, size) -> {
            var profiles = received.profiles().stream().filter(p -> p.itemId().startsWith(prefix)).toList();
            assertEquals(size.intValue(), profiles.size());
            for (var entry : profiles) {
                String id = entry.itemId();
                assertEquals(profile(id), entry, id);
                assertFalse(received.synthesisPolicy().allowsItem(id), id);
            }
        });
    }

    @Test
    void missingIntegrationsLeaveVanillaBatchesAndNoForeignPermissions() {
        var without = ShippedChemistry.load(Set.of("minecraft", "rematter")::contains, ShippedChemistry.MAIN_RESOURCES);
        assertEquals(profile("minecraft:stone_slab"), without.profile("minecraft:stone_slab").orElseThrow());
        for (String id : List.of("yungscavebiomes:ancient_sand", "regions_unexplored:peat_grass_block",
                "rechiseled:andesite_brick_pattern", "connectedglass:clear_glass_red_pane")) {
            assertTrue(without.profile(id).isEmpty(), id);
            assertFalse(without.synthesisPolicy().allowsItem(id), id);
        }
    }
}
