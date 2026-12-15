package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.ChemicalTankBlockEntity.SLOT_DRAIN;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.SLOT_FILL;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.exactFluidTotal;
import static dev.latrox.rematter.content.ChemicalTankBlockEntity.preservedExactFill;

import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/**
 * In-place, transactional transfers between the two manual container slots and the tank.
 * Canister component changes and tank contents commit together, before comparator callbacks run.
 */
final class TankContainerSlots {
    private final ChemicalTankBlockEntity tank;
    private final List<ItemStack> items;
    private final ResourceHandler<FluidResource> fluidBridge;

    TankContainerSlots(ChemicalTankBlockEntity tank, List<ItemStack> items, ResourceHandler<FluidResource> fluidBridge) {
        this.tank = tank;
        this.items = items;
        this.fluidBridge = fluidBridge;
    }

    private void setSlotInTransaction(int slot, ItemStack updated, TransactionContext tx) {
        var slotJournal = new SnapshotJournal<ItemStack>() {
            @Override protected ItemStack createSnapshot() { return items.get(slot).copy(); }
            @Override protected void revertToSnapshot(ItemStack previous) { items.set(slot, previous); }
            @Override protected void onRootCommit(ItemStack original) { tank.setChanged(); }
        };
        slotJournal.updateSnapshots(tx);
        items.set(slot, updated);
    }

    static boolean isContainerItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.getItem() instanceof PressurizedCanisterItem) return true;
        if (ItemAccess.forStack(stack).getCapability(Capabilities.Fluid.ITEM) != null) return true;
        return GasExternalBridge.isChemicalItem(stack);
    }

    /** True iff {@code stack} currently holds liquid, gas, or chemical contents (used for smart Shift-Click routing). */
    static boolean hasContainerContents(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            return PressurizedCanisterItem.storedAmount(stack) > 0;
        }
        var fluidCap = ItemAccess.forStack(stack).getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            for (int i = 0; i < fluidCap.size(); i++) {
                if (!fluidCap.getResource(i).isEmpty() && fluidCap.getAmountAsLong(i) > 0L) return true;
            }
        }
        return GasExternalBridge.hasChemicalContents(stack);
    }

    void tick() {
        if (tank.locked()) return;
        long rate = Math.max(4_000L, tank.networkRatePerTick());
        processDrainSlot(rate);
        processFillSlot(rate);
    }

    private void processDrainSlot(long rate) {
        ItemStack stack = items.get(SLOT_DRAIN);
        if (stack.isEmpty() || stack.getCount() != 1 || (!tank.voidExcess() && tank.storedAmount() >= tank.capacity())) return;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            drainCanister(stack, rate);
            return;
        }
        var wrapper = VanillaContainerWrapper.of(tank);
        var slotAccess = ItemAccess.forHandlerIndexStrict(wrapper, SLOT_DRAIN);
        var fluidCap = slotAccess.getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            int maxMb = (int) Math.min(Integer.MAX_VALUE, rate);
            for (int i = 0; i < fluidCap.size(); i++) {
                FluidResource res = fluidCap.getResource(i);
                if (res.isEmpty() || fluidCap.getAmountAsLong(i) <= 0L) continue;
                int simPull;
                try (var sim = Transaction.openRoot()) { simPull = fluidCap.extract(res, maxMb, sim); }
                if (simPull <= 0) continue;
                int simPush;
                try (var sim = Transaction.openRoot()) { simPush = fluidBridge.insert(0, res, simPull, sim); }
                if (simPush <= 0) continue;
                try (var tx = Transaction.openRoot()) {
                    int pulled = fluidCap.extract(res, simPush, tx);
                    if (pulled <= 0) continue;
                    int pushed = fluidBridge.insert(0, res, pulled, tx);
                    if (pushed == pulled) {
                        tx.commit();
                        return;
                    }
                }
            }
        }
        if (GasExternalBridge.isChemicalItem(stack)) {
            try (var tx = Transaction.openRoot()) {
                long moved = GasExternalBridge.drainChemicalItem(slotAccess, tank, rate, tx);
                if (moved > 0L) tx.commit();
            }
        }
    }

    private void drainCanister(ItemStack stack, long rate) {
        var state = PressurizedCanisterData.read(stack);
        if (state instanceof PressurizedCanisterData.State.Matter matter && matter.amount() > 0) {
            long req = tank.voidExcess()
                    ? Math.min(matter.amount(), rate)
                    : Math.min(Math.min(matter.amount(), rate), tank.capacity() - tank.storedAmount());
            if (req <= 0L || !tank.acceptsSubstance(matter.key())) return;
            try (var tx = Transaction.openRoot()) {
                long moved = tank.insertSubstance(matter.key(), req, tx);
                if (moved > 0L) {
                    ItemStack updated = stack.copy();
                    int rem = matter.amount() - (int) moved;
                    if (rem <= 0) PressurizedCanisterData.writeEmpty(updated);
                    else PressurizedCanisterData.writeMatter(updated, matter.key(), rem);
                    setSlotInTransaction(SLOT_DRAIN, updated, tx);
                    tx.commit();
                }
            }
        } else if (state instanceof PressurizedCanisterData.State.Fluid fluidState && fluidState.amount() > 0) {
            if (!BuiltInRegistries.FLUID.containsKey(fluidState.fluidId())) return;
            Fluid f = BuiltInRegistries.FLUID.getValue(fluidState.fluidId());
            if (f == Fluids.EMPTY) return;
            FluidResource res = FluidResource.of(f);
            int req = (int) Math.min(Math.min(fluidState.amount(), rate), Integer.MAX_VALUE);
            if (req <= 0) return;
            try (var tx = Transaction.openRoot()) {
                int moved = fluidBridge.insert(0, res, req, tx);
                if (moved > 0) {
                    ItemStack updated = stack.copy();
                    int rem = fluidState.amount() - moved;
                    if (rem <= 0) PressurizedCanisterData.writeEmpty(updated);
                    else PressurizedCanisterData.writeFluid(updated, fluidState.fluidId(), rem);
                    setSlotInTransaction(SLOT_DRAIN, updated, tx);
                    tx.commit();
                }
            }
        }
    }

    private void processFillSlot(long rate) {
        ItemStack stack = items.get(SLOT_FILL);
        if (stack.isEmpty() || stack.getCount() != 1 || tank.storedAmount() <= 0L) return;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            fillCanister(stack, rate);
            return;
        }
        var wrapper = VanillaContainerWrapper.of(tank);
        var slotAccess = ItemAccess.forHandlerIndexStrict(wrapper, SLOT_FILL);
        var fluidCap = slotAccess.getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null && fillFluid(slotAccess, fluidCap, rate)) return;
        if (GasExternalBridge.isChemicalItem(stack)) {
            try (var tx = Transaction.openRoot()) {
                long moved = GasExternalBridge.fillChemicalItem(slotAccess, tank, rate, tx);
                if (moved > 0L) tx.commit();
            }
        }
    }

    private void fillCanister(ItemStack stack, long rate) {
        int canCap = PressurizedCanisterItem.capacity(stack);
        var state = PressurizedCanisterData.read(stack);
        if (state instanceof PressurizedCanisterData.State.Locked) return;
        SubstanceKey sub = tank.storedSubstance();
        FluidResource curFluid = tank.storedFluid();
        if (sub != null) {
            if (!PressurizedCanisterData.validMatter(sub)) return;
            int curAmt = 0;
            if (state instanceof PressurizedCanisterData.State.Matter m) {
                if (!sub.equals(m.key())) return;
                curAmt = m.amount();
            } else if (!(state instanceof PressurizedCanisterData.State.Empty)) {
                return;
            }
            long req = Math.min(Math.min(canCap - curAmt, rate), tank.storedAmount());
            if (req <= 0L) return;
            try (var tx = Transaction.openRoot()) {
                long moved = tank.extractSubstance(sub, req, tx);
                if (moved > 0L) {
                    ItemStack updated = stack.copy();
                    PressurizedCanisterData.writeMatter(updated, sub, curAmt + (int) moved);
                    setSlotInTransaction(SLOT_FILL, updated, tx);
                    tx.commit();
                }
            }
        } else if (!curFluid.isEmpty() && curFluid.isComponentsPatchEmpty()) {
            Identifier fluidId = BuiltInRegistries.FLUID.getKey(curFluid.getFluid());
            if (fluidId == null) return;
            int curAmt = 0;
            if (state instanceof PressurizedCanisterData.State.Fluid f) {
                if (!fluidId.equals(f.fluidId())) return;
                curAmt = f.amount();
            } else if (!(state instanceof PressurizedCanisterData.State.Empty)) {
                return;
            }
            int req = (int) Math.min(Math.min(canCap - curAmt, rate), tank.storedAmount());
            if (req <= 0) return;
            try (var tx = Transaction.openRoot()) {
                int moved = fluidBridge.extract(0, curFluid, req, tx);
                if (moved > 0) {
                    ItemStack updated = stack.copy();
                    PressurizedCanisterData.writeFluid(updated, fluidId, curAmt + moved);
                    setSlotInTransaction(SLOT_FILL, updated, tx);
                    tx.commit();
                }
            }
        }
    }

    private boolean fillFluid(ItemAccess slotAccess, ResourceHandler<FluidResource> fluidCap, long rate) {
        FluidResource resource = fluidBridge.getResource(0);
        if (resource.isEmpty()) return false;
        int limit = (int) Math.min(Integer.MAX_VALUE, rate);
        int available;
        try (var sim = Transaction.openRoot()) {
            available = fluidBridge.extract(0, resource, limit, sim);
        }
        if (available <= 0) return false;
        int accepted;
        try (var sim = Transaction.openRoot()) {
            accepted = fluidCap.insert(resource, available, sim);
        }
        if (accepted <= 0) return false;
        var before = exactFluidTotal(fluidCap, resource);
        if (before == null) return false;
        try (var tx = Transaction.openRoot()) {
            int pulled = fluidBridge.extract(0, resource, accepted, tx);
            if (pulled <= 0 || fluidCap.insert(resource, pulled, tx) != pulled) return false;
            // Filling may have replaced the item, so always query the resulting capability again.
            var after = exactFluidTotal(slotAccess.getCapability(Capabilities.Fluid.ITEM), resource);
            if (!preservedExactFill(before, after, pulled)) return false;
            tx.commit();
            return true;
        }
    }
}
