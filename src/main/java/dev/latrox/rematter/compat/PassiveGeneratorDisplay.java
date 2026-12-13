package dev.latrox.rematter.compat;

import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Shared JEI/EMI display model explaining environmental conditions and FE/t output for all four passive generators. */
public record PassiveGeneratorDisplay(
        Identifier recipeId,
        MachineKind machine,
        List<ItemStack> referenceBlocks,
        Component outputSummary,
        Component primaryRule,
        Component secondaryRule,
        Component note) {

    public static final List<MachineKind> MACHINES = List.of(
            MachineKind.THERMAL_GRADIENT_GENERATOR,
            MachineKind.PHOTOVOLTAIC_GENERATOR,
            MachineKind.WIND_GENERATOR,
            MachineKind.RESONANCE_GENERATOR);

    public PassiveGeneratorDisplay {
        referenceBlocks = List.copyOf(referenceBlocks);
    }

    public ItemStack generatorStack() {
        return new ItemStack(ModContent.MACHINES.get(machine).get());
    }

    public static List<PassiveGeneratorDisplay> entries() {
        return List.of(
                new PassiveGeneratorDisplay(
                        Identifier.fromNamespaceAndPath("rematter", "/passive_generation/thermal_gradient_generator"),
                        MachineKind.THERMAL_GRADIENT_GENERATOR,
                        List.of(new ItemStack(Items.LAVA_BUCKET), new ItemStack(Items.MAGMA_BLOCK), new ItemStack(Items.BLUE_ICE)),
                        Component.translatable("gui.rematter.passive_gen.rate_range",
                                PassiveGenerators.THERMAL_HEAT_LOW, PassiveGenerators.THERMAL_MAX_NETHER),
                        Component.translatable("gui.rematter.passive_gen.thermal.primary"),
                        Component.translatable("gui.rematter.passive_gen.thermal.secondary"),
                        Component.translatable("gui.rematter.passive_gen.thermal.note")),
                new PassiveGeneratorDisplay(
                        Identifier.fromNamespaceAndPath("rematter", "/passive_generation/photovoltaic_generator"),
                        MachineKind.PHOTOVOLTAIC_GENERATOR,
                        List.of(new ItemStack(Items.GLASS)),
                        Component.translatable("gui.rematter.passive_gen.rate_up_to", PassiveGenerators.SOLAR_PEAK),
                        Component.translatable("gui.rematter.passive_gen.solar.primary"),
                        Component.translatable("gui.rematter.passive_gen.solar.secondary"),
                        Component.translatable("gui.rematter.passive_gen.solar.note")),
                new PassiveGeneratorDisplay(
                        Identifier.fromNamespaceAndPath("rematter", "/passive_generation/wind_generator"),
                        MachineKind.WIND_GENERATOR,
                        List.of(),
                        Component.translatable("gui.rematter.passive_gen.rate_range",
                                PassiveGenerators.WIND_BASE_MIN, PassiveGenerators.WIND_MAX_STORM),
                        Component.translatable("gui.rematter.passive_gen.wind.primary"),
                        Component.translatable("gui.rematter.passive_gen.wind.secondary"),
                        Component.translatable("gui.rematter.passive_gen.wind.note")),
                new PassiveGeneratorDisplay(
                        Identifier.fromNamespaceAndPath("rematter", "/passive_generation/resonance_generator"),
                        MachineKind.RESONANCE_GENERATOR,
                        List.of(
                                new ItemStack(PrimalContent.DEEPSLATE_PRIMAL_ORE_ITEM.get()),
                                new ItemStack(PrimalContent.NETHER_PRIMAL_ORE_ITEM.get()),
                                new ItemStack(PrimalContent.END_PRIMAL_ORE_ITEM.get())),
                        Component.translatable("gui.rematter.passive_gen.rate_range",
                                PassiveGenerators.RESONANCE_PER_ORE, PassiveGenerators.resonanceMaxOreRate(dev.latrox.rematter.content.MachineEnergyPolicy.MAX_UPGRADES)),
                        Component.translatable("gui.rematter.passive_gen.resonance.primary"),
                        Component.translatable("gui.rematter.passive_gen.resonance.secondary"),
                        Component.translatable("gui.rematter.passive_gen.resonance.note"))
        );
    }
}
