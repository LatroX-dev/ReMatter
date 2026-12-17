package dev.latrox.rematter.chemistry;

import com.google.gson.JsonParser;
import dev.latrox.rematter.chemistry.RecoveryGuide.Example;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RecoveryGuideTest {
    private final ChemistryRegistry registry = ShippedChemistry.standalone();

    private Example example(String id) { return RecoveryGuide.forItem(registry, id).orElseThrow(); }

    @Test
    void timberUsesTheExactOriginalSpeciesAndTheFullMillingCost() throws Exception {
        var samples = JsonParser.parseString(Files.readString(Path.of("tools/data/timber_research_samples.json"))).getAsJsonObject();
        assertEquals(1337, samples.size());
        for (var entry : samples.entrySet()) {
            assertEquals(entry.getValue().getAsString(), example(entry.getKey()).targetId(), entry.getKey());
        }
        assertEquals(new Example("minecraft:oak_log", 12, 1), example("minecraft:oak_fence"));
        assertEquals(new Example("minecraft:spruce_log", 24, 1), example("minecraft:spruce_slab"));
        assertEquals(new Example("minecraft:bamboo_block", 12, 1), example("minecraft:bamboo_fence"));
        assertEquals(new Example("minecraft:crimson_stem", 12, 1), example("minecraft:crimson_fence"));
        assertEquals("minecraft:oak_log", example("forbidden_arcanus:edelwood_fence").targetId());
    }

    @Test
    void waySignsPreferTheOriginalAllowedSpeciesAndRetainTheFallback() {
        assertEquals(new Example("productivetrees:ipe_log", 24, 1),
                example("supplementaries:productivetrees/way_sign_ipe"));
        assertEquals("minecraft:dark_oak_log", example("supplementaries:way_sign_dark_oak").targetId());
        assertEquals("minecraft:warped_stem", example("supplementaries:way_sign_warped").targetId());
        assertEquals("minecraft:bamboo_block", example("supplementaries:way_sign_bamboo").targetId());
        assertFalse(registry.synthesisPolicy().allowsItem("botania:dreamwood_log"));
        assertEquals("minecraft:oak_log", example("supplementaries:botania/way_sign_dreamwood").targetId());
    }

    @Test
    void onlyApprovedBasicFormsAppearAndNothingIsUnlocked() {
        assertEquals(new Example("minecraft:stone", 1, 1), example("minecraft:stone_bricks"));
        assertEquals(new Example("minecraft:andesite", 2, 1), example("rechiseled:andesite_brick_pattern_slab_connecting"));
        assertEquals(new Example("minecraft:copper_ingot", 8, 9), example("minecraft:waxed_oxidized_cut_copper_slab"));
        assertTrue(RecoveryGuide.forItem(registry, "minecraft:oak_log").isEmpty());
        assertTrue(RecoveryGuide.forItem(registry, "minecraft:unknown").isEmpty());
        assertEquals(new Example("ae2:certus_quartz_crystal", 1, 1, "rematter:recover_charged_certus_quartz", 1),
                example("ae2:charged_certus_quartz_crystal"));
        assertEquals(new Example("minecraft:amethyst_shard", 2, 1, "rematter:recover_life_essence", 1),
                example("botania:life_essence"));
        assertEquals(new Example("mysticalagriculture:imperium_essence", 2, 8, "rematter:recover_supremium_essence", 2),
                example("mysticalagriculture:supremium_essence").repeat(2));
        assertEquals(new Example("minecraft:iron_ingot", 1, 2), example("minecraft:iron_sword"));
        assertFalse(registry.synthesisPolicy().allowsItem("minecraft:iron_sword"));
        assertFalse(registry.synthesisPolicy().allowsItem("minecraft:oak_fence"));
        assertFalse(registry.synthesisPolicy().allowsItem("minecraft:oak_planks"));
    }

    @Test
    void everyExamplePaysEveryIngredientWithWholeBatchesAndNoRoundingGain() {
        int examples = 0;
        for (var in : registry.profiles()) {
            var match = RecoveryGuide.forItem(registry, in.itemId());
            if (registry.synthesisPolicy().allowsItem(in.itemId())) {
                assertTrue(match.isEmpty());
                continue;
            }
            assertTrue(match.isPresent(), in.itemId());
            examples++;
            var result = match.get();
            assertTrue(registry.synthesisPolicy().allowsItem(result.targetId()));
            var out = registry.profile(result.targetId()).orElseThrow();
            assertEquals(0, result.inputs() % in.itemCount());
            assertEquals(0, result.outputs() % out.itemCount());
            long paid = result.inputs() / in.itemCount();
            long made = result.outputs() / out.itemCount();
            assertTrue(paid > 0 && made > 0);
            if (!result.processId().isEmpty()) {
                var recipe = result.process(registry).orElseThrow();
                assertTrue(recipe.minField() > 0 && recipe.requiresKnownOutputs());
                if (recipe.type() == ProcessType.TRANSMUTATION) {
                    assertEquals("rematter:primal_matrix_core", recipe.catalyst());
                }
                long cycles = result.cycles();
                assertTrue(cycles > 0);
                boolean limited = false;
                for (var cost : recipe.inputs().entrySet()) {
                    long available = paid * in.matter().get(cost.getKey());
                    assertTrue(available >= cost.getValue() * cycles);
                    limited |= available < cost.getValue() * (cycles + 1);
                }
                assertTrue(limited);
                for (var cost : out.synthesisMatter().entrySet()) {
                    assertTrue(recipe.outputs().get(cost.getKey()) * cycles >= cost.getValue() * made);
                }
                continue;
            }
            assertEquals(0, result.cycles());
            boolean minimum = false, maximum = false;
            for (var cost : out.synthesisMatter().entrySet()) {
                long available = in.matter().get(cost.getKey());
                assertTrue(paid * available >= cost.getValue() * made);
                minimum |= (paid - 1) * available < cost.getValue();
                maximum |= paid * available < cost.getValue() * (made + 1);
            }
            assertTrue(minimum && maximum, in.itemId());
        }
        assertTrue(examples > 10000);
    }

    @Test
    void repeatingARecoveryExampleCountsCompleteLotsAndRejectsOverflow() {
        var fence = example("minecraft:oak_fence");
        assertEquals(new Example("minecraft:oak_log", 24, 2), fence.repeat(2));
        assertEquals(new Example("minecraft:copper_ingot", 16, 18),
                example("minecraft:waxed_oxidized_cut_copper_slab").repeat(2));
        assertThrows(IllegalArgumentException.class, () -> fence.repeat(0));
        assertThrows(ArithmeticException.class, () -> new Example("test:ingot", Long.MAX_VALUE, 1).repeat(2));
        assertThrows(ArithmeticException.class, () -> new Example("test:ingot", 1, Long.MAX_VALUE).repeat(2));
    }

    @Test
    void changingTheCatalogueCannotReuseOldExamplesOrOverflowCounts() {
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var source = new MaterialProfile("test:scrap", 2, Map.of(iron, 1L), 1, 1, 1);
        var builder = ChemistryRegistry.builder().addSubstance(registry.definition(iron.id()).orElseThrow())
                .addProfile(source).addProfile(new MaterialProfile("test:ingot", 3, Map.of(iron, 2L), 1, 1, 1));
        assertTrue(RecoveryGuide.forItem(builder.build(), source.itemId()).isEmpty());
        builder.allowSynthesis("test:ingot", SynthesisCategory.RAW_MATERIAL);
        assertEquals(new Example("test:ingot", 4, 3), RecoveryGuide.forItem(builder.build(), source.itemId()).orElseThrow());
        var huge = ChemistryRegistry.builder().addSubstance(registry.definition(iron.id()).orElseThrow())
                .addProfile(source).addProfile(new MaterialProfile("test:huge", Map.of(iron, Long.MAX_VALUE), 1, 1, 1))
                .allowSynthesis("test:huge", SynthesisCategory.RAW_MATERIAL).build();
        assertTrue(RecoveryGuide.forItem(huge, source.itemId()).isEmpty());
    }
}
