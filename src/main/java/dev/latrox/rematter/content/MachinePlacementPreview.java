package dev.latrox.rematter.content;

import dev.latrox.rematter.content.preparation.PreparationInput;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.content.preparation.PreparationTier;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.network.ClientChemistry;
import dev.latrox.rematter.primal.PrimalCellItem;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.primal.PrimalContent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipePropertySet;

/** Predicts menu placement from the synced view. The server checks its actual inventory. */
final class MachinePlacementPreview {
    private MachinePlacementPreview() {}

    static boolean accepts(MachineMenu menu, Container inventory, Player player, int slot, ItemStack stack) {
        var snapshot = menu.snapshot();
        if (snapshot.containerId() != menu.containerId) return false;
        var kind = menu.kind();
        if (snapshot.networkControlled() && !MachineBlockEntity.isNetworkWorkEquipmentSlot(kind, slot)) return false;
        if (menu.diskRole() && slot == 0) return MachineCellAccess.isMountableBayCell(stack) && stack.getCount() == 1;
        switch (slot) {
            case MachineCellAccess.EFFICIENCY_SLOT, MachineCellAccess.PARALLEL_SLOT,
                    MachineCellAccess.MASS_COMPRESSION_SLOT, MachineCellAccess.ANCHOR_SLOT -> {
                return MachineInputPolicy.upgradeSlotFor(kind, stack) == slot;
            }
            case MachineCellAccess.PRIMAL_SLOT -> {
                return MachineCellAccess.hasPrimalSlot(kind) && stack.getItem() instanceof PrimalCellItem;
            }
            case MachineCellAccess.DISCOVERY_SLOT -> {
                return switch (kind) {
                    case ANALYZER -> stack.is(PrimalContent.DISCOVERY_LENS.get());
                    case REACTOR, INDUSTRIAL_REACTOR ->
                            MachineBlockEntity.isChemistryCatalyst(stack, ClientChemistry.current());
                    case TRANSMUTATION_REACTOR ->
                            stack.is(ModContent.PARTICLE_RESONATOR.get()) || stack.is(PrimalContent.PRIMAL_MATRIX_CORE.get());
                    case PRIMAL_REACTOR -> PrimalReactorRecipes.isSeed(stack);
                    default -> false;
                };
            }
        }
        if (kind.isEnergyMatrix()) {
            return stack.getCount() == 1 && switch (slot) {
                case 0 -> EnergyCubeBlockEntity.dischargeable(stack);
                case 1 -> EnergyCubeBlockEntity.chargeable(stack);
                default -> false;
            };
        }
        if (slot == 1 && kind.hasChargeSlot()) return stack.getCount() == 1 && EnergyCubeBlockEntity.chargeable(stack);
        if (slot == 0 && (kind == MachineKind.ANALYZER || kind == MachineKind.PRIMAL_CONVERTER)
                && (stack.getItem() instanceof PrimalCellItem || PrimalCells.sourceUnits(stack) > 0)) return true;
        var extras = menu.extras();
        if (slot == 0 && (kind.crystalGenerator() || kind.isEnergyReactor())) {
            return stack.getComponentsPatch().isEmpty() && extras.has("fuelIds")
                    && extras.getAsJsonArray("fuelIds").asList().stream()
                            .anyMatch(value -> value.getAsString().equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString()));
        }
        if (slot == MachineCellAccess.SPEED_SLOT) return MachineInputPolicy.acceptsUpgrade(kind, stack);

        boolean preparation = PreparationTier.isPreparation(kind) && (slot == 0 || slot == 3 || slot == 4);
        if (preparation) {
            int recoveryMask = extras.has("recoveryMask") ? extras.get("recoveryMask").getAsInt() : 0;
            if ((recoveryMask & ((1 << 3) | (1 << 4))) != 0 || (recoveryMask & (1 << slot)) != 0) return false;
            if (kind == MachineKind.INDUSTRIAL_PREPARATOR && extras.has("assay") && extras.get("assay").getAsBoolean()) {
                var chemistry = ClientChemistry.current();
                return slot == 0 && PassiveItemComponents.hasOnlyPassiveComponents(stack, chemistry)
                        && MachineOperations.profile(chemistry, stack) != null;
            }
        }
        if (MachineInputPolicy.accepts(kind, slot, stack,
                new PreparationInput(inventory.getItem(0), inventory.getItem(3), inventory.getItem(4)),
                ClientChemistry.current(),
                PreparationRecipes.clientRecipes().stream()
                        .filter(entry -> kind != MachineKind.INDUSTRIAL_PREPARATOR
                                || snapshot.structure().formed() && entry.minPrecision() <= snapshot.structure().separation())
                        .toList())) return true;
        return preparation && kind == MachineKind.SINTER_FURNACE && slot == 0 && !stack.isEmpty()
                && PassiveItemComponents.hasOnlyPassiveComponents(stack, ClientChemistry.current())
                && player.level().recipeAccess().propertySet(RecipePropertySet.FURNACE_INPUT).test(stack);
    }
}
