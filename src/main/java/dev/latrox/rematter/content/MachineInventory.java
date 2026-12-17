package dev.latrox.rematter.content;

import java.util.List;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;

/** Item storage, equipment side effects and safe cell mounting across container and automation operations. */
final class MachineInventory {
    private final MachineBlockEntity machine;
    private NonNullList<ItemStack> items;
    final MachineCellBays bays;
    int preparationRecoveryMask;

    MachineInventory(MachineBlockEntity machine) {
        this.machine = machine;
        resetItems();
        bays = new MachineCellBays(machine.kind(), this::stack, machine::touchObservations, machine::setChanged);
    }

    void resetItems() {
        items = NonNullList.withSize(MachineCellAccess.inventorySize(machine.kind()), ItemStack.EMPTY);
    }

    List<ItemStack> snapshot() {
        return List.copyOf(items);
    }

    void restore(List<ItemStack> stacks) {
        for (int i = 0; i < Math.min(items.size(), stacks.size()); i++) items.set(i, stacks.get(i));
        // Migrate legacy compact Efficiency Upgrades from the shared slot 2 into the dedicated Efficiency slot 10.
        if (!IndustrialStructure.isIndustrial(machine.kind()) && MachineEnergyPolicy.supportsUpgrades(machine.kind())
                && items.get(MachineCellAccess.SPEED_SLOT).is(ModContent.EFFICIENCY_UPGRADE.get())
                && items.get(MachineCellAccess.EFFICIENCY_SLOT).isEmpty()) {
            items.set(MachineCellAccess.EFFICIENCY_SLOT, items.get(MachineCellAccess.SPEED_SLOT));
            items.set(MachineCellAccess.SPEED_SLOT, ItemStack.EMPTY);
        }
    }

    boolean tryInstallUpgrade(Player player, ItemStack held) {
        return MachineEquipment.tryInstallUpgrade(machine, items, player, held);
    }

    boolean hasAnchorUpgrade() {
        return items.size() > MachineCellAccess.ANCHOR_SLOT
                && items.get(MachineCellAccess.ANCHOR_SLOT).is(ModContent.ANCHOR_UPGRADE.get());
    }

    int recoveryMask() {
        return (recoverySlot(3) ? 8 : 0) | (recoverySlot(4) ? 16 : 0);
    }

    boolean recoverySlot(int slot) {
        int bit = 1 << slot;
        if ((preparationRecoveryMask & bit) == 0) return false;
        if (!stack(slot).isEmpty() || TransferState.hasOpenTransaction()) return true;
        preparationRecoveryMask &= ~bit;
        return false;
    }

    void addRecoveryOutputs(int mask) {
        preparationRecoveryMask |= mask & 24;
        machine.setChanged();
    }

    ItemStack stack(int slot) { return items.get(slot); }

    void putStack(int slot, ItemStack stack) {
        if (items.get(slot).isEmpty()) preparationRecoveryMask &= ~(1 << slot);
        items.set(slot, stack);
    }

    boolean canRemoveCell() {
        for (int slot : machine.cellSlots()) if (!canRemoveCell(slot)) return false;
        return true;
    }

    boolean canRemoveCell(int slot) {
        int bay = MachineCellAccess.bayForSlot(machine.kind(), slot);
        if (bay < 0) return true;
        var stack = items.get(slot);
        // Splitting a malformed stack would duplicate the same portable contents into both pieces.
        if (!stack.isEmpty() && MachineCellAccess.isMountableBayCell(stack) && stack.getCount() != 1) return false;
        return bays.canRemove(bay);
    }

    boolean prepareCellRemoval(int slot) {
        if (!canRemoveCell(slot)) return false;
        int bay = MachineCellAccess.bayForSlot(machine.kind(), slot);
        if (bay >= 0) bays.flush(bay);
        return true;
    }

    private void mountCell(int slot) {
        int bay = MachineCellAccess.bayForSlot(machine.kind(), slot);
        if (bay < 0) return;
        bays.mount(bay);
        machine.touchObservations();
        if (machine.getLevel() != null) {
            machine.getLevel().invalidateCapabilities(machine.getBlockPos());
            machine.sendClientUpdateNow();
        }
        machine.setChanged();
    }

    void detachForConsolidation() {
        bays.flush();
        bays.unmountAll();
    }

    void remountAfterConsolidation(boolean publish) {
        bays.mountAll();
        if (!publish) return;
        machine.touchObservations();
        if (machine.getLevel() != null) {
            machine.getLevel().invalidateCapabilities(machine.getBlockPos());
            machine.sendClientUpdateNow();
        }
        machine.setChanged();
    }

    boolean applyBayCellPartition(Player player, int slot, CellPartitionData.Spec spec) {
        if (!(machine.getLevel() instanceof ServerLevel) || !machine.networkLive() || player.isSpectator() || !machine.canAccess(player)
                || TransferState.hasOpenTransaction() || !MachineCellAccess.isCellSlot(machine.kind(), slot)
                || !prepareCellRemoval(slot)) {
            return false;
        }
        ItemStack stack = items.get(slot);
        if (!ConfigurationCardData.applyCellPartition(stack, spec)) {
            mountCell(slot);
            return false;
        }
        mountCell(slot);
        return true;
    }

    int getContainerSize() { return items.size(); }

    boolean isEmpty() { return items.stream().allMatch(ItemStack::isEmpty); }

    ItemStack getItem(int index) {
        int bay = MachineCellAccess.bayForSlot(machine.kind(), index);
        if (bay >= 0) bays.flush(bay);
        return items.get(index);
    }

    private void equipmentChanged(int index) {
        if (index == MachineCellAccess.EFFICIENCY_SLOT) {
            machine.syncEnergyCapacity();
            if (machine.kind() == MachineKind.RESONANCE_GENERATOR) machine.extensions().invalidatePassiveEval();
        }
        if (index == MachineCellAccess.ANCHOR_SLOT) machine.syncChunkAnchor();
    }

    ItemStack removeItem(int index, int amount) {
        if (MachineCellAccess.isCellSlot(machine.kind(), index) && !prepareCellRemoval(index)) return ItemStack.EMPTY;
        ItemStack result = ContainerHelper.removeItem(items, index, amount);
        if (!result.isEmpty()) {
            equipmentChanged(index);
            if (MachineCellAccess.isCellSlot(machine.kind(), index)) mountCell(index); else machine.setChanged();
        }
        return result;
    }

    ItemStack removeItemNoUpdate(int index) {
        if (MachineCellAccess.isCellSlot(machine.kind(), index) && !prepareCellRemoval(index)) return ItemStack.EMPTY;
        ItemStack result = ContainerHelper.takeItem(items, index);
        equipmentChanged(index);
        if (MachineCellAccess.isCellSlot(machine.kind(), index)) mountCell(index);
        return result;
    }

    void setItem(int index, ItemStack stack) {
        if (MachineCellAccess.isCellSlot(machine.kind(), index)) {
            if (!prepareCellRemoval(index) || TransferState.hasOpenTransaction()) return;
            if (!stack.isEmpty() && (!MachineCellAccess.isMountableBayCell(stack) || stack.getCount() != 1)) return;
            if (!stack.isEmpty()) {
                for (int slot = 0; slot < items.size(); slot++) {
                    if (slot != index && items.get(slot) == stack) return;
                }
            }
            items.set(index, stack);
            mountCell(index);
            return;
        }
        putStack(index, stack);
        equipmentChanged(index);
        if (index == 0 && machine.kind() == MachineKind.ANALYZER) machine.resetAnalysis();
        stack.limitSize(machine.getMaxStackSize(stack));
        machine.setChanged();
    }

    void setItem(int index, ItemStack stack, boolean insideTransaction) {
        if (MachineCellAccess.isCellSlot(machine.kind(), index)) { setItem(index, stack); return; }
        if (insideTransaction) items.set(index, stack);
        else setItem(index, stack);
    }

    boolean applyRouteFeedSilent(ItemResource resource, int count) {
        if (count <= 0 || !machine.networkLive() || machine.hasUnsupportedData() || machine.networkControlled()
                || recoverySlot(0) || !machine.kind().decomposition()) {
            return false;
        }
        ItemStack probe = resource.toStack(1);
        if (!machine.canPlaceItem(0, probe)) return false;
        ItemStack existing = items.get(0);
        int cap = Math.min(probe.getMaxStackSize(), machine.getMaxStackSize());
        if (existing.isEmpty()) {
            if (count > cap) return false;
            items.set(0, resource.toStack(count));
            return true;
        }
        if (!ItemStack.isSameItemSameComponents(existing, probe)) return false;
        if (count > cap - existing.getCount()) return false;
        ItemStack grown = existing.copy();
        grown.grow(count);
        items.set(0, grown);
        return true;
    }

    void restoreRouteFeedSlotSilent(ItemStack previous) {
        items.set(0, previous.copy());
    }

    void clearContent() {
        for (int slot : machine.cellSlots()) {
            if (!items.get(slot).isEmpty()) return;
        }
        items.clear();
        equipmentChanged(MachineCellAccess.EFFICIENCY_SLOT);
        machine.syncChunkAnchor();
        machine.setChanged();
    }
}
