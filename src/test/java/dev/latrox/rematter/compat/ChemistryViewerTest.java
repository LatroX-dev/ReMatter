package dev.latrox.rematter.compat;

import dev.latrox.rematter.chemistry.ChemistryFixtures;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Composition;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceDefinition;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SubstanceKind;
import dev.latrox.rematter.content.MachineKind;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static dev.latrox.rematter.chemistry.BuiltinChemistry.*;
import static org.junit.jupiter.api.Assertions.*;

class ChemistryViewerTest {
    private static List<ChemistryViewer.Entry> entries(ChemistryRegistry registry) {
        return ChemistryViewer.entries(registry, id -> !id.getPath().startsWith("missing"), id -> true);
    }

    private static ChemistryViewer.Entry process(List<ChemistryViewer.Entry> entries, String path) {
        return entries.stream().filter(entry -> entry.id().getPath().equals("/" + entry.category().id() + "/process/rematter/" + path))
                .findFirst().orElseThrow();
    }

    @Test void everyProcessIsShownUnderItsOwnProcessTypeAndRunsWhereItRunsToday() {
        var registry = BuiltinChemistry.create();
        var entries = entries(registry);
        assertEquals(ChemistryViewer.Category.ELECTROLYSIS, process(entries, "water_electrolysis").category());
        assertEquals(ChemistryViewer.Category.PHASE_CHANGE, process(entries, "water_evaporation").category());
        assertEquals(ChemistryViewer.Category.SEPARATION, process(entries, "mineral_separation").category());
        for (var recipe : registry.processes()) {
            var shown = process(entries, recipe.id().path());
            assertEquals(recipe.type().name(), shown.category().name());
        }
        assertEquals(List.of(MachineKind.REACTOR, MachineKind.INDUSTRIAL_REACTOR), ChemistryViewer.Category.ELECTROLYSIS.machines());
        for (var type : Set.of(ProcessType.REACTION, ProcessType.SEPARATION, ProcessType.PHASE_CHANGE, ProcessType.CRYSTALLIZATION)) {
            assertEquals(dev.latrox.rematter.content.MachineRouting.machines(type), ChemistryViewer.Category.valueOf(type.name()).machines());
        }
    }

    @Test void environmentNotesUseTheShippedDimensionSkyAndProbeConditions() {
        var registry = ShippedChemistry.standalone();
        var entries = entries(registry);
        for (var source : registry.environmentSources()) {
            var category = source.deepExtraction() ? ChemistryViewer.Category.DEEP_EXTRACTION : ChemistryViewer.Category.AIR_SEPARATION;
            var id = ChemistryViewer.recipeId(category, "source", Identifier.parse(source.id().toString()));
            var entry = entries.stream().filter(recipe -> recipe.id().equals(id)).findFirst().orElseThrow();
            var notes = entry.notes().stream().map(net.minecraft.network.chat.Component::getContents)
                    .filter(net.minecraft.network.chat.contents.TranslatableContents.class::isInstance)
                    .map(net.minecraft.network.chat.contents.TranslatableContents.class::cast).toList();
            var dimensions = notes.stream().filter(n -> n.getKey().equals("gui.rematter.viewer.source_dimensions"))
                    .findFirst().orElseThrow();
            var expected = net.minecraft.network.chat.ComponentUtils.formatList(source.dimensions().stream().sorted().toList(),
                    dimension -> {
                        var dimId = Identifier.parse(dimension);
                        return dimId.getNamespace().equals("minecraft")
                                && Set.of("overworld", "the_nether", "the_end").contains(dimId.getPath())
                                ? net.minecraft.network.chat.Component.translatable(dimId.toLanguageKey("gui.rematter.viewer.dimension"))
                                : net.minecraft.network.chat.Component.translatableWithFallback(dimId.toLanguageKey("dimension"), dimension);
                    });
            assertEquals(expected, dimensions.getArgs()[0], source.id().toString());
            if (source.deepExtraction()) {
                assertTrue(entry.notes().contains(dev.latrox.rematter.client.SubstanceNames.probeRequirement(source.probeBelow())));
            }
            assertEquals(!source.deepExtraction() && source.requiresOpenAir(),
                    notes.stream().anyMatch(n -> n.getKey().equals("gui.rematter.viewer.source_open_sky")));
            assertEquals(!source.deepExtraction() && !source.requiresOpenAir(),
                    notes.stream().anyMatch(n -> n.getKey().equals("gui.rematter.viewer.source_no_sky")));
        }
    }

    @Test void recipeIdsAreStableUniqueAndSynthetic() {
        var first = entries(ShippedChemistry.standalone());
        var second = entries(ShippedChemistry.load(ShippedChemistry.MAIN_RESOURCES));
        assertEquals(first.stream().map(ChemistryViewer.Entry::id).toList(), second.stream().map(ChemistryViewer.Entry::id).toList());
        var unique = new HashSet<Identifier>();
        for (var entry : first) {
            assertTrue(unique.add(entry.id()), entry.id().toString());
            assertEquals("rematter", entry.id().getNamespace());
            assertTrue(entry.id().getPath().startsWith("/" + entry.category().id() + "/"), entry.id().toString());
        }
        assertEquals(Identifier.parse("rematter:/decomposition/item/minecraft/raw_copper"), ChemistryViewer.recipeId(
                ChemistryViewer.Category.DECOMPOSITION, "item", Identifier.parse("minecraft:raw_copper")));
        assertEquals(Identifier.parse("rematter:/synthesis/fluid/minecraft/water"), ChemistryViewer.recipeId(
                ChemistryViewer.Category.SYNTHESIS, "fluid", Identifier.parse("minecraft:water")));
    }

    @Test void onlyMatterThatAShownRecipeReachesIsListed() {
        var orphan = SubstanceKey.of("example:orphanite", Phase.SOLID);
        var modOnly = SubstanceKey.of("example:missing_essence", Phase.SOLID);
        var registry = ChemistryFixtures.copyOf(ShippedChemistry.standalone())
                .addSubstance(element(orphan.id()))
                .addSubstance(element(modOnly.id()))
                .addProfile(new MaterialProfile("example:missing_block", Map.of(modOnly, 9_000L), 1_000, 2_000, 20))
                .build();
        var entries = entries(registry);
        var listed = ChemistryViewer.substances(entries);
        assertFalse(listed.contains(orphan));
        assertFalse(listed.contains(modOnly));
        assertTrue(entries.stream().noneMatch(entry -> entry.id().getPath().contains("missing_block")));
        assertTrue(listed.containsAll(List.of(WATER, HYDROGEN, OXYGEN, COPPER)));
        assertEquals(listed.stream().sorted().distinct().toList(), listed);
        for (var key : listed) assertTrue(registry.isKnown(key), key.toString());
    }

    @Test void decompositionExplainsWhetherSynthesisIsAllowedAndKeepsTheExactBatch() {
        var registry = ShippedChemistry.standalone();
        var entries = entries(registry);
        var rawCopper = entries.stream()
                .filter(entry -> entry.category() == ChemistryViewer.Category.DECOMPOSITION
                        && entry.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("minecraft:raw_copper"))))
                .findFirst().orElseThrow();
        assertEquals(ChemistryViewer.Category.DECOMPOSITION, rawCopper.category());
        assertTrue(rawCopper.consumed().isPresent() && rawCopper.produced().isEmpty() && rawCopper.inputs().isEmpty());
        assertFalse(rawCopper.outputs().isEmpty());
        assertFalse(rawCopper.synthesisAllowed());
        assertTrue(rawCopper.researchTargets().isEmpty());
        assertTrue(entries.stream().noneMatch(entry -> entry.id().getPath().equals("/synthesis/item/minecraft/raw_copper")));
        assertTrue(entries.stream().filter(entry -> entry.category() == ChemistryViewer.Category.SYNTHESIS)
                .allMatch(entry -> entry.synthesisAllowed() && entry.produced().isPresent() && entry.outputs().isEmpty()));
    }

    @Test void decompositionUnificationCollapsesIdenticalVariantsWhileIndexingEveryModItem() {
        var registry = ShippedChemistry.standalone();
        var unified = entries(registry);
        var ununified = ChemistryViewer.entries(registry, id -> !id.getPath().startsWith("missing"), id -> true,
                false, dev.latrox.rematter.chemistry.SynthesisConfig.DEFAULT_MOD_PRIORITY);

        long unifiedDecompItems = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION && e.consumed().filter(r -> !r.fluid()).isPresent())
                .count();
        long ununifiedDecompItems = ununified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION && e.consumed().filter(r -> !r.fluid()).isPresent())
                .count();
        assertTrue(unifiedDecompItems < ununifiedDecompItems / 2,
                "Expected unified Decomposer view to collapse >50% of duplicate entries: " + unifiedDecompItems + " vs " + ununifiedDecompItems);

        // Every registered item profile appears in exactly one Decomposer entry (nothing lost from U-uses lookup).
        var covered = new HashSet<String>();
        for (var entry : unified) {
            if (entry.category() != ChemistryViewer.Category.DECOMPOSITION) continue;
            for (var choice : entry.consumedChoices()) {
                if (!choice.fluid()) assertTrue(covered.add(choice.id().toString()), "Duplicate item across Decomposer entries: " + choice.id());
            }
        }
        long expectedItems = registry.profiles().stream().filter(p -> !Identifier.parse(p.itemId()).getPath().startsWith("missing")).count();
        assertEquals(expectedItems, covered.size(), "Every registered item must remain indexed for viewer Uses");

        // Copper ingot + all copper dusts share one synthesizable Decomposer entry ordered by priority;
        // copper ores + raw copper + copper plates stay in a separate decomposition-only entry.
        var copperSynthDecomp = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION
                        && e.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("mekanism:dust_copper"))))
                .findFirst().orElseThrow();
        assertTrue(copperSynthDecomp.synthesisAllowed());
        assertEquals(Identifier.parse("minecraft:copper_ingot"), copperSynthDecomp.consumed().orElseThrow().id());
        var synthIds = copperSynthDecomp.consumedChoices().stream().map(r -> r.id().toString()).toList();
        assertTrue(synthIds.containsAll(List.of("minecraft:copper_ingot", "alltheores:copper_dust", "mekanism:dust_copper", "rematter:copper_dust")));
        assertFalse(synthIds.contains("minecraft:copper_ore"));
        assertTrue(copperSynthDecomp.researchTargets().stream().allMatch(registry.synthesisPolicy()::allowsItem),
                "Research targets must contain only active canonical synthesis IDs: " + copperSynthDecomp.researchTargets());

        var copperRecoveryDecomp = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION
                        && e.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("minecraft:copper_ore"))))
                .findFirst().orElseThrow();
        assertFalse(copperRecoveryDecomp.synthesisAllowed());
        assertTrue(copperRecoveryDecomp.oreProcessingEligible());
        var recoveryIds = copperRecoveryDecomp.consumedChoices().stream().map(r -> r.id().toString()).toList();
        assertTrue(recoveryIds.containsAll(List.of("minecraft:copper_ore", "minecraft:raw_copper")));
        assertFalse(recoveryIds.contains("alltheores:copper_plate"));
        assertFalse(recoveryIds.contains("minecraft:copper_ingot"));

        var copperPlateDecomp = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION
                        && e.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("alltheores:copper_plate"))))
                .findFirst().orElseThrow();
        assertFalse(copperPlateDecomp.synthesisAllowed());
        assertFalse(copperPlateDecomp.oreProcessingEligible());

        var deepslateRedstone = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION
                        && e.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("minecraft:deepslate_redstone_ore"))))
                .findFirst().orElseThrow();
        assertTrue(deepslateRedstone.oreProcessingEligible());
        assertFalse(deepslateRedstone.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("mekanism:enriched_redstone"))));

        var enrichedRedstone = unified.stream()
                .filter(e -> e.category() == ChemistryViewer.Category.DECOMPOSITION
                        && e.consumedChoices().stream().anyMatch(r -> r.id().equals(Identifier.parse("mekanism:enriched_redstone"))))
                .findFirst().orElseThrow();
        assertFalse(enrichedRedstone.oreProcessingEligible());
    }

    private static SubstanceDefinition element(SubstanceId id) {
        return new SubstanceDefinition(id, "substance." + id.namespace() + "." + id.path(), "", SubstanceKind.ELEMENT,
                new Composition(Map.of(id, 1L)), Set.of(Phase.SOLID));
    }
}
