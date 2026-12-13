package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.network.TerminalMonitorPayload;
import dev.latrox.rematter.network.TerminalMonitorPayload.Filter;
import dev.latrox.rematter.network.TerminalMonitorPayload.MonitorRow;
import dev.latrox.rematter.network.TerminalMonitorPayload.RowKind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/** Collects live stock, energy telemetry, stalled-machine diagnostics, and rule state for the terminal's scroll window. */
public final class TerminalMonitorCollector {
    private TerminalMonitorCollector() {}

    private static long saturatingAdd(long a, long b) {
        if (b <= 0L) return a;
        return Long.MAX_VALUE - a < b ? Long.MAX_VALUE : a + b;
    }

    public static boolean isStalledStatus(String status) {
        if (status == null || status.isEmpty()) return false;
        return switch (status) {
            case "idle", "ready", "working", "generating", "active", "awaiting_request", "paused",
                 "redstone_paused", "network_controlled", "analyzed", "energy_full", "target_reached",
                 "crank", "grinding", "mixing", "separating", "sintering", "choose_process",
                 "requires_daylight" -> false;
            default -> true;
        };
    }

    public static boolean isWorkingStatus(MachineBlockEntity worker) {
        String st = worker.work().status;
        return worker.parallelRunning() > 0 || worker.work().processedThisTick
                || "active".equals(st) || "working".equals(st) || "generating".equals(st)
                || "grinding".equals(st) || "mixing".equals(st) || "separating".equals(st) || "sintering".equals(st);
    }

    public record EnergyTelemetry(long generatedPerTick, long consumedPerTick, long stored, long capacity) {}

    public static EnergyTelemetry collectEnergy(MachineMatterNetwork network, @Nullable Player viewer) {
        return collectEnergy(network, viewer, SecurityMode.PUBLIC);
    }

    static EnergyTelemetry collectEnergy(MachineMatterNetwork network, @Nullable Player viewer, SecurityMode audience) {
        long generated = 0L;
        long consumed = 0L;
        long stored = 0L;
        long capacity = 0L;
        for (var machine : network.machines()) {
            if (!MachineMatterNetwork.visible(audience, machine, viewer)) continue;
            switch (machine.kind()) {
                case ENERGY_REACTOR -> {
                    generated = saturatingAdd(generated, Math.max(0L, machine.extensions().reactorGenRate()));
                }
                case CRYSTAL_GENERATOR, INDUSTRIAL_CRYSTAL_GENERATOR,
                     THERMAL_GRADIENT_GENERATOR, PHOTOVOLTAIC_GENERATOR, WIND_GENERATOR, RESONANCE_GENERATOR -> {
                    if ("generating".equals(machine.work().status)) {
                        generated = saturatingAdd(generated, Math.max(0L, machine.work().energyRate));
                    }
                }
                case ENERGY_MATRIX -> {
                    long mCap = Math.max(0L, machine.extensions().matrixCapacity());
                    if (mCap > 0L) {
                        stored = saturatingAdd(stored, Math.max(0L, machine.extensions().matrixEnergy()));
                        capacity = saturatingAdd(capacity, mCap);
                    }
                }
                default -> {
                    if (machine.kind().processes() && isWorkingStatus(machine)) {
                        consumed = saturatingAdd(consumed, Math.max(0L, machine.work().energyRate));
                    }
                }
            }
        }
        for (var cube : network.connectedEnergyCubes()) {
            boolean allowed = viewer == null ? MachineMatterNetwork.visible(audience, cube.securityMode())
                    : cube.canAccess(viewer);
            if (allowed && !cube.locked()) {
                stored = saturatingAdd(stored, Math.max(0L, cube.energy()));
                capacity = saturatingAdd(capacity, Math.max(0L, cube.tier().capacity()));
            }
        }
        for (var anchor : network.connectedSpatialAnchors()) {
            boolean allowed = viewer == null ? MachineMatterNetwork.visible(audience, anchor.securityMode())
                    : anchor.canAccess(viewer);
            if (allowed && anchor.anchorStatus().active()) {
                consumed = saturatingAdd(consumed, Math.max(0L, anchor.drainPerTick()));
            }
        }
        for (BlockEntity entity : network.memberEntities()) {
            if (entity instanceof WirelessAccessPointBlockEntity ap) {
                boolean allowed = viewer == null ? MachineMatterNetwork.visible(audience, ap.securityMode())
                        : ap.canAccess(viewer);
                if (allowed && ap.powered()) {
                    consumed = saturatingAdd(consumed, Math.max(0L, ap.effectiveDrain()));
                }
            }
        }
        return new EnergyTelemetry(generated, consumed, stored, capacity);
    }

    public static List<MachineBlockEntity> collectStalledWorkers(MachineMatterNetwork network, Player viewer) {
        var stalled = new ArrayList<MachineBlockEntity>();
        for (var worker : network.workers()) {
            if (!worker.canAccess(viewer)) continue;
            if (isStalledStatus(worker.work().status)) {
                stalled.add(worker);
            }
        }
        stalled.sort(Comparator.comparing((MachineBlockEntity m) -> m.getLevel() == null ? "" : m.getLevel().dimension().identifier().toString())
                .thenComparing(BlockEntity::getBlockPos));
        return stalled;
    }

    private static final class Window {
        private final Filter filter;
        private final int requestedStart;
        private final List<MonitorRow> rows = new ArrayList<>();
        private int total;

        Window(Filter filter, int requestedStart) {
            this.filter = filter;
            this.requestedStart = requestedStart;
        }

        /** Each matching source counts toward the scrollbar. Only visible sources need their row data. */
        <T> void addGroup(RowKind kind, List<T> sources, Function<T, MonitorRow> row) {
            if (!filter.includes(kind)) return;
            int localStart = Math.clamp(requestedStart - total, 0, sources.size());
            int count = Math.min(sources.size() - localStart, TerminalMonitorPayload.MAX_ROWS - rows.size());
            for (int i = 0; i < count; i++) rows.add(row.apply(sources.get(localStart + i)));
            total += sources.size();
        }

        int firstRow() { return Math.min(requestedStart, total); }
        int totalRows() { return total; }
        List<MonitorRow> rows() { return rows; }
    }

    public static TerminalMonitorPayload collect(
            MachineMatterNetwork network, Player viewer, NetworkRateTracker rateTracker, long nowTick, int containerId) {
        return collect(network, SecurityMode.PUBLIC, viewer, rateTracker, nowTick, containerId, Filter.ALL, 0);
    }

    public static TerminalMonitorPayload collect(MachineMatterNetwork network, Player viewer, NetworkRateTracker rateTracker,
                                                long nowTick, int containerId, Filter filter, int firstRow) {
        return collect(network, SecurityMode.PUBLIC, viewer, rateTracker, nowTick, containerId, filter, firstRow);
    }

    public static TerminalMonitorPayload collect(MachineMatterNetwork network, SecurityMode anchorMode, Player viewer,
                                                NetworkRateTracker rateTracker, long nowTick, int containerId,
                                                Filter filter, int firstRow) {
        var netView = network.view(anchorMode, viewer);
        var inventory = network.ready() ? network.telemetryInventory(anchorMode, viewer) : null;
        var chemistry = ReMatter.chemistry();
        var window = new Window(filter, firstRow);

        rateTracker.recordSample(inventory, nowTick);
        if (filter.includes(RowKind.RATE)) {
            var sortedRates = new ArrayList<>(rateTracker.ratesPerMinute().entrySet());
            sortedRates.sort(Comparator.<Map.Entry<SubstanceKey, Long>>comparingLong(e -> Math.abs(e.getValue()))
                    .reversed().thenComparing(Map.Entry::getKey));
            window.addGroup(RowKind.RATE, sortedRates, entry -> {
                var key = entry.getKey();
                long rate = entry.getValue();
                return new MonitorRow(RowKind.RATE, key.id().toString(), phaseName(key), chemistry.isKnown(key),
                        "", inventory == null ? 0L : inventory.amount(key), rate, rate > 0, false);
            });
        }

        int totalWorkers = 0;
        int activeWorkers = 0;
        int stalledWorkers = 0;
        var targets = new ArrayList<MachineBlockEntity>();
        var stalled = new ArrayList<MachineBlockEntity>();
        for (var worker : network.workers()) {
            if (!worker.canAccess(viewer)) continue;
            totalWorkers++;
            if (isWorkingStatus(worker)) activeWorkers++;
            if (isStalledStatus(worker.work().status)) {
                stalledWorkers++;
                if (filter.includes(RowKind.STALLED)) stalled.add(worker);
            }
            if (filter.includes(RowKind.TARGET_CAP) && worker.settings().target() > 0) targets.add(worker);
        }
        window.addGroup(RowKind.TARGET_CAP, targets, worker -> targetRow(worker, chemistry, viewer));

        int totalEmitters = 0;
        int activeEmitters = 0;
        var emitters = new ArrayList<MatterLevelEmitterBlockEntity>();
        for (BlockEntity entity : network.memberEntities()) {
            if (!(entity instanceof MatterLevelEmitterBlockEntity emitter) || !emitter.canAccess(viewer)) continue;
            totalEmitters++;
            if (emitter.emitting()) activeEmitters++;
            if (filter.includes(RowKind.LEVEL_EMITTER)) emitters.add(emitter);
        }
        // Network membership is a set. Keep successive windows in physical device order.
        emitters.sort(Comparator.comparing((MatterLevelEmitterBlockEntity e) -> e.getLevel().dimension().identifier())
                .thenComparing(BlockEntity::getBlockPos));
        window.addGroup(RowKind.LEVEL_EMITTER, emitters, emitter -> {
            var key = emitter.target();
            return new MonitorRow(RowKind.LEVEL_EMITTER, key == null ? "" : key.id().toString(),
                    key == null ? "" : phaseName(key), key == null || chemistry.isKnown(key), "",
                    emitter.observedStock(), emitter.threshold(), emitter.emitting(), emitter.emitWhenBelow());
        });

        int drives = 0;
        int finiteCells = 0;
        int voidCells = 0;
        boolean voidUnrestricted = false;
        var voidFilteredKeys = new TreeSet<SubstanceKey>();
        for (var machine : network.machines()) {
            if (machine.kind() != MachineKind.DRIVE || !machine.canAccess(viewer)) continue;
            drives++;
            for (int bay = 0; bay < MachineCellAccess.DRIVE_BAYS; bay++) {
                ItemStack stack = machine.getItem(MachineCellAccess.slotForBay(MachineKind.DRIVE, bay));
                if (stack.getItem() instanceof MatterCellItem) {
                    finiteCells++;
                } else if (stack.getItem() instanceof VoidMatterCellItem) {
                    voidCells++;
                    var policy = VoidMatterCellItem.policy(stack).orElse(null);
                    if (policy != null) {
                        if (policy.unrestricted()) voidUnrestricted = true;
                        else if (filter.includes(RowKind.VOID_OVERFLOW)) voidFilteredKeys.addAll(policy.allowed());
                    }
                }
            }
        }
        if (voidUnrestricted) {
            window.addGroup(RowKind.VOID_OVERFLOW, List.of(voidCells), count ->
                    new MonitorRow(RowKind.VOID_OVERFLOW, "", "", true, "", 0, count, true, false));
        } else {
            int count = voidCells;
            window.addGroup(RowKind.VOID_OVERFLOW, List.copyOf(voidFilteredKeys), key ->
                    new MonitorRow(RowKind.VOID_OVERFLOW, key.id().toString(), phaseName(key), chemistry.isKnown(key),
                            "", inventory == null ? 0L : inventory.amount(key), count, true, false));
        }

        if (filter.includes(RowKind.STALLED) && !stalled.isEmpty()) {
            stalled.sort(Comparator.comparing((MachineBlockEntity m) -> m.getLevel() == null ? "" : m.getLevel().dimension().identifier().toString())
                    .thenComparing(BlockEntity::getBlockPos));
            window.addGroup(RowKind.STALLED, stalled, worker -> {
                String dim = worker.getLevel() == null ? "" : worker.getLevel().dimension().identifier().toString();
                String status = worker.work().status == null ? "idle" : worker.work().status;
                String label = worker.customName().isEmpty() ? worker.kind().id() : worker.kind().id() + "|" + worker.customName();
                return new MonitorRow(RowKind.STALLED, status, "", true, label,
                        worker.energy().getAmountAsLong(), worker.energyCapacity(), false, false,
                        dim, worker.getBlockPos().asLong());
            });
        }

        var power = collectEnergy(network, viewer);
        return new TerminalMonitorPayload(containerId, netView.nodes(), drives, finiteCells, voidCells, voidUnrestricted,
                activeWorkers, totalWorkers, stalledWorkers, activeEmitters, totalEmitters,
                netView.used(), netView.capacity(),
                power.generatedPerTick(), power.consumedPerTick(), power.stored(), power.capacity(),
                filter, window.firstRow(), window.totalRows(), window.rows());
    }

    private static String phaseName(SubstanceKey key) {
        return key.phase().name().toLowerCase(Locale.ROOT);
    }

    private static MonitorRow targetRow(MachineBlockEntity worker, ChemistryRegistry chemistry, @Nullable Player viewer) {
        var settings = worker.settings();
        String id = settings.targetSubstance();
        String phase = settings.targetPhase();
        boolean known = true;
        if (!id.isEmpty()) {
            try {
                known = chemistry.isKnown(SubstanceKey.of(id, Phase.valueOf(phase.toUpperCase(Locale.ROOT))));
            } catch (IllegalArgumentException invalid) {
                known = false;
            }
        }
        long current = worker.targetStockFor(viewer);
        return new MonitorRow(RowKind.TARGET_CAP, id, phase, known, worker.kind().id(),
                current, settings.target(), current < settings.target(), false);
    }

    public static dev.latrox.rematter.api.MatterNetworkView collectApiSummary(MachineBlockEntity machine) {
        return collectApiFromNetwork(machine.networkLive() && machine.securityMode() == SecurityMode.PUBLIC
                ? machine.matterNetwork(true) : null);
    }

    public static dev.latrox.rematter.api.MatterNetworkView collectApiSummary(MatterMonitorBlockEntity monitor) {
        return collectApiFromNetwork(monitor.networkLive() && monitor.securityMode() == SecurityMode.PUBLIC
                ? monitor.matterNetwork(true) : null);
    }

    public static dev.latrox.rematter.api.MatterNetworkView collectApiSummary(MatterLevelEmitterBlockEntity emitter) {
        return collectApiFromNetwork(emitter.networkLive() && emitter.securityMode() == SecurityMode.PUBLIC
                ? emitter.matterNetwork(true) : null);
    }

    public static dev.latrox.rematter.api.MatterNetworkView collectApiSummary(ChemicalTankBlockEntity tank) {
        return collectApiFromNetwork(tank.networkLive() && tank.securityMode() == SecurityMode.PUBLIC
                ? tank.matterNetwork(true) : null);
    }

    /** Resolves the live PUBLIC network at {@code pos} without building full stock/worker/energy snapshots. */
    private static @Nullable MachineMatterNetwork resolvePublicNetwork(net.minecraft.server.level.ServerLevel level,
                                                                       net.minecraft.core.BlockPos pos) {
        if (level == null || pos == null || !level.getServer().isSameThread() || !level.isLoaded(pos)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof MachineBlockEntity machine) {
            return machine.networkLive() && machine.securityMode() == SecurityMode.PUBLIC ? machine.matterNetwork(true) : null;
        }
        if (be instanceof MatterMonitorBlockEntity monitor) {
            return monitor.networkLive() && monitor.securityMode() == SecurityMode.PUBLIC ? monitor.matterNetwork(true) : null;
        }
        if (be instanceof MatterLevelEmitterBlockEntity emitter) {
            return emitter.networkLive() && emitter.securityMode() == SecurityMode.PUBLIC ? emitter.matterNetwork(true) : null;
        }
        if (be instanceof ChemicalTankBlockEntity tank) {
            return !tank.locked() && tank.networkLive() && tank.securityMode() == SecurityMode.PUBLIC ? tank.matterNetwork(true) : null;
        }
        return null;
    }

    public static boolean publicNetworkReady(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var network = resolvePublicNetwork(level, pos);
        return network != null && network.telemetryInventory(SecurityMode.PUBLIC) != null;
    }

    public static long publicMatterUsed(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var network = resolvePublicNetwork(level, pos);
        if (network == null) return 0L;
        var inv = network.telemetryInventory(SecurityMode.PUBLIC);
        return inv == null ? 0L : inv.total();
    }

    public static long publicMatterCapacity(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var network = resolvePublicNetwork(level, pos);
        if (network == null) return 0L;
        var inv = network.telemetryInventory(SecurityMode.PUBLIC);
        return inv == null ? 0L : inv.capacity();
    }

    public static EnergyTelemetry publicEnergy(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var network = resolvePublicNetwork(level, pos);
        if (network == null) return new EnergyTelemetry(0L, 0L, 0L, 0L);
        return collectEnergy(network, null, SecurityMode.PUBLIC);
    }

    public static int publicStalledWorkers(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        var network = resolvePublicNetwork(level, pos);
        if (network == null) return 0;
        int stalled = 0;
        for (MachineBlockEntity worker : network.workers()) {
            if (worker.securityMode() != SecurityMode.PUBLIC) continue;
            if (!isWorkingStatus(worker) && isStalledStatus(worker.work().status)) stalled++;
        }
        return stalled;
    }

    private static dev.latrox.rematter.api.MatterNetworkView collectApiFromNetwork(@Nullable MachineMatterNetwork network) {
        if (network == null) {
            return new dev.latrox.rematter.api.ReMatterApi.SnapshotView(
                    false, "missing_network", Map.of(), 0L, 0L, 0L, 0, 0, 0, 0L, 0L, 0L, 0L);
        }
        var inv = network.telemetryInventory(SecurityMode.PUBLIC);
        Map<SubstanceKey, Long> contents = inv == null ? Map.of() : inv.contents();
        long totalStored = inv == null ? 0L : inv.total();
        long capacity = inv == null ? 0L : inv.capacity();
        long freeSpace = inv == null ? 0L : inv.freeSpace();
        int totalWorkers = 0, working = 0, stalled = 0;
        for (MachineBlockEntity worker : network.workers()) {
            if (worker.securityMode() != SecurityMode.PUBLIC) continue;
            totalWorkers++;
            String status = worker.work().status;
            if (isWorkingStatus(worker)) working++;
            else if (isStalledStatus(status)) stalled++;
        }
        var power = collectEnergy(network, null);
        return new dev.latrox.rematter.api.ReMatterApi.SnapshotView(
                inv != null,
                inv == null && network.ready() ? "no_storage" : network.status(),
                contents,
                totalStored,
                capacity,
                freeSpace,
                totalWorkers,
                working,
                stalled,
                power.generatedPerTick(),
                power.consumedPerTick(),
                power.stored(),
                power.capacity());
    }
}
