package dev.latrox.rematter.research;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimberResearchTest {
    private static final ChemistryRegistry CHEMISTRY = ShippedChemistry.standalone();
    private static final ResearchContext OWNER = ResearchContext.personal(UUID.randomUUID());
    private static final ResearchCatalogue CATALOGUE = timberFamilies(CHEMISTRY);

    private static ResearchCatalogue timberFamilies(ChemistryRegistry chemistry) {
        var root = ShippedChemistry.MAIN_RESOURCES.resolve("data/rematter/rematter/material_research");
        return new ResearchCatalogue(List.of("cellulose", "bamboo", "timber_parts").stream()
                .map(id -> ResearchCatalogue.parse("rematter:" + id, ShippedChemistry.read(root.resolve(id + ".json")), chemistry))
                .flatMap(Optional::stream).toList());
    }

    private static ResearchService.RecipeKnowledge knowledge(ResearchLedger ledger) {
        return new ResearchService.RecipeKnowledge(CHEMISTRY, CATALOGUE, true, true,
                ledger.knownFamilies(OWNER), ledger.knownSubstances(OWNER, CATALOGUE));
    }

    @Test
    void everyListedPartTeachesAnApprovedTrunkWithoutBecomingAnOutput() {
        var samples = ShippedChemistry.read(Path.of("tools/data/timber_research_samples.json"));
        assertEquals(1_337, samples.size());
        assertEquals(168, samples.keySet().stream().filter(id -> id.endsWith("_fence")).count());
        assertEquals("minecraft:dark_oak_log", samples.get("minecraft:dark_oak_fence").getAsString());
        assertEquals("minecraft:warped_stem", samples.get("minecraft:warped_fence_gate").getAsString());
        assertEquals("minecraft:bamboo_block", samples.get("minecraft:bamboo_slab").getAsString());
        assertEquals("integrateddynamics:menril_log", samples.get("integrateddynamics:menril_planks_stairs").getAsString());
        for (var entry : samples.entrySet()) {
            String part = entry.getKey();
            String trunk = entry.getValue().getAsString();
            var family = CATALOGUE.forItem(part).orElseThrow();
            assertEquals(CATALOGUE.forItem(trunk).orElseThrow().id(), family.id(), part);
            assertEquals(trunk.equals("minecraft:bamboo_block") ? "rematter:bamboo" : "rematter:cellulose", family.id(), part);
            assertFalse(CHEMISTRY.synthesisPolicy().allowsItem(part), part);
            assertTrue(CHEMISTRY.synthesisPolicy().allowsItem(trunk), trunk);
        }
    }

    @Test
    void aFenceSampleUnlocksWoodButKeepsBambooAndSpecialWoodSeparate() {
        var ledger = new ResearchLedger();
        assertFalse(knowledge(ledger).allowsSynthesis("minecraft:oak_log"));
        ledger.learn(OWNER, CATALOGUE.forItem("minecraft:oak_fence").orElseThrow(), LearningPath.DECOMPOSITION, CATALOGUE);
        var known = knowledge(ledger);
        assertTrue(known.allowsSynthesis("minecraft:oak_log"));
        assertFalse(known.allowsSynthesis("minecraft:bamboo_block"));
        assertFalse(known.allowsSynthesis("minecraft:oak_fence"));
        assertFalse(known.allowsSynthesis("minecraft:oak_planks"));
        assertFalse(known.allowsSynthesis("productivetrees:cinnamon_log"));
        ledger.learn(OWNER, CATALOGUE.forItem("minecraft:bamboo_fence").orElseThrow(), LearningPath.ANALYSIS, CATALOGUE);
        assertTrue(knowledge(ledger).allowsSynthesis("minecraft:bamboo_block"));
        assertFalse(knowledge(ledger).allowsSynthesis("minecraft:bamboo_fence"));
    }

    @Test
    void oldTimberKnowledgeSurvivesReloadWithoutGrantingNewOutputs() {
        var timber = CATALOGUE.family("rematter:timber_parts").orElseThrow();
        for (String id : List.of("occultism:otherplanks_fence", "productivetrees:cinnamon_fence",
                "rechiseled:oak_planks_beams_slab")) {
            assertTrue(timber.items().contains(id), id);
        }
        var old = new MaterialResearch(timber.id(), timber.name(), Set.of("minecraft:oak_fence"),
                timber.substances(), false, false, null, "", timber.derivePrimal());
        var ledger = new ResearchLedger();
        ledger.learn(OWNER, old, LearningPath.DECOMPOSITION);
        var loaded = ResearchLedger.fromJson(ledger.toJson());
        assertEquals(Set.of(timber.id()), loaded.knownFamilies(OWNER));
        assertEquals(timber.substances(), loaded.knownSubstances(OWNER, CATALOGUE));
        assertFalse(knowledge(loaded).allowsSynthesis("minecraft:oak_log"));
        loaded.learn(OWNER, CATALOGUE.forItem("minecraft:oak_fence").orElseThrow(), LearningPath.DECOMPOSITION, CATALOGUE);
        assertTrue(knowledge(loaded).allowsSynthesis("minecraft:oak_log"));
        assertEquals(Set.of(timber.id(), "rematter:cellulose"), loaded.knownFamilies(OWNER));
    }

    @Test
    void missingOptionalModsDoNotRemoveVanillaSamples() {
        var vanilla = timberFamilies(ShippedChemistry.load(mod -> mod.equals("minecraft") || mod.equals("rematter"),
                ShippedChemistry.MAIN_RESOURCES));
        assertTrue(vanilla.forItem("productivetrees:alder_fence").isEmpty());
        assertEquals("rematter:cellulose", vanilla.forItem("minecraft:crimson_fence").orElseThrow().id());
        assertEquals("rematter:bamboo", vanilla.forItem("minecraft:bamboo_door").orElseThrow().id());
    }
}
