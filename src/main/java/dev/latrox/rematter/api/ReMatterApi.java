package dev.latrox.rematter.api;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.ChemicalTankBlockEntity;
import dev.latrox.rematter.content.MachineBlockEntity;
import dev.latrox.rematter.content.MatterLevelEmitterBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.content.TerminalMonitorCollector;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * Public, server-authoritative Java API for third-party mods and integrations interacting with ReMatter.
 * Respects {@link SecurityMode} boundaries and never bypasses the synthesis allowlist or exact integer accounting.
 */
public final class ReMatterApi {
    private static final List<ExternalChemicalAdapter> CHEMICAL_ADAPTERS = new CopyOnWriteArrayList<>();

    private ReMatterApi() {}

    /** Returns the currently loaded chemistry registry. */
    public static ChemistryRegistry chemistry() {
        return ReMatter.chemistry();
    }

    /** Returns immutable public views of all registered substances. */
    public static Collection<SubstanceView> substances() {
        return chemistry().substances().stream().map(SubstanceView::of).toList();
    }

    /** Looks up a single registered substance by ID. */
    public static Optional<SubstanceView> substance(SubstanceId id) {
        return chemistry().definition(id).map(SubstanceView::of);
    }

    /** Returns the public read-only research facade. */
    public static ResearchView research() {
        return ResearchView.INSTANCE;
    }

    /** Registers an optional external chemical/gas adapter. Duplicate adapter IDs are ignored. */
    public static boolean registerChemicalAdapter(ExternalChemicalAdapter adapter) {
        Objects.requireNonNull(adapter, "adapter");
        if (CHEMICAL_ADAPTERS.stream().anyMatch(existing -> existing.id().equals(adapter.id()))) {
            return false;
        }
        CHEMICAL_ADAPTERS.add(adapter);
        return true;
    }

    /** Returns all registered external chemical adapters in registration order. */
    public static List<ExternalChemicalAdapter> chemicalAdapters() {
        return List.copyOf(CHEMICAL_ADAPTERS);
    }

    /**
     * Captures a read-only telemetry & stock snapshot of the Matter Network attached to the device at {@code pos}.
     * Only available on the server thread at a loaded {@link SecurityMode#PUBLIC} endpoint.
     */
    public static Optional<MatterNetworkView> networkAt(ServerLevel level, BlockPos pos) {
        if (level == null || pos == null || !level.getServer().isSameThread() || !level.isLoaded(pos)) return Optional.empty();
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine) {
            if (machine.securityMode() != SecurityMode.PUBLIC) return Optional.empty();
            return Optional.of(snapshotFromMachine(machine));
        }
        if (be instanceof MatterMonitorBlockEntity monitor) {
            if (monitor.securityMode() != SecurityMode.PUBLIC) return Optional.empty();
            return Optional.of(snapshotFromMonitor(monitor));
        }
        if (be instanceof MatterLevelEmitterBlockEntity emitter) {
            if (emitter.securityMode() != SecurityMode.PUBLIC) return Optional.empty();
            return Optional.of(snapshotFromEmitter(emitter));
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (tank.locked() || tank.securityMode() != SecurityMode.PUBLIC) return Optional.empty();
            return Optional.of(snapshotFromTank(tank));
        }
        return Optional.empty();
    }

    private static MatterNetworkView snapshotFromMachine(MachineBlockEntity machine) {
        var snapshot = TerminalMonitorCollector.collectApiSummary(machine);
        return snapshot;
    }

    private static MatterNetworkView snapshotFromMonitor(MatterMonitorBlockEntity monitor) {
        return TerminalMonitorCollector.collectApiSummary(monitor);
    }

    private static MatterNetworkView snapshotFromEmitter(MatterLevelEmitterBlockEntity emitter) {
        return TerminalMonitorCollector.collectApiSummary(emitter);
    }

    private static MatterNetworkView snapshotFromTank(ChemicalTankBlockEntity tank) {
        return TerminalMonitorCollector.collectApiSummary(tank);
    }

    /** Internal immutable implementation of {@link MatterNetworkView}. */
    public record SnapshotView(
            boolean ready,
            String status,
            Map<SubstanceKey, Long> contents,
            long totalStored,
            long capacity,
            long freeSpace,
            int totalWorkers,
            int workingWorkers,
            int stalledWorkers,
            long energyGeneratedPerTick,
            long energyConsumedPerTick,
            long energyStored,
            long energyCapacity) implements MatterNetworkView {
        public SnapshotView {
            contents = Map.copyOf(contents);
            status = status == null ? "" : status;
        }

        @Override public long amount(SubstanceKey key) { return key == null ? 0L : contents.getOrDefault(key, 0L); }
    }
}
