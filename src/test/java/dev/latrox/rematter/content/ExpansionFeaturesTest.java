package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.latrox.rematter.api.ExternalChemicalAdapter;
import dev.latrox.rematter.api.ReMatterApi;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.EnvironmentSource;
import dev.latrox.rematter.chemistry.MatterAtlasData;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ShippedChemistry;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.compat.kubejs.ReMatterKubeJSPlugin;
import dev.latrox.rematter.data.ChemistryDocuments;
import dev.latrox.rematter.network.CatalogWireCodec;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

/** Unit tests covering the expanded telemetry, automation, chemistry, Atlas, datapack reactor, and API systems. */
class ExpansionFeaturesTest {

    @Test
    void levelEmitterSchmittTriggerHysteresisAndSensorModes() {
        // Emit when below 1000, reset only once >= 5000
        assertTrue(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(500L, 1_000L, true, true, 5_000L, false));
        // Inside deadband [1000, 5000): remains latched ON when previously emitting, stays OFF when not emitting
        assertTrue(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(2_500L, 1_000L, true, true, 5_000L, true));
        assertFalse(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(2_500L, 1_000L, true, true, 5_000L, false));
        // Crosses reset threshold 5000 -> turns OFF
        assertFalse(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(5_000L, 1_000L, true, true, 5_000L, true));

        // Emit when above >= 80, reset only once < 20
        assertTrue(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(85L, 80L, false, true, 20L, false));
        assertTrue(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(50L, 80L, false, true, 20L, true));
        assertFalse(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(50L, 80L, false, true, 20L, false));
        assertFalse(MatterLevelEmitterBlockEntity.SensorMode.evaluateThreshold(19L, 80L, false, true, 20L, true));

        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE, MatterLevelEmitterBlockEntity.SensorMode.load("unknown"));
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT, MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE.next());
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.PRIMAL_STOCK, MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT.next());
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.STALLED_MACHINES, MatterLevelEmitterBlockEntity.SensorMode.PRIMAL_STOCK.next());
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, MatterLevelEmitterBlockEntity.SensorMode.STALLED_MACHINES.next());
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.GAS_LEVEL, MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL.next());
        assertEquals(MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE, MatterLevelEmitterBlockEntity.SensorMode.GAS_LEVEL.next());
    }

    @Test
    void standingStockRulesAndBatchPresetsRoundTripAndPreserveUnknownSchemas() {
        UUID owner = UUID.randomUUID();
        var data = new NetworkStockRulesSavedData();
        String ruleId = NetworkStockRulesSavedData.StandingRule.keyFor(
                TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:nitric_acid", "liquid");
        var rule = new NetworkStockRulesSavedData.StandingRule(
                ruleId, TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:nitric_acid", "liquid", 10_000L, 2, true);
        var preset = new NetworkStockRulesSavedData.BatchPreset(
                "Acid Batch", TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:sulfuric_acid", "liquid", 4);
        assertTrue(data.upsertRule(owner, rule));
        assertTrue(data.savePreset(owner, preset));

        var restored = NetworkStockRulesSavedData.fromTag(data.toTag());
        assertEquals(List.of(rule), restored.rules(owner));
        assertEquals(List.of(preset), restored.presets(owner));

        var future = new CompoundTag();
        future.putInt("schema", 99);
        future.putString("future_payload", "keep-intact");
        var locked = NetworkStockRulesSavedData.fromTag(future);
        assertFalse(locked.upsertRule(owner, rule));
        assertFalse(locked.savePreset(owner, preset));
        assertEquals(future, locked.toTag());

        // Unicode lowercase expansion hardening (8x U+0130 expands to 16 chars) & canonical server-side IDs
        String unicodeBomb = "\u0130".repeat(8);
        var forgedRule = new NetworkStockRulesSavedData.StandingRule(
                "forged:custom/id", TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:nitric_acid", "LIQUID", 5_000L, 1, true);
        assertTrue(forgedRule.valid());
        assertEquals(ruleId, forgedRule.id());
        var badPhaseRule = new NetworkStockRulesSavedData.StandingRule(
                "x", TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:nitric_acid", unicodeBomb, 5_000L, 1, true);
        assertFalse(badPhaseRule.valid());
        var itemRule = new NetworkStockRulesSavedData.StandingRule(
                "x", TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", unicodeBomb, 64L, 1, true);
        assertFalse(itemRule.valid());
        var itemPreset = new NetworkStockRulesSavedData.BatchPreset(
                "Glass", TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, "minecraft:glass", unicodeBomb, 2);
        assertTrue(itemPreset.valid());
        assertEquals("", itemPreset.phase());

        // Long substance IDs (290+ chars) must never truncate and collide across gas vs liquid phases
        String longId = "rematter:" + "x".repeat(290);
        var longGas = new NetworkStockRulesSavedData.StandingRule(
                "", TerminalBatchPlanner.TargetKind.SUBSTANCE, longId, "gas", 1_000L, 1, true);
        var longLiquid = new NetworkStockRulesSavedData.StandingRule(
                "", TerminalBatchPlanner.TargetKind.SUBSTANCE, longId, "liquid", 2_000L, 1, true);
        assertTrue(longGas.valid());
        assertTrue(longLiquid.valid());
        assertNotEquals(longGas.id(), longLiquid.id());
        var longData = new NetworkStockRulesSavedData();
        assertTrue(longData.upsertRule(owner, longGas));
        assertTrue(longData.upsertRule(owner, longLiquid));
        assertEquals(2, longData.rules(owner).size());
        var overlongRule = new NetworkStockRulesSavedData.StandingRule(
                "", TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:" + "y".repeat(512), "gas", 1_000L, 1, true);
        assertFalse(overlongRule.valid());

        // RemoveRule codec must round-trip full long canonical keys (313 & 316 chars) and reject overlong IDs
        for (String key : List.of(longGas.id(), longLiquid.id())) {
            var buf = new net.minecraft.network.RegistryFriendlyByteBuf(
                    io.netty.buffer.Unpooled.buffer(), net.minecraft.core.RegistryAccess.EMPTY, ConnectionType.OTHER);
            var original = new dev.latrox.rematter.network.NetworkStockRulesPayload.RemoveRule(7, key);
            dev.latrox.rematter.network.NetworkStockRulesPayload.RemoveRule.CODEC.encode(buf, original);
            var decodedRemove = dev.latrox.rematter.network.NetworkStockRulesPayload.RemoveRule.CODEC.decode(buf);
            assertEquals(original, decodedRemove);
        }
        assertThrows(IllegalArgumentException.class, () -> new dev.latrox.rematter.network.NetworkStockRulesPayload.RemoveRule(
                7, "x".repeat(NetworkStockRulesSavedData.MAX_ID_LENGTH + 1)));
    }

    @Test
    void aquaRegiaOreLeachingRequiresField12AndBothAcidsWithoutBypassingSynthesisPolicy() {
        ChemistryRegistry registry = ShippedChemistry.standalone();
        var goldOre = registry.profile("minecraft:gold_ore").orElseThrow();
        var rawGold = registry.profile("minecraft:raw_gold").orElseThrow();
        MatterInventory store = new MatterInventory(1_000_000L);
        assertTrue(store.apply(Map.of(), Map.of(
                OreProcessing.HYDROGEN_CHLORIDE, 1_000L,
                OreProcessing.NITRIC_ACID, 1_000L)));

        // Field 8 is insufficient for Aqua Regia -> explicit mode reports requires_field
        var lowField = OreProcessing.resolve(registry, goldOre, MachineKind.INDUSTRIAL_DECOMPOSER, false, 8,
                OreProcessing.LeachingMode.AQUA_REGIA, store, k -> 0L).orElseThrow();
        assertEquals("requires_field", lowField.restriction());

        // Field 12 with HCl + HNO3 -> 6x ore block yield + 1.5x acid byproduct (silver 375) + 375 silica
        var plan = OreProcessing.resolve(registry, goldOre, MachineKind.INDUSTRIAL_DECOMPOSER, false, 12,
                OreProcessing.LeachingMode.AUTO, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.AQUA_REGIA, plan.tier());
        assertEquals("", plan.restriction());
        assertEquals(Map.of(OreProcessing.HYDROGEN_CHLORIDE, 250L, OreProcessing.NITRIC_ACID, 250L), plan.inputs());
        assertEquals(6_000L, plan.outputs().get(BuiltinChemistry.GOLD));
        assertEquals(375L, plan.outputs().get(SubstanceKey.of("rematter:silver", Phase.SOLID)));
        assertEquals(375L, plan.outputs().get(BuiltinChemistry.SILICA));

        // Raw ore gets 3.5x (3,500)
        var rawPlan = OreProcessing.resolve(registry, rawGold, MachineKind.INDUSTRIAL_DECOMPOSER, false, 12,
                OreProcessing.LeachingMode.AQUA_REGIA, store, k -> 0L).orElseThrow();
        assertEquals(3_500L, rawPlan.outputs().get(BuiltinChemistry.GOLD));

        // Compact Decomposer never uses Aqua Regia
        var compact = OreProcessing.resolve(registry, goldOre, MachineKind.DECOMPOSER, false, 12,
                OreProcessing.LeachingMode.AQUA_REGIA, store, k -> 0L).orElseThrow();
        assertEquals(OreProcessing.Tier.BASE, compact.tier());
        assertEquals(Map.of(), compact.inputs());
    }

    @Test
    void liquidNitrogenGrantsSameCryoOverdriveTierAsGaseousNitrogen() {
        assertEquals(EnergyReactorRecipes.CoolantTier.NITROGEN,
                EnergyReactorRecipes.CoolantTier.fromKey(EnergyReactorRecipes.NITROGEN_COOLANT));
        assertEquals(EnergyReactorRecipes.CoolantTier.NITROGEN,
                EnergyReactorRecipes.CoolantTier.fromKey(EnergyReactorRecipes.LIQUID_NITROGEN_COOLANT));
        assertEquals(EnergyReactorRecipes.CoolantTier.WATER,
                EnergyReactorRecipes.CoolantTier.fromKey(EnergyReactorRecipes.WATER_COOLANT));
    }

    @Test
    void shippedChemistryLoadsCatalyzedProcessesAndBiomeAltitudeEnvironmentSources() {
        ChemistryRegistry shipped = ShippedChemistry.standalone();
        var ostwald1 = shipped.recipe(SubstanceId.parse("rematter:nitric_oxide_synthesis")).orElseThrow();
        assertEquals("rematter:platinum_catalyst", ostwald1.catalyst());
        assertEquals(0, ostwald1.minField());

        var ostwald2 = shipped.recipe(SubstanceId.parse("rematter:nitric_acid_synthesis")).orElseThrow();
        assertEquals("rematter:platinum_catalyst", ostwald2.catalyst());

        var contact = shipped.recipe(SubstanceId.parse("rematter:contact_sulfuric_acid")).orElseThrow();
        assertEquals("rematter:platinum_catalyst", contact.catalyst());

        var cracking = shipped.recipe(SubstanceId.parse("rematter:hydrocarbon_cracking")).orElseThrow();
        assertEquals("rematter:nickel_catalyst", cracking.catalyst());

        var highAir = shipped.environmentSource(SubstanceId.parse("rematter:high_altitude_air")).orElseThrow();
        assertEquals(128, highAir.minY());
        assertFalse(highAir.matchesLocation("minecraft:overworld", () -> true, p -> false, () -> "minecraft:plains", t -> false, 64));
        assertTrue(highAir.matchesLocation("minecraft:overworld", () -> true, p -> false, () -> "minecraft:plains", t -> false, 140));

        var oceanBrine = shipped.environmentSource(SubstanceId.parse("rematter:ocean_deep_brine")).orElseThrow();
        assertTrue(oceanBrine.biomeTags().contains("minecraft:is_ocean"));
        assertFalse(oceanBrine.matchesLocation("minecraft:overworld", () -> false, "water"::equals, () -> "minecraft:plains", t -> false, 62));
        assertTrue(oceanBrine.matchesLocation("minecraft:overworld", () -> false, "water"::equals, () -> "minecraft:ocean", "minecraft:is_ocean"::equals, 62));

        // Wire round-trip preserves biomes, biomeTags, minY, maxY, and non-industrial catalysts
        ChemistryRegistry decoded = CatalogWireCodec.decode(CatalogWireCodec.encode(shipped));
        var decodedHighAir = decoded.environmentSource(SubstanceId.parse("rematter:high_altitude_air")).orElseThrow();
        assertEquals(128, decodedHighAir.minY());
        assertEquals(EnvironmentSource.UNBOUNDED_MAX_Y, decodedHighAir.maxY());
        var decodedOcean = decoded.environmentSource(SubstanceId.parse("rematter:ocean_deep_brine")).orElseThrow();
        assertEquals(Set.of("minecraft:is_ocean"), decodedOcean.biomeTags());
        assertEquals("rematter:platinum_catalyst",
                decoded.recipe(SubstanceId.parse("rematter:nitric_acid_synthesis")).orElseThrow().catalyst());
    }

    @Test
    void matterAtlasMapsPeriodicAndExoticElementsWithAccurateReactionGraph() {
        ChemistryRegistry shipped = ShippedChemistry.standalone();
        var atlas = MatterAtlasData.build(shipped, key -> key.id().path().equals("iron") || key.id().path().equals("nitric_acid"));
        assertTrue(atlas.periodicElements().stream().anyMatch(e -> e.definition().id().path().equals("iron") && e.periodic().atomicNumber() == 26));
        assertTrue(atlas.periodicElements().stream().anyMatch(e -> e.definition().id().path().equals("platinum") && e.periodic().atomicNumber() == 78));
        assertTrue(atlas.exoticElements().stream().anyMatch(e -> e.definition().id().path().equals("arcanium")));
        assertTrue(atlas.compounds().stream().anyMatch(e -> e.definition().id().path().equals("nitric_acid")));

        var hno3Graph = MatterAtlasData.reactionGraph(shipped, SubstanceId.parse("rematter:nitric_acid"));
        assertTrue(hno3Graph.upstream().stream().anyMatch(l -> l.id().path().equals("nitric_oxide")));

        // Unknown-stock hover preserves unavailability instead of fabricating 0 u in SubstanceDetails
        var unknownHover = dev.latrox.rematter.client.SubstanceDetails.Hover.unknownAmount(BuiltinChemistry.OXYGEN);
        assertFalse(unknownHover.amountKnown());
        var tooltipLines = dev.latrox.rematter.client.SubstanceDetails.tooltip(unknownHover, false);
        assertTrue(tooltipLines.stream().anyMatch(c -> c.toString().contains("—")),
                "Unknown stock tooltip must render '—' placeholder instead of 0 u: " + tooltipLines);
        assertFalse(tooltipLines.stream().anyMatch(c -> c.toString().contains("0 u")),
                "Unknown stock tooltip must never claim 0 u: " + tooltipLines);
    }

    @Test
    void datapackReactorFuelAndPrimalCondensationValidationEnforcesInvariants() {
        var validFuel = JsonParser.parseString("""
                {"schema_version":1,"id":"custom_plasma","fe_per_core_per_tick":32000,
                 "inputs":[{"substance":"rematter:hydrogen","phase":"gas","amount":100}]}""").getAsJsonObject();
        var parsedFuel = EnergyReactorFuelData.parse("fallback", validFuel).orElseThrow();
        assertEquals("custom_plasma", parsedFuel.id());
        assertEquals(32_000L, parsedFuel.fePerCorePerTick());

        // Reject reserved Primal Matter inside Matter Fuel registry
        var primalFuel = JsonParser.parseString("""
                {"schema_version":1,"id":"bad","fe_per_core_per_tick":1000,
                 "inputs":[{"substance":"rematter:primal_matter","phase":"solid","amount":10}]}""").getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> EnergyReactorFuelData.parse("bad", primalFuel));

        // Valid multi-phase Primal Condensation tier
        var validTier = JsonParser.parseString("""
                {"schema_version":1,"id":"example:custom_collapse","translation_key":"process.example.collapse",
                 "inputs":[{"substance":"rematter:iron","phase":"solid","amount":2000},
                           {"substance":"rematter:water","phase":"liquid","amount":1000}],
                 "primal_output":500,"energy":4000000,"ticks":300}""").getAsJsonObject();
        var parsedTier = PrimalCondensationData.parse(Identifier.parse("example:custom_collapse"), validTier).orElseThrow();
        assertEquals(500L, parsedTier.primalOutput());

        // Reject single-phase collapse (prevents trivial single-substance/FE condensation)
        var singlePhase = JsonParser.parseString("""
                {"schema_version":1,"id":"example:bad","translation_key":"process.example.bad",
                 "inputs":[{"substance":"rematter:iron","phase":"solid","amount":2000}],
                 "primal_output":500,"energy":4000000,"ticks":300}""").getAsJsonObject();
        assertThrows(IllegalArgumentException.class,
                () -> PrimalCondensationData.parse(Identifier.parse("example:bad"), singlePhase));

        // Enforce shared sync bounds (> 16 inputs and > 128 char IDs rejected before ever hitting codec)
        var tooManyInputs = new com.google.gson.JsonArray();
        for (int i = 0; i < 17; i++) {
            var entry = new JsonObject();
            entry.addProperty("substance", "rematter:s_" + i);
            entry.addProperty("phase", "gas");
            entry.addProperty("amount", 10);
            tooManyInputs.add(entry);
        }
        var oversizedFuel = new JsonObject();
        oversizedFuel.addProperty("schema_version", 1);
        oversizedFuel.addProperty("id", "too_many");
        oversizedFuel.addProperty("fe_per_core_per_tick", 1000);
        oversizedFuel.add("inputs", tooManyInputs);
        assertThrows(IllegalArgumentException.class, () -> EnergyReactorFuelData.parse("too_many", oversizedFuel));

        var longIdFuel = JsonParser.parseString("""
                {"schema_version":1,"id":"%s","fe_per_core_per_tick":1000,
                 "inputs":[{"substance":"rematter:hydrogen","phase":"gas","amount":10}]}""".formatted("a".repeat(129))).getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> EnergyReactorFuelData.parse("long", longIdFuel));

        // Server recipe lookups stay strictly isolated from integrated-client sync state
        EnergyReactorFuelData.clearClientSync();
        try {
            var serverBefore = EnergyReactorFuelData.activeFuels();
            var customClient = List.of(new EnergyReactorRecipes.MatterFuel("pack:custom_plasma", 10_000L,
                    Map.of(BuiltinChemistry.HYDROGEN, 50L)));
            EnergyReactorFuelData.acceptClientSync(customClient);
            assertEquals(serverBefore, EnergyReactorFuelData.activeFuels());
            assertEquals(customClient, EnergyReactorFuelData.clientFuels());
            // Colon in custom fuel ID must produce a valid, collision-free EMI/JEI display Identifier
            var colonId = dev.latrox.rematter.compat.EnergyReactorDisplay.matterRecipeId("pack:custom_plasma");
            var plainId = dev.latrox.rematter.compat.EnergyReactorDisplay.matterRecipeId("pack/custom_plasma");
            assertNotEquals(colonId, plainId);
            assertTrue(colonId.getPath().contains("custom__plasma"));
            assertFalse(colonId.getPath().contains(":"));
        } finally {
            EnergyReactorFuelData.clearClientSync();
        }
    }

    @Test
    void publicApiAndKubeJsBuildersProduceValidatedSchemaV1Documents() {
        var adapterId = Identifier.fromNamespaceAndPath("testmod", "dummy_chem_" + UUID.randomUUID().toString().substring(0, 8));
        var adapter = new ExternalChemicalAdapter() {
            @Override public Identifier id() { return adapterId; }
            @Override public Optional<ChemicalMapping> resolveExternal(Identifier externalId) { return Optional.empty(); }
            @Override public Optional<ChemicalMapping> resolveSubstance(SubstanceKey substance) { return Optional.empty(); }
        };
        assertTrue(ReMatterApi.registerChemicalAdapter(adapter));
        assertFalse(ReMatterApi.registerChemicalAdapter(adapter));
        assertTrue(ReMatterApi.chemicalAdapters().stream().anyMatch(a -> a.id().equals(adapterId)));

        var kjs = ReMatterKubeJSPlugin.Bindings.INSTANCE;
        var procJson = kjs.process("reaction",
                List.of(Map.of("substance", "rematter:hydrogen", "phase", "gas", "amount", 1000),
                        Map.of("substance", "rematter:oxygen", "phase", "gas", "amount", 500)),
                List.of(Map.of("substance", "rematter:water", "phase", "liquid", "amount", 1000)),
                16_000L, 200, "rematter:platinum_catalyst");
        var proc = ChemistryDocuments.process(SubstanceId.parse("test:kjs_water"), procJson);
        assertEquals("rematter:platinum_catalyst", proc.catalyst());

        var fuelJson = kjs.energyReactorFuel("kjs_fuel", 12_000L,
                List.of(Map.of("substance", "rematter:hydrogen", "phase", "gas", "amount", 200)));
        assertEquals(12_000L, EnergyReactorFuelData.parse("kjs_fuel", fuelJson).orElseThrow().fePerCorePerTick());

        var condJson = kjs.primalCondensation("test:kjs_collapse", "process.test.kjs_collapse",
                List.of(Map.of("substance", "rematter:silica", "phase", "solid", "amount", 1000),
                        Map.of("substance", "rematter:water", "phase", "liquid", "amount", 1000)),
                500L, 4_000_000L, 300);
        assertEquals(500L, PrimalCondensationData.parse(Identifier.parse("test:kjs_collapse"), condJson).orElseThrow().primalOutput());
    }
}
