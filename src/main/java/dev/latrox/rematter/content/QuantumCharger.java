package dev.latrox.rematter.content;

import dev.latrox.rematter.compat.CuriosSupport;
import java.util.function.ToIntBiFunction;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;

/** Each physical slot belongs to exactly one category. Charging uses the live transactional item access. */
final class QuantumCharger {
    ItemStack item = ItemStack.EMPTY;
    long energy, capacity;

    void clear() { item = ItemStack.EMPTY; energy = capacity = 0; }

    static int group(int index, int selected) {
        if (index < 0) return 0;
        if (index < Inventory.SELECTION_SIZE) {
            return index == selected ? QuantumChargingSlots.MAIN_HAND : QuantumChargingSlots.HOTBAR;
        }
        if (index < Inventory.INVENTORY_SIZE) return QuantumChargingSlots.INVENTORY;
        if (index < Inventory.SLOT_OFFHAND) return QuantumChargingSlots.ARMOR;
        return index == Inventory.SLOT_OFFHAND ? QuantumChargingSlots.OFF_HAND : 0;
    }

    void charge(Player owner, int mask, ToIntBiFunction<EnergyHandler, Integer> feed) {
        if (mask == 0) return;
        var inventory = owner.getInventory();
        var slots = VanillaContainerWrapper.of(inventory);
        for (int i = 0; i < slots.size(); i++) {
            if ((mask & group(i, inventory.getSelectedSlot())) == 0) continue;
            var stack = inventory.getItem(i);
            if (stack.getCount() != 1) continue;
            chargeSlot(stack, ItemAccess.forHandlerIndexStrict(slots, i), feed);
        }
        if ((mask & QuantumChargingSlots.ACCESSORIES) != 0) {
            for (var target : CuriosSupport.energyTargets(owner)) {
                if (target.stack().getCount() == 1) chargeSlot(target.stack(), target.access(), feed);
            }
        }
    }

    private void chargeSlot(ItemStack stack, ItemAccess access, ToIntBiFunction<EnergyHandler, Integer> feed) {
        var sink = access.getCapability(Capabilities.Energy.ITEM);
        if (sink == null) return;
        long stored = Math.max(0, sink.getAmountAsLong());
        long max = sink.getCapacityAsLong();
        if (stored >= max) return;
        int moved = feed.applyAsInt(sink, (int) Math.min(Integer.MAX_VALUE, max - stored));
        if (item.isEmpty() || moved > 0) {
            item = new ItemStack(stack.getItem());
            energy = Math.min(stored + moved, max);
            capacity = max;
        }
    }
}
