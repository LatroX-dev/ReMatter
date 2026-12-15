package dev.latrox.rematter.content;

import dev.latrox.rematter.content.preparation.PreparationTier;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** Dynamic FE capacity and the persistent overflow credit for interrupted work. */
final class MachineEnergyBuffer extends SimpleEnergyHandler {
    private final MachineBlockEntity machine;
    private final ControllerEnergyBudget budget;
    private long refundedWorkEnergy;

    MachineEnergyBuffer(MachineBlockEntity machine, int maxInput) {
        super(MatterLimits.COMPACT_MACHINE_ENERGY, maxInput, 0);
        this.machine = machine;
        budget = new ControllerEnergyBudget(maxInput);
    }

    void syncCapacity(int nextCapacity) { this.capacity = nextCapacity; }

    void setSilent(int amount) {
        capacity = machine.energyCapacity();
        energy = Math.clamp(amount, 0, capacity);
    }

    @Override public long getCapacityAsLong() {
        capacity = machine.energyCapacity();
        return capacity;
    }

    @Override public int insert(int amount, TransactionContext tx) {
        TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || machine.kind().generator() || machine.kind().isEnergyReactor()
                || PreparationTier.manual(machine.kind()) || !machine.industrialStructureReady()) return 0;
        capacity = machine.energyCapacity();
        if (energy >= capacity || refundedWorkEnergy > 0L) return 0;
        return budget.insert(machine.getLevel().getGameTime(), amount, NativeCableEnergy.rate(), tx,
                allowed -> super.insert(allowed, tx));
    }

    @Override protected void onEnergyChanged(int previous) { machine.bufferChanged(); }

    long refunded() { return refundedWorkEnergy; }

    long available() {
        return includingCredit(getAmountAsLong());
    }

    private long includingCredit(long amount) {
        return refundedWorkEnergy > Long.MAX_VALUE - amount ? Long.MAX_VALUE : amount + refundedWorkEnergy;
    }

    void syncCapacity() {
        capacity = machine.energyCapacity();
        if (!TransferState.hasOpenTransaction()) {
            if (getAmountAsLong() > capacity) set(capacity);
            else drainCredit();
        }
    }

    void drainCredit() {
        if (refundedWorkEnergy <= 0L || TransferState.hasOpenTransaction()) return;
        long room = (long) machine.energyCapacity() - getAmountAsLong();
        if (room <= 0L) return;
        long move = Math.min(refundedWorkEnergy, room);
        refundedWorkEnergy -= move;
        setSilent((int) (getAmountAsLong() + move));
        machine.publishEnergyChanged();
    }

    void consume(long amount) {
        if (amount <= 0L) return;
        long fromRefund = Math.min(refundedWorkEnergy, amount);
        refundedWorkEnergy -= fromRefund;
        long fromBuffer = amount - fromRefund;
        if (fromBuffer > 0L) setSilent((int) Math.max(0L, getAmountAsLong() - fromBuffer));
        drainCredit();
    }

    void refund(MachineWork work) {
        if (work.energyPaid <= 0L) return;
        long paid = work.energyPaid;
        work.energyPaid = 0L;
        long current = getAmountAsLong();
        long room = Math.max(0L, (long) machine.energyCapacity() - current);
        long intoBuffer = Math.min(paid, room);
        if (intoBuffer > 0L) set((int) (current + intoBuffer));
        long overflow = paid - intoBuffer;
        if (overflow > 0L) {
            refundedWorkEnergy = includingCredit(overflow);
            machine.publishEnergyChanged();
        }
    }

    void clearCredit() {
        refundedWorkEnergy = 0L;
    }

    void loadCredit(ValueInput input) {
        refundedWorkEnergy = input.getLongOr("refunded_work_energy", 0L);
        if (refundedWorkEnergy < 0L) throw new IllegalArgumentException("Invalid refunded work energy");
    }

    void loadPower(ValueInput input) {
        int loadedCap = machine.energyCapacity();
        syncCapacity(loadedCap);
        deserialize(input.childOrEmpty("power"));
        if (!TransferState.hasOpenTransaction() && getAmountAsLong() > loadedCap) set(loadedCap);
    }

    /** Serialize a refund for non-resumable work without changing the live buffer. */
    void savePower(ValueOutput output, long nonResumablePaid) {
        long remaining = refundedWorkEnergy;
        if (nonResumablePaid > 0L) {
            int cap = machine.energyCapacity();
            long current = getAmountAsLong();
            long room = Math.max(0L, (long) cap - current);
            long totalRefund = includingCredit(nonResumablePaid);
            long intoBuffer = Math.min(totalRefund, room);
            var saved = new SimpleEnergyHandler(cap, ControllerEnergyBudget.maxInput(machine.kind()), 0);
            saved.set((int) (current + intoBuffer));
            saved.serialize(output.child("power"));
            remaining = totalRefund - intoBuffer;
        } else {
            serialize(output.child("power"));
        }
        if (remaining > 0L) output.putLong("refunded_work_energy", remaining);
    }
}
