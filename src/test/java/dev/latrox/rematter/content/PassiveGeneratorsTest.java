package dev.latrox.rematter.content;

import dev.latrox.rematter.content.MachinePortMode.Side;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import java.util.EnumSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Pure mathematical, policy, and port invariants for all four passive environmental generators. */
class PassiveGeneratorsTest {

    @Test void passiveKindsAreGeneratorsNotProcessorsAndDoNotAcceptUpgradesOrItems() {
        var passive = EnumSet.of(
                MachineKind.THERMAL_GRADIENT_GENERATOR,
                MachineKind.PHOTOVOLTAIC_GENERATOR,
                MachineKind.WIND_GENERATOR,
                MachineKind.RESONANCE_GENERATOR);
        for (var kind : passive) {
            assertTrue(kind.passiveGenerator(), kind.id());
            assertTrue(kind.generator(), kind.id());
            assertFalse(kind.crystalGenerator(), kind.id());
            assertFalse(kind.processes(), kind.id());
            assertFalse(kind.supportsNetworkJobs(), kind.id());
            assertFalse(MachineEnergyPolicy.supportsUpgrades(kind), kind.id());
            assertEquals(kind == MachineKind.RESONANCE_GENERATOR, MachineEnergyPolicy.supportsEfficiencyUpgrade(kind), kind.id());
            assertTrue(kind.hasChargeSlot(), kind.id());
            assertTrue(RedstoneMode.controllable(kind), kind.id());
            assertTrue(MachinePortMode.POWER_OUTPUT.supported(kind), kind.id());
            assertFalse(MachinePortMode.ITEM_INPUT.supported(kind), kind.id());
            assertFalse(MachinePortMode.ITEM_OUTPUT.supported(kind), kind.id());
            assertFalse(MachinePortMode.POWER.supported(kind), kind.id());
            assertTrue(MachinePortMode.REDSTONE.supported(kind), kind.id());
            assertTrue(MachinePortMode.AUTOMATIC.supported(kind), kind.id());
        }
        assertEquals(MatterLimits.PASSIVE_TIER1_ENERGY, MachineEnergyPolicy.baseEnergyCapacity(MachineKind.THERMAL_GRADIENT_GENERATOR));
        assertEquals(MatterLimits.PASSIVE_TIER1_ENERGY, MachineEnergyPolicy.baseEnergyCapacity(MachineKind.PHOTOVOLTAIC_GENERATOR));
        assertEquals(MatterLimits.PASSIVE_TIER1_ENERGY, MachineEnergyPolicy.baseEnergyCapacity(MachineKind.WIND_GENERATOR));
        assertEquals(MatterLimits.PASSIVE_TIER2_ENERGY, MachineEnergyPolicy.baseEnergyCapacity(MachineKind.RESONANCE_GENERATOR));
    }

    @Test void thermalGradientScalesAcrossHeatCoolingAndNetherBonus() {
        var cold = PassiveGenerators.evaluateThermal(0, "heat_none", 200, "cool_blue_ice", false);
        assertEquals(0, cold.rate());
        assertEquals("requires_heat_source", cold.status());

        assertEquals(48, PassiveGenerators.evaluateThermal(48, "heat_magma", 100, "cool_air", false).rate());
        assertEquals(60, PassiveGenerators.evaluateThermal(48, "heat_magma", 125, "cool_water_snow", false).rate());
        assertEquals(72, PassiveGenerators.evaluateThermal(48, "heat_magma", 150, "cool_ice", false).rate());
        assertEquals(84, PassiveGenerators.evaluateThermal(48, "heat_magma", 175, "cool_packed_ice", false).rate());
        assertEquals(96, PassiveGenerators.evaluateThermal(48, "heat_magma", 200, "cool_blue_ice", false).rate());

        assertEquals(96, PassiveGenerators.evaluateThermal(96, "heat_lava", 100, "cool_air", false).rate());
        assertEquals(192, PassiveGenerators.evaluateThermal(96, "heat_lava", 200, "cool_blue_ice", false).rate());

        // Nether +25% base boost: 96 -> 120, with Blue Ice x2.0 -> 240 FE/t
        var netherMax = PassiveGenerators.evaluateThermal(96, "heat_lava", 200, "cool_blue_ice", true);
        assertEquals(240, netherMax.rate());
        assertEquals(240, netherMax.maxRate());
        assertEquals("generating", netherMax.status());
        assertEquals(1000, netherMax.permille());
    }

    @Test void photovoltaicScalesSmoothlyWithDaylightWeatherAndSkyVisibility() {
        var noSkyDim = PassiveGenerators.evaluateSolar(false, false, 6000, false, false);
        assertEquals(0, noSkyDim.rate());
        assertEquals("requires_open_sky", noSkyDim.status());

        var roofed = PassiveGenerators.evaluateSolar(true, false, 6000, false, false);
        assertEquals(0, roofed.rate());
        assertEquals("requires_open_sky", roofed.status());

        var midnight = PassiveGenerators.evaluateSolar(true, true, 18000, false, false);
        assertEquals(0, midnight.rate());
        assertEquals("requires_daylight", midnight.status());

        var noonClear = PassiveGenerators.evaluateSolar(true, true, 6000, false, false);
        assertEquals(224, noonClear.rate());
        assertEquals("generating", noonClear.status());
        assertEquals(100, noonClear.primaryValue());

        var dawnStart = PassiveGenerators.evaluateSolar(true, true, 23_499, false, false);
        assertEquals(0, dawnStart.rate());
        assertEquals("requires_daylight", dawnStart.status());

        var dawnRamp = PassiveGenerators.evaluateSolar(true, true, 23_750, false, false);
        assertTrue(dawnRamp.rate() > 35 && dawnRamp.rate() < 65, "pre-sunrise dawn ramp rate=" + dawnRamp.rate());
        assertEquals("generating", dawnRamp.status());

        var dawn = PassiveGenerators.evaluateSolar(true, true, 0, false, false);
        assertTrue(dawn.rate() > 80 && dawn.rate() < 125, "dawn rate=" + dawn.rate());

        var duskRamp = PassiveGenerators.evaluateSolar(true, true, 12_250, false, false);
        assertTrue(duskRamp.rate() > 35 && duskRamp.rate() < 65, "dusk ramp rate=" + duskRamp.rate());
        assertEquals("generating", duskRamp.status());

        var duskEnd = PassiveGenerators.evaluateSolar(true, true, 12_500, false, false);
        assertEquals(0, duskEnd.rate());
        assertEquals("requires_daylight", duskEnd.status());

        var noonRain = PassiveGenerators.evaluateSolar(true, true, 6000, true, false);
        assertEquals(78, noonRain.rate());

        var noonStorm = PassiveGenerators.evaluateSolar(true, true, 6000, true, true);
        assertEquals(56, noonStorm.rate());
    }

    @Test void windTurbineScalesWithAltitudeWeatherAndBlocksWhenObstructed() {
        var nether = PassiveGenerators.evaluateWind(false, false, 128, false, false);
        assertEquals(0, nether.rate());
        assertEquals("requires_open_sky", nether.status());

        var blocked = PassiveGenerators.evaluateWind(true, false, 192, false, false);
        assertEquals(0, blocked.rate());
        assertEquals("airflow_obstructed", blocked.status());

        assertEquals(48, PassiveGenerators.evaluateWind(true, true, 32, false, false).rate());
        assertEquals(48, PassiveGenerators.evaluateWind(true, true, 64, false, false).rate());
        assertEquals(152, PassiveGenerators.evaluateWind(true, true, 128, false, false).rate());
        assertEquals(256, PassiveGenerators.evaluateWind(true, true, 192, false, false).rate());
        assertEquals(256, PassiveGenerators.evaluateWind(true, true, 300, false, false).rate());

        // Weather bonus (inverse of solar)
        assertEquals(320, PassiveGenerators.evaluateWind(true, true, 192, true, false).rate());
        var stormHigh = PassiveGenerators.evaluateWind(true, true, 192, true, true);
        assertEquals(384, stormHigh.rate());
        assertEquals(1000, stormHigh.permille());
    }

    @Test void resonanceHarvesterUsesBestOfAdjacentPrimalOresAndEndVoid() {
        var none = PassiveGenerators.evaluateResonance(0, false);
        assertEquals(0, none.rate());
        assertEquals("requires_resonance_source", none.status());

        assertEquals(128, PassiveGenerators.evaluateResonance(1, false).rate());
        assertEquals(512, PassiveGenerators.evaluateResonance(4, false).rate());
        assertEquals(640, PassiveGenerators.evaluateResonance(5, false).rate());
        assertEquals(640, PassiveGenerators.evaluateResonance(10, false).rate());

        var endVoid = PassiveGenerators.evaluateResonance(0, true);
        assertEquals(512, endVoid.rate());
        assertEquals("resonance_void", endVoid.primaryKey());

        // 3 ores = 384 < 512 End Void -> takes End Void
        var voidWins = PassiveGenerators.evaluateResonance(3, true);
        assertEquals(512, voidWins.rate());
        assertEquals("resonance_void", voidWins.primaryKey());

        // 5 ores = 640 > 512 End Void -> takes Primal Ore vein
        var oreWins = PassiveGenerators.evaluateResonance(5, true);
        assertEquals(640, oreWins.rate());
        assertEquals("resonance_ore", oreWins.primaryKey());

        // Compact Efficiency Upgrade scaling (base 5b / 5 ores / 512 void -> max 7b / 9 ores / 768 void)
        assertEquals(5, PassiveGenerators.resonanceRange(0));
        assertEquals(5, PassiveGenerators.resonanceRange(1));
        assertEquals(6, PassiveGenerators.resonanceRange(2));
        assertEquals(6, PassiveGenerators.resonanceRange(3));
        assertEquals(7, PassiveGenerators.resonanceRange(4));
        assertEquals(7, PassiveGenerators.resonanceRange(99));

        assertEquals(5, PassiveGenerators.resonanceMaxOres(0));
        assertEquals(9, PassiveGenerators.resonanceMaxOres(4));
        assertEquals(1152, PassiveGenerators.evaluateResonance(9, false, 4).rate());
        assertEquals(1152, PassiveGenerators.evaluateResonance(20, false, 4).rate());
        assertEquals(768, PassiveGenerators.evaluateResonance(0, true, 4).rate());
        assertEquals(MatterLimits.PASSIVE_TIER2_ENERGY * 16,
                MachineEnergyPolicy.energyCapacity(MachineKind.RESONANCE_GENERATOR, 4));
    }

    @Test void passivePortSidesAndHeightsMatchSilhouettes() {
        assertEquals(0, PassiveGenerators.extraHeight(MachineKind.THERMAL_GRADIENT_GENERATOR));
        assertEquals(0, PassiveGenerators.extraHeight(MachineKind.PHOTOVOLTAIC_GENERATOR));
        assertEquals(2, PassiveGenerators.extraHeight(MachineKind.WIND_GENERATOR));
        assertEquals(1, PassiveGenerators.extraHeight(MachineKind.RESONANCE_GENERATOR));

        assertEquals(PortSides.Closed.ENVIRONMENTAL, PortSides.closed(MachineKind.THERMAL_GRADIENT_GENERATOR, Side.TOP));
        assertEquals(PortSides.Closed.ENVIRONMENTAL, PortSides.closed(MachineKind.THERMAL_GRADIENT_GENERATOR, Side.BOTTOM));
        assertTrue(PortSides.available(MachineKind.THERMAL_GRADIENT_GENERATOR, Side.LEFT));
        assertTrue(PortSides.available(MachineKind.THERMAL_GRADIENT_GENERATOR, Side.RIGHT));
        assertTrue(PortSides.available(MachineKind.THERMAL_GRADIENT_GENERATOR, Side.BACK));

        assertEquals(PortSides.Closed.ENVIRONMENTAL, PortSides.closed(MachineKind.PHOTOVOLTAIC_GENERATOR, Side.TOP));
        assertEquals(PortSides.Closed.STRUCTURE, PortSides.closed(MachineKind.PHOTOVOLTAIC_GENERATOR, Side.LEFT));
        assertEquals(PortSides.Closed.STRUCTURE, PortSides.closed(MachineKind.PHOTOVOLTAIC_GENERATOR, Side.RIGHT));
        assertEquals(PortSides.Closed.STRUCTURE, PortSides.closed(MachineKind.PHOTOVOLTAIC_GENERATOR, Side.BACK));
        assertTrue(PortSides.available(MachineKind.PHOTOVOLTAIC_GENERATOR, Side.BOTTOM));

        assertEquals(PortSides.Closed.STRUCTURE, PortSides.closed(MachineKind.WIND_GENERATOR, Side.TOP));
        assertTrue(PortSides.available(MachineKind.WIND_GENERATOR, Side.BOTTOM));

        assertEquals(PortSides.Closed.STRUCTURE, PortSides.closed(MachineKind.RESONANCE_GENERATOR, Side.TOP));
        assertTrue(PortSides.available(MachineKind.RESONANCE_GENERATOR, Side.BOTTOM));
        assertTrue(PortSides.available(MachineKind.RESONANCE_GENERATOR, Side.BACK));
    }

    @Test void onlyWindTurbineHasWorkingSoundAndPassiveNightIsNotStalled() throws Exception {
        String registry = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/dev/latrox/rematter/content/ModSounds.java"));
        String working = registry.substring(registry.indexOf("workingSound(MachineKind kind)"), registry.indexOf("accentSound(MachineKind kind)"));
        assertTrue(working.contains("case WIND_GENERATOR -> WIND_TURBINE_WORK;"));
        assertTrue(working.contains("case THERMAL_GRADIENT_GENERATOR, PHOTOVOLTAIC_GENERATOR, RESONANCE_GENERATOR -> null;"));
        var machines = com.google.gson.JsonParser.parseString(
                java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/assets/rematter/machine_audio.json")))
                .getAsJsonObject().getAsJsonObject("machines");
        assertTrue(machines.has("wind_generator"));
        assertFalse(machines.has("thermal_gradient_generator"));
        assertFalse(machines.has("photovoltaic_generator"));
        assertFalse(machines.has("resonance_generator"));

        assertFalse(TerminalMonitorCollector.isStalledStatus("requires_daylight"));
        assertTrue(TerminalMonitorCollector.isStalledStatus("requires_heat_source"));
        assertTrue(TerminalMonitorCollector.isStalledStatus("airflow_obstructed"));
    }
}
