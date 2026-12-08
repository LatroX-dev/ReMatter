package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.SynthesisRoutePlanner.RouteKind;
import dev.latrox.rematter.content.SynthesisRoutePlanner.Status;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import dev.latrox.rematter.network.ResearchFamiliesSync;
import dev.latrox.rematter.research.MaterialResearch;
import dev.latrox.rematter.research.ResearchCatalogue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class SynthesisRoutePlannerTest {
    private static ChemistryRegistry chemistry;
    private static ResearchCatalogue research;

    @BeforeAll
    static void loadShipped() throws IOException {
        chemistry = ShippedChemistry.standalone();
        Path dir = Path.of("src/main/resources/data/rematter/rematter/material_research");
        List<MaterialResearch> families = new ArrayList<>();
        try (Stream<Path> paths = Files.list(dir)) {
            for (Path p : paths.sorted().toList()) {
                if (!p.toString().endsWith(".json")) continue;
                String name = p.getFileName().toString();
                String id = "rematter:" + name.substring(0, name.length() - 5);
                var json = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
                ResearchCatalogue.parse(id, json, chemistry).ifPresent(families::add);
            }
        }
        research = new ResearchCatalogue(families);
    }

    private static SynthesisRoutePlanner.Context context(
            Map<SubstanceKey, Long> stock,
            Map<String, Integer> inventory,
            boolean researchEnabled,
            Set<String> knownSynthesis,
            Set<SubstanceKey> knownSubstances) {
        return new SynthesisRoutePlanner.Context(
                chemistry, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                stock, inventory, researchEnabled,
                knownSynthesis::contains,
                knownSubstances::contains,
                "minecraft:overworld");
    }

    @Test
    void slimeballExcludesSlimeFamilyAndFindsSynergyAndBulkRoutes() {
        var water = SubstanceKey.of("rematter:water", Phase.LIQUID);
        var ctx = context(Map.of(), Map.of("minecraft:rotten_flesh", 12), true, Set.of(), Set.of(water));

        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:slime_ball", "", 5);
        assertEquals(Status.OK, plan.status());
        assertTrue(plan.excludedSampleIds().contains("minecraft:slime_ball"));
        assertTrue(plan.excludedSampleIds().contains("minecraft:slime_block"));

        // Never suggest slime_ball or slime_block in any route or source option
        for (var route : plan.quickRoutes()) {
            for (var feed : route.feedstocks()) {
                assertNotEquals("minecraft:slime_ball", feed.id());
                assertNotEquals("minecraft:slime_block", feed.id());
            }
        }
        for (var options : plan.sourcesBySubstance().values()) {
            for (var opt : options) {
                assertNotEquals("minecraft:slime_ball", opt.id());
                assertNotEquals("minecraft:slime_block", opt.id());
            }
        }

        // Inventory hit uses Rotten Flesh
        var invRoute = plan.quickRoutes().stream().filter(r -> r.kind() == RouteKind.INVENTORY).findFirst().orElseThrow();
        assertTrue(invRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:rotten_flesh") && f.count() == 4));

        // 1-item synergy finds raw meat (400 Protein + 200 Water)
        var synergy = plan.quickRoutes().stream().filter(r -> r.kind() == RouteKind.SYNERGY_DECOMPOSE).findFirst().orElseThrow();
        assertEquals(1, synergy.feedstocks().size());
        assertEquals(5, synergy.feedstocks().getFirst().count());

        // Clean bulk uses pure protein + water fluid
        var bulk = plan.quickRoutes().stream().filter(r -> r.kind() == RouteKind.CLEAN_DECOMPOSE).findFirst().orElseThrow();
        assertTrue(bulk.feedstocks().stream().anyMatch(f -> f.fluid() && f.id().equals("minecraft:water")));

        // Locked unlock guide recommends deriving Slime without owning a Slimeball
        assertTrue(plan.unlock().locked());
        assertTrue(plan.unlock().derivable());
        assertEquals(4_000L, plan.unlock().derivePrimal());
        assertFalse(plan.unlock().bestOneItemSample().isEmpty());
        assertNotEquals("minecraft:slime_ball", plan.unlock().bestOneItemSample());
        assertNotEquals("minecraft:slime_block", plan.unlock().bestOneItemSample());

        // Automated renewable chain resolves protein_synthesis
        assertFalse(plan.automatedRoutes().isEmpty());
        assertTrue(plan.automatedRoutes().getFirst().steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:protein_synthesis")));
    }

    @Test
    void blazeRodFindsNonBlazeOverworldAndNetherSources() {
        var ctx = context(Map.of(), Map.of(), false, Set.of(), Set.of());
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:blaze_rod", "", 2);
        assertEquals(Status.OK, plan.status());
        for (var route : plan.quickRoutes()) {
            for (var feed : route.feedstocks()) {
                assertNotEquals("minecraft:blaze_rod", feed.id());
                assertNotEquals("minecraft:blaze_powder", feed.id());
            }
        }
        assertTrue(plan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.CLEAN_DECOMPOSE));
        assertTrue(plan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.PRIMAL_SHORTCUT));
    }

    @Test
    void enderPearlFindsVoidCondensateAutomatedSynergyAndPrimalShortcut() {
        var ctx = context(Map.of(), Map.of(), false, Set.of(), Set.of());
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:ender_pearl", "", 1);
        assertEquals(Status.OK, plan.status());
        assertTrue(plan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.PRIMAL_SHORTCUT));
        assertFalse(plan.automatedRoutes().isEmpty());
        assertTrue(plan.automatedRoutes().getFirst().steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:void_condensate_refining")));
    }

    @Test
    void diamondFallsBackToDiamondGrowthAfterExcludingEntireDiamondFamily() {
        var ctx = context(Map.of(), Map.of(), false, Set.of(), Set.of());
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:diamond", "", 1);
        assertEquals(Status.OK, plan.status());
        assertFalse(plan.quickRoutes().isEmpty());
        assertTrue(plan.quickRoutes().stream().anyMatch(r -> r.steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:diamond_growth"))));
        for (var route : plan.quickRoutes()) {
            for (var feed : route.feedstocks()) {
                assertFalse(feed.id().contains("diamond"), "Diamond route must never consume diamond items: " + feed.id());
            }
        }
    }

    @Test
    void manufacturedItemsReportNotSynthesizable() {
        var ctx = context(Map.of(), Map.of(), false, Set.of(), Set.of());
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:sticky_piston", "", 1);
        assertEquals(Status.NOT_SYNTHESIZABLE, plan.status());
        assertTrue(plan.quickRoutes().isEmpty());
    }

    @Test
    void labGoalResearchSampleNoLongerSuggestsSlimeBlockForSlimeball() {
        String sample = LabGoalMaterials.researchSample(
                chemistry, research, TargetKind.SYNTHESIS_ITEM, "minecraft:slime_ball", "",
                ignored -> false, id -> id.startsWith("minecraft:"));
        assertEquals("minecraft:slime_ball", sample);
    }

    @Test
    void researchFamiliesWireCodecRoundTripsShippedCatalogue() {
        byte[] encoded = ResearchFamiliesSync.encode(research);
        assertTrue(encoded.length > 0 && encoded.length < 100_000, "Compressed research families should stay compact: " + encoded.length);
        ResearchCatalogue decoded = ResearchFamiliesSync.decode(encoded);
        assertEquals(research.families().size(), decoded.families().size());
        assertEquals(research.fingerprint(), decoded.fingerprint());
        assertEquals("Slime", decoded.forItem("minecraft:slime_ball").orElseThrow().name());
    }
}
