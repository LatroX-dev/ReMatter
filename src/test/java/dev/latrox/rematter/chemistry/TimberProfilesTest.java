package dev.latrox.rematter.chemistry;

import com.google.gson.JsonParser;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.network.CatalogWireCodec;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TimberProfilesTest {
    private static final SubstanceKey CELLULOSE = SubstanceKey.of("rematter:cellulose", Phase.SOLID);
    private final ChemistryRegistry registry = ShippedChemistry.standalone();

    private static long recovered(ChemistryRegistry catalogue, String id) {
        MaterialProfile profile = catalogue.profile(id).orElseThrow();
        assertEquals(0, profile.matter().get(CELLULOSE) % profile.itemCount());
        return profile.matter().get(CELLULOSE) / profile.itemCount();
    }

    @Test
    void naturalTrunksPayForMillingAndBuildingPartsOnlyRecoverMaterial() {
        for (String id : List.of("minecraft:oak_log", "ecologics:maple_log", "productivetrees:alder_log")) {
            assertEquals(1_200, recovered(registry, id), id);
            assertEquals(Map.of(CELLULOSE, 2_400L), registry.profile(id).orElseThrow().synthesisMatter());
            assertTrue(registry.synthesisPolicy().allowsMachine(id, "material_synthesizer"), id);
        }
        for (String id : List.of("minecraft:oak_slab", "minecraft:oak_button", "ecologics:maple_planks",
                "ecologics:maple_stairs", "biomesoplenty:stripped_fir_wood", "productivetrees:alder_stripped_log",
                "productivetrees:alder_door", "productivetrees:alder_fence", "productivetrees:slimy_delight_log",
                "productivetrees:cinnamon_log", "productivetrees:cork_oak_log", "occultism:otherworld_log")) {
            assertTrue(registry.profile(id).isPresent(), id);
            assertFalse(registry.synthesisPolicy().allowsItem(id), id);
        }
        assertEquals(200, recovered(registry, "ecologics:maple_stairs"));
        assertEquals(200, 2 * recovered(registry, "minecraft:oak_slab"));
        assertFalse(registry.synthesisPolicy().allowsItem("ecologics:sappy_maple_log"));
        assertTrue(registry.profile("productivetrees:alder_beehive").isEmpty());
    }

    @Test
    void repeatedSawingAndPulpingStayWithinTheTrunkBudget() {
        long paper = recovered(registry, "minecraft:paper");
        long stick = recovered(registry, "minecraft:stick");
        assertEquals(4, paper);
        assertEquals(20, stick);
        // Signs can return their boards plus three dusts per stick. Each dust makes two sheets.
        long perStair = 9 * Math.max(stick, 6 * paper) + 2 * paper;
        long worstCase = 7 * perStair;
        assertEquals(1_568, worstCase);
        assertTrue(worstCase <= registry.profile("minecraft:oak_log").orElseThrow().synthesisMatter().get(CELLULOSE));
        assertTrue(10 * perStair <= registry.profile("minecraft:bamboo_block").orElseThrow().synthesisMatter().get(CELLULOSE));
        assertEquals(3 * paper, registry.profile("minecraft:book").orElseThrow().matter().get(CELLULOSE));
        assertEquals(4 * paper, registry.profile("stellaris:space_station_blueprint").orElseThrow().matter().get(CELLULOSE));
        assertEquals(200L, registry.profile("minecraft:paper").orElseThrow().synthesisMatter().get(CELLULOSE));
        assertFalse(registry.synthesisPolicy().allowsItem("minecraft:stick"));
    }

    @Test
    void bambooAlsoCoversRaftAndStairProcessing() {
        long tenStairs = 10 * recovered(registry, "minecraft:bamboo_stairs");
        assertEquals(2_000, tenStairs);
        long blockCost = registry.profile("minecraft:bamboo_block").orElseThrow().synthesisMatter().get(CELLULOSE);
        long caneCost = registry.profile("minecraft:bamboo").orElseThrow().synthesisMatter().get(CELLULOSE);
        assertTrue(blockCost >= tenStairs && 9 * caneCost >= blockCost);
        assertEquals(900, recovered(registry, "minecraft:bamboo_block"));
    }

    @Test
    void dependencyGuardsAndRecoverySurviveCatalogueSynchronization() throws Exception {
        var without = ShippedChemistry.load(id -> !id.equals("mekanism") && !id.equals("productivetrees"),
                ShippedChemistry.MAIN_RESOURCES);
        assertEquals(200L, recovered(without, "minecraft:paper"));
        assertEquals(100L, recovered(without, "minecraft:stick"));
        assertTrue(without.profile("productivetrees:alder_log").isEmpty());
        assertFalse(without.synthesisPolicy().allowsItem("productivetrees:alder_log"));
        var received = CatalogWireCodec.decode(CatalogWireCodec.encode(registry));
        for (String id : List.of("minecraft:paper", "minecraft:stick", "productivetrees:alder_log", "minecraft:oak_fence")) {
            assertEquals(registry.profile(id), received.profile(id), id);
            assertEquals(registry.synthesisPolicy().allowsItem(id), received.synthesisPolicy().allowsItem(id), id);
        }
    }

    @Test
    void invalidDivisorsCannotTruncateOrEraseRecordedMatterEvenWhenTheModIsAbsent() throws Exception {
        var json = JsonParser.parseString(Files.readString(ShippedChemistry.MAIN_RESOURCES
                .resolve("data/rematter/rematter/material_profile/vanilla/paper.json"))).getAsJsonObject();
        var rule = json.getAsJsonObject("recovery_divisor_with_mod");
        for (int divisor : new int[]{-1, 0, 1, 3, 201}) {
            rule.addProperty("divisor", divisor);
            assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json, name -> false));
        }
        rule.addProperty("divisor", 2);
        rule.addProperty("mod", "bad:id");
        assertThrows(IllegalArgumentException.class, () -> ChemistryDocuments.materialProfile(json, name -> true));
    }
}
