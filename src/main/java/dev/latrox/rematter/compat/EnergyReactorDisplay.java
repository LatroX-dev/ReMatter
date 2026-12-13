package dev.latrox.rematter.compat;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.Quantities;
import dev.latrox.rematter.content.EnergyReactorFuelData;
import dev.latrox.rematter.content.EnergyReactorRecipes;
import dev.latrox.rematter.content.generation.CrystalFuelData;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Shared EMI/JEI display model for Energy Reactor fuel routes and optional Coolant Overdrive. */
public record EnergyReactorDisplay(Identifier recipeId, Component title, List<ChemistryViewer.Matter> matterInputs,
                                   List<ItemInput> itemInputs, long fePerCorePerTick, long cooledFePerCorePerTick,
                                   boolean coolantEntry, Component consumptionSummary, Component outputSummary, Component note) {
    public record ItemInput(Item item, int count) {
        public ItemStack stack() { return new ItemStack(item, count); }
    }

    public EnergyReactorDisplay {
        matterInputs = List.copyOf(matterInputs);
        itemInputs = List.copyOf(itemInputs);
    }

    public List<ItemStack> itemInputStacks() {
        return itemInputs.stream().map(ItemInput::stack).toList();
    }

    public static Identifier matterRecipeId(String id) {
        // Preserve existing IDs and distinguish a namespaced fuel from a literal slash in a custom path.
        String path = id.indexOf(':') < 0 ? "matter/" + id
                : "matter_namespaced/" + id.replace("_", "__").replace(":", "_c");
        return Identifier.fromNamespaceAndPath("rematter", "/energy_reactor/" + path);
    }

    public static List<EnergyReactorDisplay> entries(ChemistryRegistry registry) {
        return entries(registry, CrystalFuelData.fuels(), false);
    }

    public static List<EnergyReactorDisplay> entries(ChemistryRegistry registry, Map<String, CrystalFuelData.Fuel> fuels) {
        return entries(registry, fuels, false);
    }

    /**
     * Builds all active Energy Reactor viewer routes. When {@code authoritative} is true and {@code fuels} is empty,
     * the Matrix Crystal mode is omitted instead of falling back to the 9 default crystals.
     */
    public static List<EnergyReactorDisplay> entries(ChemistryRegistry registry,
                                                     Map<String, CrystalFuelData.Fuel> fuels,
                                                     boolean authoritative) {
        var list = new ArrayList<EnergyReactorDisplay>();
        // 1. Matter fuels
        for (var fuel : EnergyReactorFuelData.clientFuels()) {
            var matters = fuel.inputsPerCorePerTick().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .map(e -> new ChemistryViewer.Matter(e.getKey(), e.getValue()))
                    .toList();
            long cooledFe = EnergyReactorRecipes.effectiveOutputPerTick(fuel.fePerCorePerTick(), 1, 0, EnergyReactorRecipes.MAX_FLUX, true);
            list.add(new EnergyReactorDisplay(
                    matterRecipeId(fuel.id()),
                    Component.translatable("gui.rematter.energy_reactor.fuel." + fuel.id()),
                    matters, List.of(), fuel.fePerCorePerTick(), cooledFe, false,
                    Component.translatable("gui.rematter.energy_reactor.per_core_tick"),
                    Component.translatable("gui.rematter.energy_reactor.output_rate", Quantities.compact(fuel.fePerCorePerTick()), Quantities.compact(cooledFe)),
                    Component.translatable("gui.rematter.energy_reactor.note_matter")));
        }
        // 2. Primal Matter fuel
        var primalKey = new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID);
        if (registry.isKnown(primalKey)) {
            long cooledFe = EnergyReactorRecipes.effectiveOutputPerTick(EnergyReactorRecipes.PRIMAL_FE_PER_CORE, 1, 0, EnergyReactorRecipes.MAX_FLUX, true);
            list.add(new EnergyReactorDisplay(
                    Identifier.fromNamespaceAndPath("rematter", "/energy_reactor/primal"),
                    Component.translatable("gui.rematter.energy_reactor.fuel.primal"),
                    List.of(new ChemistryViewer.Matter(primalKey, EnergyReactorRecipes.PRIMAL_UR_PER_CORE_PER_TICK)),
                    List.of(), EnergyReactorRecipes.PRIMAL_FE_PER_CORE, cooledFe, false,
                    Component.translatable("gui.rematter.energy_reactor.per_core_tick"),
                    Component.translatable("gui.rematter.energy_reactor.output_rate", Quantities.compact(EnergyReactorRecipes.PRIMAL_FE_PER_CORE), Quantities.compact(cooledFe)),
                    Component.translatable("gui.rematter.energy_reactor.note_primal")));
        }
        // 3. Matrix Crystal fuel mode (omitted when the server authoritatively disabled all crystal fuels)
        var crystalInputs = new ArrayList<ItemInput>();
        if (fuels != null && !fuels.isEmpty()) {
            var sortedFuels = fuels.values().stream()
                    .sorted(Comparator.comparingLong((CrystalFuelData.Fuel f) -> f.energy() / f.count())
                            .thenComparing(CrystalFuelData.Fuel::itemId))
                    .toList();
            for (var fuel : sortedFuels) {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(fuel.itemId()));
                if (item != Items.AIR) crystalInputs.add(new ItemInput(item, fuel.count()));
            }
        } else if (!authoritative) {
            var fallbackIds = CrystalFuelData.ALLOWED.stream()
                    .sorted(Comparator.comparing((String id) -> !id.equals("rematter:matrix_crystal")).thenComparing(id -> id))
                    .toList();
            for (String id : fallbackIds) {
                Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
                if (item != Items.AIR) crystalInputs.add(new ItemInput(item, 1));
            }
        }
        if (!crystalInputs.isEmpty()) {
            long cooledCrystal = EnergyReactorRecipes.effectiveOutputPerTick(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, 1, 0, EnergyReactorRecipes.MAX_FLUX, true);
            list.add(new EnergyReactorDisplay(
                    Identifier.fromNamespaceAndPath("rematter", "/energy_reactor/crystal"),
                    Component.translatable("gui.rematter.energy_reactor.fuel.crystal"),
                    List.of(), crystalInputs,
                    EnergyReactorRecipes.CRYSTAL_FE_PER_CORE, cooledCrystal, false,
                    Component.translatable("gui.rematter.energy_reactor.crystal_input"),
                    Component.translatable("gui.rematter.energy_reactor.output_rate", Quantities.compact(EnergyReactorRecipes.CRYSTAL_FE_PER_CORE), Quantities.compact(cooledCrystal)),
                    Component.translatable("gui.rematter.energy_reactor.note_crystal")));
        }
        // 4. Optional Coolant Overdrive (Water +20%/-15% vs Nitrogen Gas/Liquid Cryo Overdrive +30%/-20%)
        for (var coolant : List.of(EnergyReactorRecipes.WATER_COOLANT, EnergyReactorRecipes.NITROGEN_COOLANT, EnergyReactorRecipes.LIQUID_NITROGEN_COOLANT)) {
            if (!registry.isKnown(coolant)) continue;
            var tier = EnergyReactorRecipes.CoolantTier.fromKey(coolant);
            String coolantSuffix = coolant.id().path() + (coolant.phase() == Phase.LIQUID && tier == EnergyReactorRecipes.CoolantTier.NITROGEN ? "_liquid" : "");
            list.add(new EnergyReactorDisplay(
                    Identifier.fromNamespaceAndPath("rematter", "/energy_reactor/coolant/" + coolantSuffix),
                    Component.translatable(tier == EnergyReactorRecipes.CoolantTier.NITROGEN
                            ? "gui.rematter.energy_reactor.coolant_nitrogen_title"
                            : "gui.rematter.energy_reactor.coolant_water_title"),
                    List.of(new ChemistryViewer.Matter(coolant, EnergyReactorRecipes.COOLANT_PER_CORE_PER_TICK)),
                    List.of(), 0L, 0L, true,
                    Component.translatable("gui.rematter.energy_reactor.per_core_tick"),
                    Component.translatable("gui.rematter.energy_reactor.coolant_bonus",
                            tier.outputBonusPercent(), tier.fuelDiscountPercent()),
                    Component.translatable("gui.rematter.energy_reactor.note_coolant")));
        }
        return List.copyOf(list);
    }
}
