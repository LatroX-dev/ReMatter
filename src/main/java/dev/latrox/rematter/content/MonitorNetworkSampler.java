package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_WALL_ROWS;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.safePercent;

import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.PrimalRateWindow;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.WallRow;
import dev.latrox.rematter.content.monitor.MonitorRows;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/** Collects viewer-scoped network readings and the bounded dashboard rows for a monitor wall. */
final class MonitorNetworkSampler {
    private MonitorNetworkSampler() {}

    static Reading sample(MatterMonitorBlockEntity monitor, ServerLevel server, @Nullable Player viewer,
                          NetworkRateTracker tracker, PrimalRateWindow primalTracker) {
        var net = monitor.matterNetwork(false);
        if (!net.managementAvailable()) return Reading.EMPTY;
        return switch (monitor.displayMode()) {
            case SUBSTANCE -> sampleSubstance(monitor, server, net, viewer, tracker, primalTracker);
            case NETWORK_ENERGY -> {
                var energy = TerminalMonitorCollector.collectEnergy(net, viewer, monitor.securityMode());
                yield Reading.simple(energy.stored(), energy.capacity(), energy.generatedPerTick() - energy.consumedPerTick(), true);
            }
            case REACTOR_FLUX -> {
                long maxFlux = 0L, totalGen = 0L, reactorCount = 0L;
                for (var m : net.machines()) {
                    if (m.kind() != MachineKind.ENERGY_REACTOR || !MachineMatterNetwork.visible(monitor.securityMode(), m, viewer)) continue;
                    reactorCount++;
                    maxFlux = Math.max(maxFlux, m.extensions().reactorFlux());
                    totalGen = satAdd(totalGen, Math.max(0L, m.extensions().reactorGenRate()));
                }
                yield Reading.simple(maxFlux, reactorCount, totalGen, true);
            }
            case NETWORK_STATUS -> sampleNetworkStatus(monitor, net, viewer);
            case OVERVIEW -> sampleOverview(monitor, net, viewer);
            case TANK_LEVEL, QUANTUM_ENERGY -> Reading.EMPTY;
        };
    }

    private static Reading sampleSubstance(MatterMonitorBlockEntity monitor, ServerLevel server, MachineMatterNetwork net,
                                           @Nullable Player viewer, NetworkRateTracker tracker, PrimalRateWindow primalTracker) {
        var inv = net.telemetryInventory(monitor.securityMode(), viewer);
        long primalAmt = net.primalAmount(monitor.securityMode(), viewer);
        long primalCap = net.primalCapacity(monitor.securityMode(), viewer);
        long primalRate = primalTracker.record(primalAmt, server.getGameTime());
        if (inv != null) {
            tracker.recordSample(inv, server.getGameTime());
        } else {
            tracker.reset();
        }
        Map<SubstanceKey, Long> rates = tracker.ratesPerMinute();

        List<WallRow> rows = List.of();
        if (monitor.isMultiPanelWall() && (inv != null || primalCap > 0L || primalAmt > 0L)) {
            var options = monitor.options();
            if (!monitor.watchlist().isEmpty()) {
                rows = buildWatchlistRows(monitor.watchlist(), inv, rates, primalAmt, primalCap, primalRate,
                        options.listSort(), options.maxListRows());
            } else if (monitor.target() == null) {
                rows = buildTopSubstanceRows(inv, rates, primalAmt, primalCap, primalRate,
                        options.listSort(), options.maxListRows());
            }
        }

        // On multi-panel walls with an active Watchlist, align primary metric & alarm subject with Watchlist #1 (P2-08).
        SubstanceKey primaryKey = monitor.effectiveSubstanceTarget();
        if (primaryKey != null && ReservedSubstances.reserved(primaryKey)) {
            return Reading.withRows(primalAmt, primalCap, primalRate, true, rows);
        }
        if (inv == null) {
            return Reading.withRows(0L, 0L, 0L, !rows.isEmpty(), rows);
        }
        if (primaryKey == null) {
            return rows.isEmpty()
                    ? Reading.simple(0L, 0L, 0L, true)
                    : Reading.withRows(inv.total(), inv.capacity(), 0L, true, rows);
        }
        return Reading.withRows(inv.amount(primaryKey), inv.capacity(), rates.getOrDefault(primaryKey, 0L), true, rows);
    }

    private static List<WallRow> buildWatchlistRows(List<SubstanceKey> keys, @Nullable MatterNetworkInventory inv,
                                                    Map<SubstanceKey, Long> rates, long primalAmt, long primalCap, long primalRate,
                                                    MatterMonitorOptions.ListSort sort, int maxRows) {
        record WatchEntry(int index, SubstanceKey key, long amount, long capacity, long rate, int pct, WallRow row) {}
        var entries = new ArrayList<WatchEntry>(Math.min(MAX_WALL_ROWS, keys.size()));
        int idx = 0;
        for (SubstanceKey key : keys) {
            if (entries.size() >= MAX_WALL_ROWS) break;
            boolean primal = ReservedSubstances.reserved(key);
            long amt = primal ? primalAmt : (inv != null ? inv.amount(key) : 0L);
            long cap = primal ? primalCap : (inv != null ? inv.capacity() : 0L);
            long rate = primal ? primalRate : rates.getOrDefault(key, 0L);
            int pct = cap > 0L ? safePercent(amt, cap) : -1;
            entries.add(new WatchEntry(idx++, key, amt, cap, rate, pct, makeSubstanceRow(key, amt, rate, pct)));
        }
        if (sort == MatterMonitorOptions.ListSort.LOWEST) {
            entries.sort(Comparator.comparingInt((WatchEntry e) -> e.pct() < 0 ? 101 : e.pct())
                    .thenComparingLong(WatchEntry::amount)
                    .thenComparingInt(WatchEntry::index));
        } else if (sort == MatterMonitorOptions.ListSort.NAME) {
            entries.sort(Comparator.comparing((WatchEntry e) -> e.row().label()).thenComparingInt(WatchEntry::index));
        }
        int limit = Math.min(Math.clamp(maxRows, MatterMonitorOptions.MIN_LIST_ROWS, MAX_WALL_ROWS), entries.size());
        var rows = new ArrayList<WallRow>(limit);
        for (int i = 0; i < limit; i++) rows.add(entries.get(i).row());
        return List.copyOf(rows);
    }

    private static List<WallRow> buildTopSubstanceRows(@Nullable MatterNetworkInventory inv,
                                                       Map<SubstanceKey, Long> rates, long primalAmt, long primalCap, long primalRate,
                                                       MatterMonitorOptions.ListSort sort, int maxRows) {
        record Entry(SubstanceKey key, long amount, int pct) {}
        Comparator<Entry> cmp = switch (sort) {
            case LOWEST -> Comparator.comparingInt((Entry e) -> e.pct() < 0 ? 101 : e.pct())
                    .thenComparingLong(Entry::amount).thenComparing(Entry::key);
            case NAME -> Comparator.comparing((Entry e) -> e.key().id().path()).thenComparing(Entry::key);
            default -> Comparator.comparingLong(Entry::amount).reversed().thenComparing(Entry::key);
        };
        int limit = Math.clamp(maxRows, MatterMonitorOptions.MIN_LIST_ROWS, MAX_WALL_ROWS);
        var selected = new MonitorRows<>(limit, cmp);
        if (inv != null) {
            long cap = inv.capacity();
            for (var entry : inv.contents().entrySet()) {
                long amount = entry.getValue();
                if (amount > 0L) selected.offer(new Entry(entry.getKey(), amount, cap > 0L ? safePercent(amount, cap) : -1));
            }
        }
        if (primalAmt > 0L) {
            int pct = primalCap > 0L ? safePercent(primalAmt, primalCap) : -1;
            selected.offer(new Entry(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID), primalAmt, pct));
        }
        var rows = new ArrayList<WallRow>(limit);
        for (var entry : selected.visible()) {
            long rate = ReservedSubstances.reserved(entry.key()) ? primalRate : rates.getOrDefault(entry.key(), 0L);
            rows.add(makeSubstanceRow(entry.key(), entry.amount(), rate, entry.pct()));
        }
        return List.copyOf(rows);
    }

    private static WallRow makeSubstanceRow(SubstanceKey key, long amount, long rate, int pct) {
        boolean primal = ReservedSubstances.reserved(key);
        String label;
        if (primal) {
            label = "PRIMAL";
        } else {
            String path = key.id().path().replace('_', ' ');
            if (path.length() > 14) path = path.substring(0, 14);
            label = path.toUpperCase(Locale.ROOT) + " [" + key.phase().name().charAt(0) + "]";
        }
        String amtText = formatCompactQty(amount);
        String rateText = rate == 0L ? "0/m" : (rate > 0L ? "+" : "") + formatCompactQty(rate) + "/m";
        int color = primal ? 0xFF8A5CFF : switch (key.phase()) {
            case LIQUID -> 0xFF7BBDE5;
            case GAS -> 0xFFC5A8E5;
            default -> 0xFF52D7C8;
        };
        return new WallRow(label, amtText, rateText, pct, color);
    }

    private static String formatCompactQty(long value) {
        long abs = value == Long.MIN_VALUE ? Long.MAX_VALUE : Math.abs(value);
        String sign = value < 0L ? "-" : "";
        if (abs >= 1_000_000_000L) return sign + String.format(Locale.ROOT, "%.1fG", abs / 1_000_000_000.0);
        if (abs >= 1_000_000L) return sign + String.format(Locale.ROOT, "%.1fM", abs / 1_000_000.0);
        if (abs >= 10_000L) return sign + String.format(Locale.ROOT, "%.1fk", abs / 1_000.0);
        if (abs >= 1_000L) return sign + String.format(Locale.ROOT, "%.2fk", abs / 1_000.0);
        return Long.toString(value);
    }

    private static Reading sampleNetworkStatus(MatterMonitorBlockEntity monitor, MachineMatterNetwork net, @Nullable Player viewer) {
        long active = 0L, total = 0L, stalled = 0L;
        MonitorRows<MachineBlockEntity> stalledList = null;
        if (monitor.isMultiPanelWall()) {
            Comparator<MachineBlockEntity> order = monitor.options().listSort() == MatterMonitorOptions.ListSort.NAME
                    ? Comparator.comparing((MachineBlockEntity m) -> !m.customName().isEmpty()
                            ? m.customName().toLowerCase(Locale.ROOT) : m.kind().id())
                    : Comparator.comparing(m -> m.getLevel() == null ? "" : m.getLevel().dimension().identifier().toString());
            int limit = Math.clamp(monitor.options().maxListRows(), MatterMonitorOptions.MIN_LIST_ROWS, MAX_WALL_ROWS);
            stalledList = new MonitorRows<>(limit, order.thenComparing(BlockEntity::getBlockPos));
        }
        for (var w : net.workers()) {
            if (!MachineMatterNetwork.visible(monitor.securityMode(), w, viewer)) continue;
            total++;
            if (TerminalMonitorCollector.isWorkingStatus(w)) active++;
            else if (TerminalMonitorCollector.isStalledStatus(w.work().status)) {
                stalled++;
                if (stalledList != null) stalledList.offer(w);
            }
        }
        List<WallRow> rows = List.of();
        if (stalledList != null && stalled > 0) {
            var built = new ArrayList<WallRow>(MAX_WALL_ROWS);
            for (var w : stalledList.visible()) {
                String name = !w.customName().isEmpty() ? w.customName() : formatMachineLabel(w.kind().id());
                String reason = formatStalledReason(w.work().status);
                int color = isCriticalStall(w.work().status) ? 0xFFEA4848 : 0xFFE3A94B;
                built.add(new WallRow(name, reason, "", -1, color));
            }
            rows = List.copyOf(built);
        }
        return Reading.withRows(active, total, stalled, true, rows);
    }

    private static String formatMachineLabel(String id) {
        String clean = id.replace("_controller", "").replace('_', ' ').strip();
        if (clean.isEmpty()) return "MACHINE";
        var sb = new StringBuilder(clean.length());
        boolean cap = true;
        for (int i = 0; i < clean.length(); i++) {
            char ch = clean.charAt(i);
            sb.append(cap ? Character.toUpperCase(ch) : ch);
            cap = ch == ' ';
        }
        return sb.toString();
    }

    private static String formatStalledReason(@Nullable String status) {
        if (status == null || status.isEmpty()) return "STALLED";
        return switch (status) {
            case "missing_energy", "missing_power", "no_power" -> "NO ENERGY";
            case "output_full", "output_blocked" -> "OUTPUT FULL";
            case "missing_matter", "missing_ingredients", "missing_inputs", "missing_input" -> "MISSING MATTER";
            case "missing_storage", "storage_full" -> "NO STORAGE";
            case "missing_network", "no_network" -> "NO NETWORK";
            case "generator_fuel", "missing_fuel" -> "NO FUEL";
            case "missing_coolant" -> "NO COOLANT";
            case "unformed", "incomplete_structure" -> "UNFORMED";
            case "missing_sample", "missing_catalyst" -> "NO SAMPLE";
            case "unsupported_data" -> "LOCKED DATA";
            default -> status.replace('_', ' ').toUpperCase(Locale.ROOT);
        };
    }

    private static boolean isCriticalStall(@Nullable String status) {
        if (status == null) return false;
        return status.contains("energy") || status.contains("power") || status.contains("coolant")
                || status.contains("network") || status.contains("unsupported") || status.contains("unformed");
    }

    private static Reading sampleOverview(MatterMonitorBlockEntity monitor, MachineMatterNetwork net, @Nullable Player viewer) {
        var energy = TerminalMonitorCollector.collectEnergy(net, viewer, monitor.securityMode());
        long active = 0L, total = 0L, stalled = 0L;
        for (var w : net.workers()) {
            if (!MachineMatterNetwork.visible(monitor.securityMode(), w, viewer)) continue;
            total++;
            if (TerminalMonitorCollector.isWorkingStatus(w)) active++;
            else if (TerminalMonitorCollector.isStalledStatus(w.work().status)) stalled++;
        }
        long primalAmt = net.primalAmount(monitor.securityMode(), viewer);
        long primalCap = net.primalCapacity(monitor.securityMode(), viewer);
        var inv = net.telemetryInventory(monitor.securityMode(), viewer);
        long used = inv != null ? inv.total() : 0L;
        long cap = inv != null ? inv.capacity() : 0L;
        long netFe = energy.generatedPerTick() - energy.consumedPerTick();
        var data = new OverviewData(energy.stored(), energy.capacity(), netFe, active, total, stalled, primalAmt, primalCap, used, cap);
        long energyPct = safePercent(energy.stored(), energy.capacity());
        return new Reading(energyPct, 100L, netFe, true, "", 0, "%", "", data, List.of());
    }

    private static long satAdd(long a, long b) {
        if (b <= 0L) return a;
        return Long.MAX_VALUE - a < b ? Long.MAX_VALUE : a + b;
    }
}
