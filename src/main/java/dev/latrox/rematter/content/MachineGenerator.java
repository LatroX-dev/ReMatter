package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import dev.latrox.rematter.content.generation.CrystalBurner;
import dev.latrox.rematter.content.generation.CrystalFuelData;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** Passive and crystal generation with one budget for active output, external extraction and item charging. */
final class MachineGenerator {
    private final MachineBlockEntity machine;
    private final MachineFuelBatch batch;
    private final MachineEnergyDistribution distribution;
    private final SnapshotJournal<?> energyJournal;
    private final ControllerEnergyBudget outputBudget = new ControllerEnergyBudget();
    private boolean chargingSlot;
    private PassiveGenerators.Evaluation passiveEval = PassiveGenerators.Evaluation.IDLE;
    private long passiveEvalTick = Long.MIN_VALUE;

    MachineGenerator(MachineBlockEntity machine, MachineFuelBatch batch, MachineEnergyDistribution distribution,
                     SnapshotJournal<?> energyJournal) {
        this.machine = machine;
        this.batch = batch;
        this.distribution = distribution;
        this.energyJournal = energyJournal;
    }

    private ServerLevel level() {
        return (ServerLevel) machine.getLevel();
    }

    int generationRate() {
        if (machine.kind().passiveGenerator()) {
            return passiveEval.maxRate() > 0 ? passiveEval.maxRate() : PassiveGenerators.ratedMax(machine.kind());
        }
        return machine.kind() == MachineKind.INDUSTRIAL_CRYSTAL_GENERATOR
                ? CrystalBurner.INDUSTRIAL_RATE : CrystalBurner.STANDARD_RATE;
    }

    int maxGeneratorPushRate() {
        if (machine.kind().passiveGenerator()) return PassiveGenerators.maxOutputRate(machine.kind());
        return machine.kind() == MachineKind.INDUSTRIAL_CRYSTAL_GENERATOR ? 16_384 : 2_048;
    }

    void invalidatePassiveEval() { passiveEvalTick = Long.MIN_VALUE; }
    PassiveGenerators.Evaluation passiveEvaluation() { return passiveEval; }

    int passiveOutputPermille() {
        if (!machine.kind().passiveGenerator() || !"generating".equals(machine.work().status)) return 0;
        return passiveEval.permille();
    }

    boolean passiveResonanceVoid() {
        return machine.kind() == MachineKind.RESONANCE_GENERATOR
                && "generating".equals(machine.work().status)
                && "resonance_void".equals(passiveEval.primaryKey());
    }

    private PassiveGenerators.Evaluation refreshPassiveEval() {
        long now = level().getGameTime();
        int period = machine.kind() == MachineKind.WIND_GENERATOR || machine.kind() == MachineKind.RESONANCE_GENERATOR ? 10 : 4;
        int offset = Math.floorMod((int) machine.getBlockPos().asLong(), period);
        if (passiveEvalTick == Long.MIN_VALUE || now - passiveEvalTick >= period
                || ((now + offset) % period == 0 && now != passiveEvalTick)) {
            var state = machine.getBlockState();
            var facing = state.hasProperty(MachineBlock.FACING) ? state.getValue(MachineBlock.FACING) : Direction.NORTH;
            passiveEval = PassiveGenerators.evaluate(level(), machine.getBlockPos(), facing,
                    machine.kind(), machine.efficiencyUpgradeCount());
            passiveEvalTick = now;
        }
        return passiveEval;
    }

    void tickPassiveGenerator() {
        pushEnergy();
        if (!machine.networkLive()) return;
        var work = machine.work();
        if (!machine.running()) { work.status = "paused"; return; }
        if (!machine.redstoneAllowsWork()) { work.status = "redstone_paused"; return; }
        long bufferSpace = machine.energyCapacity() - machine.energy().getAmountAsLong();
        if (bufferSpace <= 0) { work.status = "energy_full"; return; }
        var eval = refreshPassiveEval();
        if (eval.rate() <= 0) { work.status = eval.status(); return; }
        long produced = Math.min(eval.rate(), bufferSpace);
        machine.setEnergySilent((int) (machine.energy().getAmountAsLong() + produced));
        if (produced > 0) machine.consumeRedstonePulse();
        work.energyRate = produced;
        work.processedThisTick = produced > 0;
        work.status = "generating";
        machine.setChanged();
        pushEnergy();
    }

    void tickCrystalGenerator() {
        pushEnergy();
        if (!machine.networkLive()) return;
        var work = machine.work();
        if (!machine.running()) { work.status = "paused"; return; }
        if (!machine.redstoneAllowsGenerator(batch.burner.remaining() > 0)) { work.status = "redstone_paused"; return; }
        var fuel = CrystalFuelData.fuel(machine.stack(0)).orElse(null);
        long cap = machine.energyCapacity();
        long bufferSpace = cap - machine.energy().getAmountAsLong();
        var plan = batch.burner.tick(bufferSpace, cap, generationRate(), fuel, machine.stack(0).getCount());
        if (!batch.burner.apply(plan)) { work.status = "unsupported_data"; return; }
        if (!plan.changesState()) {
            work.status = !batch.burner.readable() ? "unsupported_data" : bufferSpace <= 0 ? "energy_full"
                    : fuel != null ? "waiting_buffer_room" : "generator_fuel";
            return;
        }
        if (plan.consumedItems() > 0) {
            machine.consumeRedstonePulse();
            batch.started(plan.nextRemaining() > 0L
                    ? (fuel != null ? fuel.energy() : plan.producedEnergy() + plan.nextRemaining()) : 0L);
        } else if (plan.nextRemaining() == 0L) {
            batch.started(0L);
        }
        machine.stack(0).shrink(plan.consumedItems());
        machine.setEnergySilent((int) (machine.energy().getAmountAsLong() + plan.producedEnergy()));
        work.energyRate = plan.producedEnergy();
        work.processedThisTick = plan.producedEnergy() > 0;
        work.status = "generating";
        machine.setChanged();
        // Keep newly generated energy available even when last tick's balance was drained.
        pushEnergy();
    }

    private final EnergyHandler output = new PortEnergyHandler.Output() {
        @Override public boolean exhausted() {
            return machine.energy().getAmountAsLong() == 0
                    || machine.networkLive() && outputBudget.remaining(level().getGameTime(), maxGeneratorPushRate()) == 0;
        }

        @Override public long getAmountAsLong() { return machine.energy().getAmountAsLong(); }
        @Override public long getCapacityAsLong() { return machine.energyCapacity(); }
        @Override public int insert(int amount, TransactionContext tx) { return 0; }

        @Override public int extract(int amount, TransactionContext tx) {
            if (amount < 0) throw new IllegalArgumentException("Negative energy");
            if (!machine.networkLive() || !machine.kind().generator()) return 0;
            int rate = maxGeneratorPushRate();
            int requested = Math.min(amount, (int) machine.energy().getAmountAsLong());
            return outputBudget.insert(level().getGameTime(), requested, rate, tx, allowed -> {
                energyJournal.updateSnapshots(tx);
                machine.setEnergySilent((int) machine.energy().getAmountAsLong() - allowed);
                return allowed;
            });
        }
    };

    EnergyHandler output() { return output; }

    private void pushEnergy() {
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        chargeGeneratorSlot(maxGeneratorPushRate());
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        int maxPush = maxGeneratorPushRate();
        long available = machine.energy().getAmountAsLong();
        if (available <= 0L) return;
        int remainingBudget = outputBudget.remaining(level().getGameTime(), maxPush);
        if (remainingBudget <= 0) return;
        List<EnergyHandler> sinks = new ArrayList<>();
        for (var side : Direction.values()) {
            if (!machine.allowsPowerOutput(side)) continue;
            var pos = machine.getBlockPos().relative(side);
            if (level().getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) continue;
            var handler = level().getCapability(Capabilities.Energy.BLOCK, pos, side.getOpposite());
            if (handler == null || handler == output) continue;
            MatterCablePower.energizeIfCable(handler);
            sinks.add(handler);
        }
        distribution.push(output, sinks, Math.min(available, remainingBudget));
    }

    private void chargeGeneratorSlot(int maxPush) {
        if (chargingSlot || !machine.networkLive() || TransferState.hasOpenTransaction()) return;
        if (machine.stack(1).isEmpty() || machine.stack(1).getCount() != 1) return;
        chargingSlot = true;
        try {
            long available = machine.energy().getAmountAsLong();
            int remainingBudget = outputBudget.remaining(level().getGameTime(), maxPush);
            int offer = (int) Math.min(available, remainingBudget);
            if (offer <= 0) return;
            var itemHandler = VanillaContainerWrapper.of(machine);
            var sink = ItemAccess.forHandlerIndexStrict(itemHandler, 1).getCapability(Capabilities.Energy.ITEM);
            if (sink == null || sink.getAmountAsLong() >= sink.getCapacityAsLong() || !machine.networkLive()) return;
            try (var tx = Transaction.openRoot()) {
                if (EnergyHandlerUtil.move(output, sink, offer, tx) > 0) tx.commit();
            }
        } finally {
            chargingSlot = false;
        }
    }

    void appendPassiveView(JsonObject out) {
        var eval = refreshPassiveEval();
        out.addProperty("generationRate", eval.maxRate());
        out.addProperty("passiveRate", eval.rate());
        out.addProperty("passiveMaxRate", eval.maxRate());
        out.addProperty("passiveStatus", eval.status());
        out.addProperty("passivePrimaryKey", eval.primaryKey());
        out.addProperty("passivePrimaryValue", eval.primaryValue());
        out.addProperty("passiveSecondaryKey", eval.secondaryKey());
        out.addProperty("passiveSecondaryPercent", eval.secondaryPercent());
        if (machine.kind() == MachineKind.RESONANCE_GENERATOR) {
            int eff = machine.efficiencyUpgradeCount();
            out.addProperty("passiveRange", PassiveGenerators.resonanceRange(eff));
            out.addProperty("passiveMaxOres", PassiveGenerators.resonanceMaxOres(eff));
            out.addProperty("passiveEndVoidRate", PassiveGenerators.resonanceEndVoidRate(eff));
        }
    }
}
