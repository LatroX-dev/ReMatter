package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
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

/** Collects live stock and rule diagnostics for the terminal's current scroll window. */
public final class TerminalMonitorCollector {
    private TerminalMonitorCollector() {}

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
        return collect(network, viewer, rateTracker, nowTick, containerId, Filter.ALL, 0);
    }

    public static TerminalMonitorPayload collect(MachineMatterNetwork network, Player viewer, NetworkRateTracker rateTracker,
                                                long nowTick, int containerId, Filter filter, int firstRow) {
        var netView = network.view();
        var inventory = network.ready() ? network.inventory() : null;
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
        var targets = new ArrayList<MachineBlockEntity>();
        for (var worker : network.workers()) {
            if (!worker.canAccess(viewer)) continue;
            totalWorkers++;
            if ("active".equals(worker.work().status) || worker.parallelRunning() > 0) activeWorkers++;
            if (filter.includes(RowKind.TARGET_CAP) && worker.settings().target() > 0) targets.add(worker);
        }
        window.addGroup(RowKind.TARGET_CAP, targets, worker -> targetRow(worker, chemistry));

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

        return new TerminalMonitorPayload(containerId, netView.nodes(), drives, finiteCells, voidCells, voidUnrestricted,
                activeWorkers, totalWorkers, activeEmitters, totalEmitters, netView.used(), netView.capacity(),
                filter, window.firstRow(), window.totalRows(), window.rows());
    }

    private static String phaseName(SubstanceKey key) {
        return key.phase().name().toLowerCase(Locale.ROOT);
    }

    private static MonitorRow targetRow(MachineBlockEntity worker, ChemistryRegistry chemistry) {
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
        long current = worker.targetStock();
        return new MonitorRow(RowKind.TARGET_CAP, id, phase, known, worker.kind().id(),
                current, settings.target(), current < settings.target(), false);
    }
}
