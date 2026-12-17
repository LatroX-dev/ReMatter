package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.ProcessType;
import dev.latrox.rematter.content.generation.CrystalFuelData;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.primal.PrimalCellItem;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Physical upgrade and catalyst slots, including the narrower rules for network workers. */
final class MachineEquipment {
    private MachineEquipment() {}

    static int speedUpgradeCount(MachineBlockEntity machine) {
        if (!MachineEnergyPolicy.supportsUpgrades(machine.kind()) || machine.getContainerSize() <= MachineCellAccess.SPEED_SLOT) return 0;
        ItemStack stack = machine.stack(MachineCellAccess.SPEED_SLOT);
        return stack.is(ModContent.SPEED_UPGRADE.get()) ? Math.clamp(stack.getCount(), 0, MachineEnergyPolicy.MAX_UPGRADES) : 0;
    }

    static int efficiencyUpgradeCount(MachineBlockEntity machine) {
        if (!MachineEnergyPolicy.supportsEfficiencyUpgrade(machine.kind()) || machine.getContainerSize() <= MachineCellAccess.EFFICIENCY_SLOT) return 0;
        ItemStack stack = machine.stack(MachineCellAccess.EFFICIENCY_SLOT);
        return stack.is(ModContent.EFFICIENCY_UPGRADE.get()) ? Math.clamp(stack.getCount(), 0, MachineEnergyPolicy.MAX_UPGRADES) : 0;
    }

    static int parallelUpgradeCount(MachineBlockEntity machine) {
        if (!IndustrialStructure.isIndustrial(machine.kind()) || machine.getContainerSize() <= MachineCellAccess.PARALLEL_SLOT) return 0;
        ItemStack stack = machine.stack(MachineCellAccess.PARALLEL_SLOT);
        return stack.is(ModContent.PARALLEL_UPGRADE.get()) ? Math.clamp(stack.getCount(), 0, 3) : 0;
    }

    /** Return true if the held item was handled, including an incompatible or full slot. */
    static boolean tryInstallUpgrade(MachineBlockEntity machine, List<ItemStack> items, Player player, ItemStack held) {
        if (!machine.networkLive() || machine.hasUnsupportedData() || !MachineInputPolicy.isUpgradeItem(held)) return false;
        int slot = MachineInputPolicy.upgradeSlotFor(machine.kind(), held);
        if (slot < 0) {
            player.sendOverlayMessage(Component.translatable("message.rematter.upgrade.unsupported", held.getHoverName()));
            return true;
        }
        int limit = MachineInputPolicy.upgradeSlotLimit(machine.kind(), slot);
        ItemStack current = items.get(slot);
        if (!current.isEmpty() && !ItemStack.isSameItemSameComponents(current, held)) {
            player.sendOverlayMessage(Component.translatable("message.rematter.upgrade.unsupported", held.getHoverName()));
            return true;
        }
        if (current.getCount() >= limit) {
            player.sendOverlayMessage(Component.translatable("message.rematter.upgrade.full", held.getHoverName(), current.getCount(), limit));
            return true;
        }
        if (current.isEmpty()) items.set(slot, held.copyWithCount(1));
        else current.grow(1);
        if (!player.hasInfiniteMaterials()) held.shrink(1);
        machine.syncEnergyCapacity();
        if (slot == MachineCellAccess.EFFICIENCY_SLOT && machine.kind() == MachineKind.RESONANCE_GENERATOR) machine.extensions().invalidatePassiveEval();
        if (slot == MachineCellAccess.ANCHOR_SLOT) machine.syncChunkAnchor();
        machine.setChanged();
        ModSounds.play(machine.getLevel(), machine.getBlockPos(), ModSounds.PORT_CYCLE);
        player.sendOverlayMessage(Component.translatable("message.rematter.upgrade.installed",
                held.getHoverName(), items.get(slot).getCount(), limit));
        return true;
    }

    static String installedCatalystId(MachineBlockEntity machine) {
        ItemStack focus = machine.stack(MachineCellAccess.DISCOVERY_SLOT);
        return focus.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(focus.getItem()).toString();
    }

    static boolean hasCatalyst(MachineBlockEntity machine, String required) {
        if (required == null || required.isEmpty()) return true;
        ItemStack focus = machine.stack(MachineCellAccess.DISCOVERY_SLOT);
        if (focus.isEmpty()) return false;
        String id = BuiltInRegistries.ITEM.getKey(focus.getItem()).toString();
        return id.equals(required) || "rematter:particle_resonator".equals(required)
                && focus.is(PrimalContent.PRIMAL_MATRIX_CORE.get());
    }

    static boolean isChemistryCatalyst(ItemStack stack, ChemistryRegistry registry) {
        if (stack.isEmpty()) return false;
        if (stack.is(ModContent.PLATINUM_CATALYST.get()) || stack.is(ModContent.NICKEL_CATALYST.get())) return true;
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        return registry.processes().stream()
                .anyMatch(p -> p.type() != ProcessType.TRANSMUTATION && id.equals(p.catalyst()));
    }

    static boolean isNetworkWorkEquipmentSlot(MachineKind kind, int slot) {
        if (slot == 2 || slot == MachineCellAccess.EFFICIENCY_SLOT || slot == MachineCellAccess.PARALLEL_SLOT
                || slot == MachineCellAccess.MASS_COMPRESSION_SLOT || slot == MachineCellAccess.ANCHOR_SLOT) {
            return true;
        }
        return slot == MachineCellAccess.DISCOVERY_SLOT
                && (kind == MachineKind.REACTOR || kind == MachineKind.INDUSTRIAL_REACTOR || kind == MachineKind.TRANSMUTATION_REACTOR);
    }

    private static boolean validCatalystEquipment(MachineKind kind, ItemStack stack, ChemistryRegistry registry) {
        if (stack.isEmpty()) return true;
        if (stack.getCount() != 1) return false;
        if (kind == MachineKind.REACTOR || kind == MachineKind.INDUSTRIAL_REACTOR) return isChemistryCatalyst(stack, registry);
        if (kind == MachineKind.TRANSMUTATION_REACTOR) {
            return stack.is(ModContent.PARTICLE_RESONATOR.get())
                    || stack.is(PrimalContent.PRIMAL_MATRIX_CORE.get());
        }
        return false;
    }

    static boolean acceptsNetworkWork(MachineBlockEntity machine) {
        if (!machine.networkJobs() || !machine.supportsNetworkJobs() || !machine.networkLive() || !machine.industrialStructureReady()
                || machine.fluids().getAmountAsLong(0) != 0) return false;
        // The interface may borrow an idle worker, never preempt a local or terminal batch.
        if (!machine.networkControlled()) {
            var work = machine.work();
            var state = machine.runState();
            if (machine.hasActiveTerminalStep() || work.ticket != null || work.progress > 0 || work.energyPaid > 0
                    || machine.supportsBatchControl() && state.running()) {
                return false;
            }
        }
        var registry = ReMatter.chemistry();
        for (int slot = 0; slot < machine.getContainerSize(); slot++) {
            ItemStack stack = machine.stack(slot);
            if (stack.isEmpty()) continue;
            if (!isNetworkWorkEquipmentSlot(machine.kind(), slot)) return false;
            if (slot == MachineCellAccess.DISCOVERY_SLOT && !validCatalystEquipment(machine.kind(), stack, registry)) return false;
        }
        return true;
    }

    static boolean accepts(MachineBlockEntity machine, int index, ItemStack stack) {
        MachineKind kind = machine.kind();
        if (machine.hasUnsupportedData() || machine.networkControlled() && !isNetworkWorkEquipmentSlot(kind, index)
                || machine.recoverySlot(index)) return false;
        if (MachineCellAccess.isCellSlot(kind, index)) {
            return MachineCellAccess.isMountableBayCell(stack) && stack.getCount() == 1 && machine.canRemoveCell(index);
        }
        if (index == MachineCellAccess.EFFICIENCY_SLOT) return MachineInputPolicy.acceptsEfficiency(kind, stack);
        if (index == MachineCellAccess.PARALLEL_SLOT) {
            return IndustrialStructure.isIndustrial(kind) && kind.processes() && stack.is(ModContent.PARALLEL_UPGRADE.get())
                    || !IndustrialStructure.isIndustrial(kind) && kind.synthesis() && stack.is(ModContent.PRESSURE_MODULE.get()) && stack.getCount() == 1
                    || kind == MachineKind.DEEP_EXTRACTOR && stack.is(ModContent.EXTRACTION_FOCUS_UPGRADE.get()) && stack.getCount() == 1
                    || kind == MachineKind.DECOMPOSER && stack.is(ModContent.ENRICHMENT_UPGRADE.get()) && stack.getCount() == 1;
        }
        if (index == MachineCellAccess.PRIMAL_SLOT) {
            return MachineCellAccess.hasPrimalSlot(kind) && stack.getItem() instanceof PrimalCellItem && stack.getCount() == 1;
        }
        if (index == MachineCellAccess.DISCOVERY_SLOT) {
            if (stack.getCount() != 1) return false;
            return switch (kind) {
                case ANALYZER -> stack.is(PrimalContent.DISCOVERY_LENS.get());
                case REACTOR, INDUSTRIAL_REACTOR -> isChemistryCatalyst(stack, ReMatter.chemistry());
                case TRANSMUTATION_REACTOR -> stack.is(ModContent.PARTICLE_RESONATOR.get())
                        || stack.is(PrimalContent.PRIMAL_MATRIX_CORE.get());
                case PRIMAL_REACTOR -> PrimalReactorRecipes.isSeed(stack);
                default -> false;
            };
        }
        if (index == MachineCellAccess.MASS_COMPRESSION_SLOT) {
            return (kind == MachineKind.PRIMAL_REACTOR && stack.is(ModContent.MASS_COMPRESSION_UPGRADE.get())
                    || kind == MachineKind.INDUSTRIAL_DECOMPOSER && stack.is(ModContent.ENRICHMENT_UPGRADE.get()))
                    && stack.getCount() == 1;
        }
        if (index == MachineCellAccess.ANCHOR_SLOT) {
            return MachineInputPolicy.acceptsAnchor(kind) && stack.is(ModContent.ANCHOR_UPGRADE.get()) && stack.getCount() == 1;
        }
        if (kind.isEnergyMatrix()) {
            if (index == 0) return stack.getCount() == 1 && EnergyCubeBlockEntity.dischargeable(stack);
            if (index == 1) return stack.getCount() == 1 && EnergyCubeBlockEntity.chargeable(stack);
            return false;
        }
        if (index == 0 && (kind == MachineKind.ANALYZER || kind == MachineKind.PRIMAL_CONVERTER)
                && (stack.getItem() instanceof PrimalCellItem || PrimalCells.sourceUnits(stack) > 0)) return true;
        if (index == 0 && (kind.crystalGenerator() || kind.isEnergyReactor())) {
            return stack.getComponentsPatch().isEmpty()
                    && CrystalFuelData.fuels().containsKey(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
        }
        if (index == 1) return kind.hasChargeSlot() && stack.getCount() == 1 && EnergyCubeBlockEntity.chargeable(stack);
        if (index == 2) return MachineInputPolicy.acceptsUpgrade(kind, stack);
        return machine.operations().acceptsInput(index, stack, ReMatter.chemistry());
    }
}
