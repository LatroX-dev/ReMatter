package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.RootCommitJournal;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** Bidirectional matrix storage and transaction-aware per-tick port budgets. */
final class EnergyMatrixController {
    private final MachineBlockEntity machine;
    private boolean chargingSlot;
    private long matrixEnergy, matrixLastInRate, matrixLastOutRate, matrixTickIn, matrixTickOut;
    private long matrixRateTick = Long.MIN_VALUE;
    private boolean matrixAutoOutput = true;
    private int matrixPushDepth;
    private final Map<BlockPos, Long> matrixDirectInputTicks = new HashMap<>();
    private record MatrixState(long energy, long tickIn, long tickOut) {}
    private final SnapshotJournal<MatrixState> matrixJournal = new SnapshotJournal<>() {
        @Override protected MatrixState createSnapshot() { return new MatrixState(matrixEnergy, matrixTickIn, matrixTickOut); }
        @Override protected void revertToSnapshot(MatrixState state) {
            matrixEnergy = state.energy();
            matrixTickIn = state.tickIn();
            matrixTickOut = state.tickOut();
        }
        @Override protected void onRootCommit(MatrixState originalState) {
            if (matrixEnergy != originalState.energy()) machine.setChanged();
        }
    };

    EnergyMatrixController(MachineBlockEntity machine) {
        this.machine = machine;
    }

    private ServerLevel level() {
        return (ServerLevel) machine.getLevel();
    }

    long matrixEnergy() { return matrixEnergy; }
    long matrixCapacity() {
        return machine.kind().isEnergyMatrix() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().matrixCapacity() : 0L;
    }

    long matrixTransferRate() {
        return machine.kind().isEnergyMatrix() && machine.industrialStructureReady()
                ? IndustrialStructure.inspect(machine).performance().matrixTransferRate() : 0L;
    }

    long matrixInRate() { return matrixLastInRate; }
    long matrixOutRate() { return matrixLastOutRate; }
    boolean matrixAutoOutput() { return matrixAutoOutput; }
    int matrixFillPermille() {
        long cap = matrixCapacity();
        if (cap <= 0L || matrixEnergy <= 0L) return 0;
        return (int) Math.clamp(Math.min(matrixEnergy, cap) * 1_000L / cap, 0L, 1_000L);
    }

    private void advanceMatrixRateWindow(long now) {
        if (matrixRateTick == now) return;
        matrixLastInRate = (matrixRateTick != Long.MIN_VALUE && now == matrixRateTick + 1L) ? matrixTickIn : 0L;
        matrixLastOutRate = (matrixRateTick != Long.MIN_VALUE && now == matrixRateTick + 1L) ? matrixTickOut : 0L;
        matrixTickIn = 0L;
        matrixTickOut = 0L;
        matrixRateTick = now;
    }

    private int insertMatrixEnergy(int amount, TransactionContext tx) {
        net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || !machine.kind().isEnergyMatrix() || !machine.industrialStructureReady()) return 0;
        advanceMatrixRateWindow(level().getGameTime());
        long cap = matrixCapacity();
        long rate = matrixTransferRate();
        long room = Math.max(0L, cap - matrixEnergy);
        long budget = Math.max(0L, rate - matrixTickIn);
        int added = (int) Math.min((long) amount, Math.min(room, budget));
        if (added > 0) {
            matrixJournal.updateSnapshots(tx);
            matrixEnergy += added;
            matrixTickIn += added;
        }
        return added;
    }

    private int extractMatrixEnergy(int amount, TransactionContext tx) {
        net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
        if (!machine.networkLive() || !machine.kind().isEnergyMatrix() || !machine.industrialStructureReady()) return 0;
        advanceMatrixRateWindow(level().getGameTime());
        long rate = matrixTransferRate();
        long budget = Math.max(0L, rate - matrixTickOut);
        int taken = (int) Math.min((long) amount, Math.min(matrixEnergy, budget));
        if (taken > 0) {
            matrixJournal.updateSnapshots(tx);
            matrixEnergy -= taken;
            matrixTickOut += taken;
        }
        return taken;
    }

    private final EnergyHandler matrixItemSink = new EnergyHandler() {
        @Override public long getAmountAsLong() { return matrixEnergy; }
        @Override public long getCapacityAsLong() { return matrixCapacity(); }
        @Override public int insert(int amount, TransactionContext tx) { return insertMatrixEnergy(amount, tx); }
        @Override public int extract(int amount, TransactionContext tx) { return 0; }
    };

    private final EnergyHandler matrixItemSource = new EnergyHandler() {
        @Override public long getAmountAsLong() { return matrixEnergy; }
        @Override public long getCapacityAsLong() { return matrixCapacity(); }
        @Override public int insert(int amount, TransactionContext tx) { return 0; }
        @Override public int extract(int amount, TransactionContext tx) { return extractMatrixEnergy(amount, tx); }
    };

    EnergyHandler matrixPortEnergy(BlockPos portPos, Direction side, MachinePortMode portMode) {
        BlockPos immutablePort = portPos.immutable();
        boolean allowInsert = portMode == MachinePortMode.AUTOMATIC || portMode == MachinePortMode.POWER;
        boolean allowExtract = portMode == MachinePortMode.AUTOMATIC || portMode == MachinePortMode.POWER_OUTPUT;
        return new EnergyHandler() {
            @Override public long getAmountAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? matrixEnergy : 0L; }
            @Override public long getCapacityAsLong() { return machine.networkLive() && machine.industrialStructureReady() ? matrixCapacity() : 0L; }
            @Override public int insert(int amount, TransactionContext tx) {
                net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
                if (!allowInsert || matrixPushDepth > 0) return 0;
                int added = insertMatrixEnergy(amount, tx);
                if (added > 0 && isDirectMatrixNeighbor(immutablePort, side)) {
                    long tick = level().getGameTime();
                    new RootCommitJournal(() -> matrixDirectInputTicks.put(immutablePort, tick)).updateSnapshots(tx);
                }
                return added;
            }
            @Override public int extract(int amount, TransactionContext tx) {
                net.neoforged.neoforge.transfer.TransferPreconditions.checkNonNegative(amount);
                return allowExtract ? extractMatrixEnergy(amount, tx) : 0;
            }
        };
    }

    private boolean isDirectMatrixNeighbor(BlockPos portPos, Direction outward) {
        return MatterCablePower.isDirectEnergyNeighbor(level(), portPos.relative(outward));
    }

    void tick() {
        var work = machine.work();
        long now = level().getGameTime();
        advanceMatrixRateWindow(now);
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        var formation = IndustrialStructure.inspect(machine);
        long cap = formation.performance().matrixCapacity();
        long rate = formation.performance().matrixTransferRate();
        var itemHandler = VanillaContainerWrapper.of(machine);

        // 1. Drain discharge item in slot 0 into the matrix.
        if (!chargingSlot && machine.networkLive() && !TransferState.hasOpenTransaction()
                && !machine.stack(0).isEmpty() && machine.stack(0).getCount() == 1
                && matrixEnergy < cap && matrixTickIn < rate) {
            chargingSlot = true;
            try {
                var source = ItemAccess.forHandlerIndexStrict(itemHandler, 0).getCapability(Capabilities.Energy.ITEM);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickIn));
                if (source != null && offer > 0 && source.getAmountAsLong() > 0 && machine.networkLive()) {
                    try (var tx = Transaction.openRoot()) {
                        if (EnergyHandlerUtil.move(source, matrixItemSink, offer, tx) > 0) tx.commit();
                    }
                }
            } finally {
                chargingSlot = false;
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        formation = IndustrialStructure.inspect(machine);
        cap = formation.performance().matrixCapacity();
        rate = formation.performance().matrixTransferRate();

        // 2. Charge item in slot 1 FIRST so internal charging always has priority over external output.
        if (!chargingSlot && machine.networkLive() && !TransferState.hasOpenTransaction()
                && !machine.stack(1).isEmpty() && machine.stack(1).getCount() == 1
                && matrixEnergy > 0 && matrixTickOut < rate) {
            chargingSlot = true;
            try {
                var sink = ItemAccess.forHandlerIndexStrict(itemHandler, 1).getCapability(Capabilities.Energy.ITEM);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickOut));
                if (sink != null && offer > 0 && sink.getAmountAsLong() < sink.getCapacityAsLong() && machine.networkLive()) {
                    try (var tx = Transaction.openRoot()) {
                        if (EnergyHandlerUtil.move(matrixItemSource, sink, offer, tx) > 0) tx.commit();
                    }
                }
            } finally {
                chargingSlot = false;
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;
        if (!machine.industrialStructureReady()) {
            work.status = IndustrialStructure.inspect(machine).diagnostic();
            return;
        }
        formation = IndustrialStructure.inspect(machine);
        cap = formation.performance().matrixCapacity();
        rate = formation.performance().matrixTransferRate();

        // 3. Push remaining surplus power out of formed POWER_OUTPUT ports (always) and AUTOMATIC ports (when Auto-Output is enabled), while Redstone allows.
        if (matrixEnergy > 0 && matrixTickOut < rate && machine.redstoneAllowsWork()) {
            for (var port : formation.ports()) {
                if (!machine.networkLive() || machine.hasUnsupportedData() || !machine.industrialStructureReady()
                        || !machine.redstoneAllowsWork()) break;
                var liveFormation = IndustrialStructure.inspect(machine);
                if (!liveFormation.formed()) break;
                rate = liveFormation.performance().matrixTransferRate();
                if (matrixEnergy <= 0 || matrixTickOut >= rate) break;
                if (!LoadedChunks.contains(level(), port.position())) continue;
                if (!(level().getBlockEntity(port.position()) instanceof MachinePortBlockEntity portEntity)) continue;
                if (portEntity.controller(port.outward()) != machine && portEntity.controller(null) != machine) continue;
                var portMode = portEntity.mode();
                boolean pushes = portMode == MachinePortMode.POWER_OUTPUT
                        || (matrixAutoOutput && portMode == MachinePortMode.AUTOMATIC);
                if (!pushes) continue;
                long lastIn = matrixDirectInputTicks.getOrDefault(port.position(), -10L);
                if (portMode == MachinePortMode.AUTOMATIC && now - lastIn <= 1L) continue;
                BlockPos target = port.position().relative(port.outward());
                if (level().getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4) == null) continue;
                if (level().getBlockEntity(target) instanceof MachinePortBlockEntity otherPort
                        && otherPort.controller(port.outward().getOpposite()) == machine) continue;
                var sink = level().getCapability(Capabilities.Energy.BLOCK, target, port.outward().getOpposite());
                if (sink == null) continue;
                MatterCablePower.energizeIfCable(sink);
                int offer = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rate - matrixTickOut));
                if (offer <= 0) break;
                matrixPushDepth++;
                try (var tx = Transaction.openRoot()) {
                    if (EnergyHandlerUtil.move(matrixItemSource, sink, offer, tx) > 0) tx.commit();
                } finally {
                    matrixPushDepth--;
                }
            }
        }
        if (!machine.networkLive() || machine.hasUnsupportedData()) return;

        boolean flowing = matrixTickIn > 0 || matrixTickOut > 0;
        work.processedThisTick = flowing || matrixEnergy > 0;
        work.energyRate = flowing ? Math.max(matrixTickIn, matrixTickOut) : 0L;
        work.status = cap > 0 && matrixEnergy >= cap ? "energy_full" : flowing ? "working" : "ready";
    }

    void toggleOutput() {
        matrixAutoOutput = !matrixAutoOutput;
        machine.setChanged();
    }

    void appendView(JsonObject out) {
        var perf=machine.industrialStructureReady()?IndustrialStructure.inspect(machine).performance():IndustrialPerformance.EMPTY;
        out.addProperty("matrixEnergy",matrixEnergy);
        out.addProperty("matrixCapacity",perf.matrixCapacity());
        out.addProperty("matrixTransferRate",perf.matrixTransferRate());
        out.addProperty("matrixInRate",matrixLastInRate);
        out.addProperty("matrixOutRate",matrixLastOutRate);
        out.addProperty("matrixAutoOutput",matrixAutoOutput);
        out.addProperty("matrixCells",perf.matrixCells());
        out.addProperty("matrixProviders",perf.matrixProviders());
    }

    void save(ValueOutput out) {
        if(matrixEnergy>0)out.putLong("matrix_energy",matrixEnergy);
        if(!matrixAutoOutput)out.putBoolean("matrix_auto_output",false);
    }

    void load(ValueInput in) {
        matrixEnergy=in.getLongOr("matrix_energy",0L);
        if(matrixEnergy<0L)throw new IllegalArgumentException("Invalid matrix energy");
        matrixAutoOutput=in.getBooleanOr("matrix_auto_output",true);
    }
}
