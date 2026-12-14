package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.FluidProfile;
import dev.latrox.rematter.chemistry.MaterialProfile;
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

    @Test
    void mixedDirectAndProcessInventoryRouteCoversSilicaQty2() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var mixedCtx = context(Map.of(), Map.of("minecraft:sand", 1, "minecraft:dirt", 1),
                true, Set.of(), Set.of(silica));
        var mixedPlan = SynthesisRoutePlanner.plan(mixedCtx, TargetKind.SUBSTANCE, "rematter:silica", "solid", 2);
        assertEquals(Status.OK, mixedPlan.status());
        var feedRoute = mixedPlan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertFalse(feedRoute.isPureDecompose());
        assertEquals(2, feedRoute.feedstocks().size());
        assertTrue(feedRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:sand") && f.count() == 1));
        assertTrue(feedRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:dirt") && f.count() == 1));
        assertTrue(feedRoute.steps().stream().anyMatch(s -> s.choiceId().equals("rematter:soil_separation") && s.batches() == 1));

        // Partial coverage (only 1 Sand, no Dirt) must still remain unfeedable
        var partialCtx = context(Map.of(), Map.of("minecraft:sand", 1), true, Set.of(), Set.of(silica));
        var partialPlan = SynthesisRoutePlanner.plan(partialCtx, TargetKind.SUBSTANCE, "rematter:silica", "solid", 2);
        assertTrue(partialPlan.quickRoutes().stream().noneMatch(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory));
    }

    @Test
    void intermediateInventoryFeedstockCoversSiliconViaSilicaElectrolysis() {
        var silicon = SubstanceKey.of("rematter:silicon", Phase.SOLID);
        var sandCtx = context(Map.of(), Map.of("minecraft:sand", 1), true, Set.of(), Set.of(silicon));
        var sandPlan = SynthesisRoutePlanner.plan(sandCtx, TargetKind.SUBSTANCE, "rematter:silicon", "solid", 1);
        assertEquals(Status.OK, sandPlan.status());
        var sandRoute = sandPlan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertEquals(1, sandRoute.feedstocks().size());
        assertEquals("minecraft:sand", sandRoute.feedstocks().getFirst().id());
        assertEquals(1, sandRoute.feedstocks().getFirst().count());
        assertTrue(sandRoute.steps().stream().anyMatch(s -> s.choiceId().equals("rematter:silica_electrolysis") && s.batches() == 1));
        assertTrue(sandRoute.steps().stream().noneMatch(s -> s.choiceId().equals("rematter:soil_separation")));

        // 2000 u Silicon with 1 Sand + 2 Dirt in bag must plan only 1 Sand + 1 Dirt (not 2 Dirt)
        var mixedCtx = context(Map.of(), Map.of("minecraft:sand", 1, "minecraft:dirt", 2),
                true, Set.of(), Set.of(silicon));
        var mixedPlan = SynthesisRoutePlanner.plan(mixedCtx, TargetKind.SUBSTANCE, "rematter:silicon", "solid", 2);
        var mixedRoute = mixedPlan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertTrue(mixedRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:sand") && f.count() == 1));
        assertTrue(mixedRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:dirt") && f.count() == 1));
        assertTrue(mixedRoute.steps().stream().anyMatch(s -> s.choiceId().equals("rematter:soil_separation") && s.batches() == 1));
        assertTrue(mixedRoute.steps().stream().anyMatch(s -> s.choiceId().equals("rematter:silica_electrolysis") && s.batches() == 2));
    }

    @Test
    void circularFilterStillBlocksSandForGlassWhileAllowingDirtChain() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var sandCtx = context(Map.of(), Map.of("minecraft:sand", 2),
                true, Set.of("minecraft:glass"), Set.of(silica));
        var sandPlan = SynthesisRoutePlanner.plan(sandCtx, TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1);
        assertTrue(sandPlan.quickRoutes().stream().noneMatch(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory));

        var dirtCtx = context(Map.of(), Map.of("minecraft:dirt", 1),
                true, Set.of("minecraft:glass"), Set.of(silica));
        var dirtPlan = SynthesisRoutePlanner.plan(dirtCtx, TargetKind.SYNTHESIS_ITEM, "minecraft:glass", "", 1);
        var dirtRoute = dirtPlan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertEquals(1, dirtRoute.feedstocks().size());
        assertEquals("minecraft:dirt", dirtRoute.feedstocks().getFirst().id());
        assertEquals(1, dirtRoute.feedstocks().getFirst().count());
    }

    @Test
    void largeDatapackProfilePurityDoesNotOverflowToHundredPercent() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        MaterialProfile origSand = chemistry.profile("minecraft:sand").orElseThrow();
        // Exact Long.MAX_VALUE / 16 total per Sand (valid under ChemistryDocuments & ChemistryRegistry):
        // 16 Sand + 2 Red Sand yields totalRaw = 9_223_372_036_854_777_816 > Long.MAX_VALUE.
        long hugeIron = (Long.MAX_VALUE / 16L) - 1_000L; // 576_460_752_303_422_487L
        MaterialProfile hugeSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L, iron, hugeIron),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        ChemistryRegistry largeChem = withProfileOverride(chemistry, hugeSand);

        var ctx = new SynthesisRoutePlanner.Context(
                largeChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(),
                Map.of("minecraft:sand", 16, "minecraft:red_sand", 2),
                true,
                ignored -> false,
                Set.of(silica)::contains,
                "minecraft:overworld");
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SUBSTANCE, "rematter:silica", "solid", 18);
        assertEquals(Status.OK, plan.status());
        var invRoute = plan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertTrue(invRoute.isPureDecompose());
        assertEquals(2, invRoute.feedstocks().size());
        assertTrue(invRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:red_sand") && f.count() == 2));
        assertTrue(invRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:sand") && f.count() == 16));
        assertEquals(0, invRoute.purityPercent(),
                "Overflowing totalRaw must compute exact rounded 0% purity, never wrap to 100%");

        // Also test a valid profile whose single-item total is exactly Long.MAX_VALUE paired with Red Sand:
        // 1 Sand + 1 Red Sand yields totalRaw = Long.MAX_VALUE + 1,012 > Long.MAX_VALUE and must still compute 0% purity.
        MaterialProfile maxTotalSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L, iron, Long.MAX_VALUE - 1_000L),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        ChemistryRegistry maxTotalChem = withProfileOverride(chemistry, maxTotalSand);
        var maxCtx = new SynthesisRoutePlanner.Context(
                maxTotalChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(),
                Map.of("minecraft:sand", 1, "minecraft:red_sand", 1),
                true,
                ignored -> false,
                Set.of(silica)::contains,
                "minecraft:overworld");
        var maxPlan = SynthesisRoutePlanner.plan(maxCtx, TargetKind.SUBSTANCE, "rematter:silica", "solid", 2);
        assertEquals(Status.OK, maxPlan.status());
        var maxRoute = maxPlan.quickRoutes().stream()
                .filter(SynthesisRoutePlanner.AcquisitionRoute::feedableFromInventory)
                .findFirst()
                .orElseThrow();
        assertEquals(0, maxRoute.purityPercent());
    }

    @Test
    void largeDatapackProfileItemAndFluidOverflowReturnsBatchLimitExceeded() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var water = SubstanceKey.of("rematter:water", Phase.LIQUID);
        MaterialProfile origSand = chemistry.profile("minecraft:sand").orElseThrow();
        long hugeIron = (Long.MAX_VALUE / 16L) - 1_000L; // 576_460_752_303_422_487L
        MaterialProfile hugeSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L, iron, hugeIron),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        FluidProfile origWater = chemistry.fluidProfile("minecraft:water").orElseThrow();
        FluidProfile hugeWater = new FluidProfile(
                "minecraft:water",
                origWater.amount(),
                Map.of(water, 1_000L, iron, hugeIron),
                origWater.decompositionEnergy(),
                origWater.synthesisEnergy(),
                origWater.ticks());
        ChemistryRegistry largeChem = withOverrides(chemistry, List.of(hugeSand), List.of(hugeWater));

        var ctx = new SynthesisRoutePlanner.Context(
                largeChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(), Map.of(), false,
                ignored -> true, ignored -> true,
                "minecraft:overworld");

        // Qty 16 stays within Long.MAX_VALUE with exact required amounts.
        var okPlan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 16);
        assertEquals(Status.OK, okPlan.status());
        assertEquals(16_000L, okPlan.requiredMatter().get(silica));
        assertEquals(hugeIron * 16L, okPlan.requiredMatter().get(iron));

        // Qty 17 overflows 17 * 576,460,752,303,422,487 > Long.MAX_VALUE and must return BATCH_LIMIT_EXCEEDED without throwing.
        var overflowItemPlan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 17);
        assertEquals(Status.BATCH_LIMIT_EXCEEDED, overflowItemPlan.status());
        assertTrue(overflowItemPlan.quickRoutes().isEmpty());
        assertTrue(overflowItemPlan.automatedRoutes().isEmpty());
        assertTrue(overflowItemPlan.requiredMatter().isEmpty());

        // Same controlled rejection for fluid synthesis scaling overflow.
        var overflowFluidPlan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_FLUID, "minecraft:water", "", 17);
        assertEquals(Status.BATCH_LIMIT_EXCEEDED, overflowFluidPlan.status());
        assertTrue(overflowFluidPlan.quickRoutes().isEmpty());
        assertTrue(overflowFluidPlan.automatedRoutes().isEmpty());
        assertTrue(overflowFluidPlan.requiredMatter().isEmpty());
    }

    @Test
    void largeGoldProfileSkipsOverflowingPrimalShortcutWhilePreservingOtherValidRoutes() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var gold = SubstanceKey.of("rematter:gold", Phase.SOLID);
        MaterialProfile origSand = chemistry.profile("minecraft:sand").orElseThrow();
        MaterialProfile origGoldIngot = chemistry.profile("minecraft:gold_ingot").orElseThrow();
        long hugeGold = (Long.MAX_VALUE / 16L) - 1_000L; // 576_460_752_303_422_487L
        MaterialProfile goldSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L, gold, hugeGold),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        ChemistryRegistry goldChem = withOverrides(chemistry, List.of(goldSand), List.of());

        // Empty inventory: Primal shortcut energy overflows Long.MAX_VALUE and must be skipped without throwing.
        var emptyCtx = new SynthesisRoutePlanner.Context(
                goldChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(), Map.of(), false,
                ignored -> true, ignored -> true,
                "minecraft:overworld");
        var emptyPlan = SynthesisRoutePlanner.plan(emptyCtx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 1);
        assertEquals(Status.OK, emptyPlan.status());
        assertEquals(1_000L, emptyPlan.requiredMatter().get(silica));
        assertEquals(hugeGold, emptyPlan.requiredMatter().get(gold));
        assertTrue(emptyPlan.quickRoutes().stream().noneMatch(r -> r.kind() == RouteKind.PRIMAL_SHORTCUT));

        // With valid non-circular feedstock available, skipping overflowing Primal must keep INVENTORY & CLEAN_DECOMPOSE intact.
        MaterialProfile hugeGoldSource = new MaterialProfile(
                "minecraft:gold_ingot",
                origGoldIngot.itemCount(),
                Map.of(gold, hugeGold),
                origGoldIngot.decompositionEnergy(),
                origGoldIngot.synthesisEnergy(),
                origGoldIngot.ticks());
        ChemistryRegistry goldWithSource = withOverrides(chemistry, List.of(goldSand, hugeGoldSource), List.of());
        var invCtx = new SynthesisRoutePlanner.Context(
                goldWithSource, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(),
                Map.of("minecraft:red_sand", 1, "minecraft:gold_ingot", 1),
                false,
                ignored -> true, ignored -> true,
                "minecraft:overworld");
        var invPlan = SynthesisRoutePlanner.plan(invCtx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 1);
        assertEquals(Status.OK, invPlan.status());
        assertTrue(invPlan.quickRoutes().stream().noneMatch(r -> r.kind() == RouteKind.PRIMAL_SHORTCUT));
        var invRoute = invPlan.quickRoutes().stream()
                .filter(r -> r.kind() == RouteKind.INVENTORY && r.feedableFromInventory())
                .findFirst()
                .orElseThrow();
        assertTrue(invRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:red_sand") && f.count() == 1));
        assertTrue(invRoute.feedstocks().stream().anyMatch(f -> f.id().equals("minecraft:gold_ingot") && f.count() == 1));
        assertTrue(invPlan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.CLEAN_DECOMPOSE));
    }

    @Test
    void blueIceFreezingStepDoesNotTruncateAboveMaxStepBatches() {
        var solidWater = SubstanceKey.of("rematter:water", Phase.SOLID);

        // 12 Blue Ice requires 12 * 81,000 = 972,000 solid water -> 972 water_freezing batches (<= 1,024).
        var ctx12 = context(Map.of(), Map.of(), false, Set.of(), Set.of());
        var plan12 = SynthesisRoutePlanner.plan(ctx12, TargetKind.SYNTHESIS_ITEM, "minecraft:blue_ice", "", 12);
        assertEquals(Status.OK, plan12.status());
        assertFalse(plan12.automatedRoutes().isEmpty());
        assertTrue(plan12.automatedRoutes().getFirst().steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:water_freezing") && s.batches() == 972));

        // 13 Blue Ice without stock requires 1,053,000 solid water -> 1,053 batches (> 1,024):
        // must NOT emit a truncated 1,024-batch water_freezing route.
        var plan13Empty = SynthesisRoutePlanner.plan(ctx12, TargetKind.SYNTHESIS_ITEM, "minecraft:blue_ice", "", 13);
        assertEquals(Status.OK, plan13Empty.status());
        assertTrue(plan13Empty.automatedRoutes().stream().noneMatch(r -> r.steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:water_freezing"))));
        assertTrue(plan13Empty.quickRoutes().stream().noneMatch(r -> r.steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:water_freezing"))));

        // 13 Blue Ice with 29,000 solid water in stock requires exactly 1,024,000 -> exactly 1,024 water_freezing batches.
        var ctx13Stock = context(Map.of(solidWater, 29_000L), Map.of(), false, Set.of(), Set.of());
        var plan13Stock = SynthesisRoutePlanner.plan(ctx13Stock, TargetKind.SYNTHESIS_ITEM, "minecraft:blue_ice", "", 13);
        assertEquals(Status.OK, plan13Stock.status());
        assertFalse(plan13Stock.automatedRoutes().isEmpty());
        assertTrue(plan13Stock.automatedRoutes().getFirst().steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:water_freezing") && s.batches() == 1_024));

        // Rejecting an over-limit process alternative (> 1,024 batches) must keep other valid alternatives intact.
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        MaterialProfile origSand = chemistry.profile("minecraft:sand").orElseThrow();
        MaterialProfile origGoldIngot = chemistry.profile("minecraft:gold_ingot").orElseThrow();
        MaterialProfile frozenSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L, solidWater, 1_053_000L),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        MaterialProfile denseIceSource = new MaterialProfile(
                "minecraft:gold_ingot",
                origGoldIngot.itemCount(),
                Map.of(solidWater, 1_053_000L),
                origGoldIngot.decompositionEnergy(),
                origGoldIngot.synthesisEnergy(),
                origGoldIngot.ticks());
        ChemistryRegistry customChem = withOverrides(chemistry, List.of(frozenSand, denseIceSource), List.of());
        var altCtx = new SynthesisRoutePlanner.Context(
                customChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(),
                Map.of("minecraft:red_sand", 1, "minecraft:gold_ingot", 1),
                false,
                ignored -> true, ignored -> true,
                "minecraft:overworld");
        var altPlan = SynthesisRoutePlanner.plan(altCtx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 1);
        assertEquals(Status.OK, altPlan.status());
        assertTrue(altPlan.automatedRoutes().stream().noneMatch(r -> r.steps().stream()
                .anyMatch(s -> s.choiceId().equals("rematter:water_freezing"))));
        assertTrue(altPlan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.INVENTORY && r.feedableFromInventory()));
        assertTrue(altPlan.quickRoutes().stream().anyMatch(r -> r.kind() == RouteKind.CLEAN_DECOMPOSE));
    }

    @Test
    void extremeWaterSynthesisNeedDoesNotTruncateToZeroMillibucketsInInventoryRoute() {
        var silica = SubstanceKey.of("rematter:silica", Phase.SOLID);
        var liquidWater = SubstanceKey.of("rematter:water", Phase.LIQUID);
        MaterialProfile origSand = chemistry.profile("minecraft:sand").orElseThrow();
        // 4,294,967,296,000 u liquid water -> 2^32 batches at 1,000 u/batch; narrowing (int) cast would wrap to 0.
        long extremeWater = (1L << 32) * 1_000L;
        MaterialProfile wetSand = new MaterialProfile(
                "minecraft:sand",
                origSand.itemCount(),
                Map.of(silica, 1_000L),
                Map.of(silica, 1_000L, liquidWater, extremeWater),
                origSand.decompositionEnergy(),
                origSand.synthesisEnergy(),
                origSand.ticks());
        ChemistryRegistry wetChem = withOverrides(chemistry, List.of(wetSand), List.of());
        var ctx = new SynthesisRoutePlanner.Context(
                wetChem, research,
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                id -> id.startsWith("minecraft:") || id.startsWith("rematter:"),
                List.of("minecraft", "rematter"),
                Map.of(),
                Map.of("minecraft:red_sand", 1),
                false,
                ignored -> true, ignored -> true,
                "minecraft:overworld");
        var plan = SynthesisRoutePlanner.plan(ctx, TargetKind.SYNTHESIS_ITEM, "minecraft:sand", "", 1);
        assertEquals(Status.OK, plan.status());
        assertTrue(plan.quickRoutes().stream().noneMatch(r -> r.kind() == RouteKind.INVENTORY
                && (r.fullyCoveredByBag() || r.feedstocks().stream().anyMatch(f -> f.fluid() && f.count() <= 0))),
                "Inventory recommendation must never truncate 2^32 water batches to 0 mB or mark the route complete");
    }

    private static ChemistryRegistry withProfileOverride(ChemistryRegistry base, MaterialProfile override) {
        return withOverrides(base, List.of(override), List.of());
    }

    private static ChemistryRegistry withOverrides(
            ChemistryRegistry base,
            List<MaterialProfile> itemOverrides,
            List<FluidProfile> fluidOverrides) {
        Map<String, MaterialProfile> itemMap = new java.util.LinkedHashMap<>();
        for (MaterialProfile p : itemOverrides) itemMap.put(p.itemId(), p);
        Map<String, FluidProfile> fluidMap = new java.util.LinkedHashMap<>();
        for (FluidProfile f : fluidOverrides) fluidMap.put(f.fluidId(), f);

        ChemistryRegistry.Builder b = ChemistryRegistry.builder();
        base.substances().forEach(b::addSubstance);
        for (MaterialProfile p : base.profiles()) {
            b.addProfile(itemMap.getOrDefault(p.itemId(), p));
        }
        for (MaterialProfile p : itemOverrides) {
            if (base.profile(p.itemId()).isEmpty()) b.addProfile(p);
        }
        for (FluidProfile f : base.fluidProfiles()) {
            b.addFluidProfile(fluidMap.getOrDefault(f.fluidId(), f));
        }
        for (FluidProfile f : fluidOverrides) {
            if (base.fluidProfile(f.fluidId()).isEmpty()) b.addFluidProfile(f);
        }
        base.processes().forEach(b::addProcess);
        base.environmentSources().forEach(b::addEnvironmentSource);
        b.addPassiveComponents(base.passiveComponents());
        base.synthesisPolicy().entries().forEach((id, cat) -> b.allowSynthesis(id, cat, base.synthesisPolicy().requirement(id)));
        b.canonicalAliases(base.synthesisPolicy().canonicalAliases());
        return b.build();
    }
}
