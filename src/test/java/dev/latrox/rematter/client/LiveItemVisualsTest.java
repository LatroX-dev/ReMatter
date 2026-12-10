package dev.latrox.rematter.client;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.PortableEnergyCellItem;
import dev.latrox.rematter.content.PressurizedCanisterData;
import dev.latrox.rematter.content.PressurizedCanisterItem;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

class LiveItemVisualsTest {
    @Test
    void portableEnergyCellStateBucketsChargeAndAutoCharge() {
        int cap = PortableEnergyCellItem.CAPACITY;
        assertEquals("0_off", PortableEnergyCellProperty.stateFor(0, cap, false));
        assertEquals("0_on", PortableEnergyCellProperty.stateFor(0, cap, true));
        assertEquals("1_off", PortableEnergyCellProperty.stateFor(1, cap, false));
        assertEquals("1_on", PortableEnergyCellProperty.stateFor(cap / 4, cap, true));
        assertEquals("2_off", PortableEnergyCellProperty.stateFor(cap / 4 + 1, cap, false));
        assertEquals("2_on", PortableEnergyCellProperty.stateFor(cap / 2, cap, true));
        assertEquals("3_off", PortableEnergyCellProperty.stateFor(cap / 2 + 1, cap, false));
        assertEquals("3_on", PortableEnergyCellProperty.stateFor(cap * 3 / 4, cap, true));
        assertEquals("4_off", PortableEnergyCellProperty.stateFor(cap * 3 / 4 + 1, cap, false));
        assertEquals("4_on", PortableEnergyCellProperty.stateFor(cap, cap, true));
    }

    @Test
    void pressurizedCanisterStateBucketsEmptyLockedAndFillLevels() {
        int cap = PressurizedCanisterItem.CAPACITY;
        assertEquals("empty", PressurizedCanisterVisuals.stateFor(new PressurizedCanisterData.State.Empty(), cap));
        assertEquals("locked", PressurizedCanisterVisuals.stateFor(new PressurizedCanisterData.State.Locked(), cap));
        assertEquals("1", PressurizedCanisterVisuals.stateFor(
                new PressurizedCanisterData.State.Matter(BuiltinChemistry.HYDROGEN, 1), cap));
        assertEquals("1", PressurizedCanisterVisuals.stateFor(
                new PressurizedCanisterData.State.Matter(BuiltinChemistry.HYDROGEN, cap / 4), cap));
        assertEquals("2", PressurizedCanisterVisuals.stateFor(
                new PressurizedCanisterData.State.Matter(BuiltinChemistry.WATER, cap / 4 + 1), cap));
        assertEquals("3", PressurizedCanisterVisuals.stateFor(
                new PressurizedCanisterData.State.Fluid(Identifier.withDefaultNamespace("water"), cap * 3 / 4), cap));
        assertEquals("4", PressurizedCanisterVisuals.stateFor(
                new PressurizedCanisterData.State.Fluid(Identifier.withDefaultNamespace("lava"), cap), cap));
    }

    @Test
    void canisterColorsDistinguishCommonSubstancesAndFluids() {
        var registry = BuiltinChemistry.create();
        int hydrogen = SubstanceIcon.canisterColor(registry, BuiltinChemistry.HYDROGEN);
        int water = SubstanceIcon.canisterColor(registry, BuiltinChemistry.WATER);
        int chlorine = SubstanceIcon.canisterColor(registry, new SubstanceKey(SubstanceId.parse("rematter:chlorine"), Phase.GAS));
        assertEquals(UiPalette.SUBSTANCE_HYDROGEN, hydrogen);
        assertEquals(UiPalette.FLUID_WATER, water);
        assertEquals(UiPalette.SUBSTANCE_CHLORINE, chlorine);
        assertNotEquals(hydrogen, chlorine);
        assertNotEquals(water, chlorine);

        int vanillaWater = PressurizedCanisterVisuals.curatedFluidColor(Identifier.withDefaultNamespace("water"));
        int vanillaLava = PressurizedCanisterVisuals.curatedFluidColor(Identifier.withDefaultNamespace("lava"));
        assertEquals(UiPalette.FLUID_WATER, vanillaWater);
        assertEquals(UiPalette.FLUID_LAVA, vanillaLava);
        assertNotEquals(vanillaWater, vanillaLava);

        int moddedA = PressurizedCanisterVisuals.deterministicFluidHue(Identifier.fromNamespaceAndPath("example", "coolant"));
        int moddedB = PressurizedCanisterVisuals.deterministicFluidHue(Identifier.fromNamespaceAndPath("example", "fuel"));
        assertEquals(0xff, (moddedA >>> 24) & 0xff);
        assertEquals(moddedA, PressurizedCanisterVisuals.deterministicFluidHue(Identifier.fromNamespaceAndPath("example", "coolant")));
        assertNotEquals(moddedA, moddedB);
    }
}
