package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.evaluateAlert;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.safePercent;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.PrimalRateWindow;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Viewer-scoped readings, trend history, public alarms and change detection for one panel. */
final class MonitorTelemetry {
    private final MatterMonitorBlockEntity monitor;
    Reading currentReading = Reading.EMPTY;
    final MonitorHistory history = new MonitorHistory();
    private @Nullable MonitorSyncSnapshot lastSync;
    int alarmSignal;
    final NetworkRateTracker rateTracker = new NetworkRateTracker();
    final PrimalRateWindow primalRates = new PrimalRateWindow();
    long sampleRevision;
    boolean needsInitialSample = true;

    MonitorTelemetry(MatterMonitorBlockEntity monitor) {
        this.monitor = monitor;
    }

    Reading menuReading(Player viewer, NetworkRateTracker tracker, PrimalRateWindow viewerPrimalRates) {
        if (!monitor.canAccess(viewer)) return Reading.EMPTY;
        if (monitor.securityMode() != SecurityMode.PUBLIC || monitor.displayMode() == DisplayMode.TANK_LEVEL
                || monitor.displayMode() == DisplayMode.QUANTUM_ENERGY) {
            return sample(viewer, tracker, viewerPrimalRates);
        }
        return currentReading;
    }

    /** Viewer-scoped telemetry read for Jade providers (never leaks cached or unauthorized private telemetry). */
    Reading jadeReading(@Nullable Player viewer) {
        if (viewer == null || !monitor.canAccess(viewer)) return Reading.EMPTY;
        if (monitor.securityMode() != SecurityMode.PUBLIC || monitor.displayMode() == DisplayMode.TANK_LEVEL
                || monitor.displayMode() == DisplayMode.QUANTUM_ENERGY) {
            return sample(viewer, new NetworkRateTracker(), new PrimalRateWindow());
        }
        return currentReading;
    }

    private Reading sample(@Nullable Player viewer, NetworkRateTracker tracker, PrimalRateWindow primalTracker) {
        if (!monitor.networkLive() || !(monitor.getLevel() instanceof ServerLevel server)) return Reading.EMPTY;
        if (monitor.displayMode() == DisplayMode.TANK_LEVEL) {
            return MonitorStorageSampler.sample(monitor, server, viewer).reading();
        }
        if (monitor.displayMode() == DisplayMode.QUANTUM_ENERGY) {
            return MonitorQuantumEnergy.sample(monitor, viewer);
        }
        return MonitorNetworkSampler.sample(monitor, server, viewer, tracker, primalTracker);
    }

    private int computeReadingPercent(Reading r) {
        if (!r.ready()) return -1;
        return switch (monitor.displayMode()) {
            case SUBSTANCE -> {
                boolean hasSubject = monitor.target() != null || (monitor.isMultiPanelWall() && !monitor.watchlist().isEmpty());
                yield hasSubject && r.secondary() > 0L ? safePercent(r.primary(), r.secondary()) : -1;
            }
            case NETWORK_ENERGY, QUANTUM_ENERGY, TANK_LEVEL, NETWORK_STATUS -> r.secondary() > 0L ? safePercent(r.primary(), r.secondary()) : -1;
            case REACTOR_FLUX -> (int) Math.clamp(r.primary() / 10L, 0L, 100L);
            case OVERVIEW -> r.overview().energyCap() > 0L ? safePercent(r.overview().energyStored(), r.overview().energyCap()) : -1;
        };
    }

    private int computeAlarmSignal(Reading r) {
        // Physical redstone output is strictly gated to PUBLIC monitors to prevent private threshold telemetry leaks (P1-04).
        if (monitor.locked() || monitor.securityMode() != SecurityMode.PUBLIC || !monitor.redstoneAlarm() || monitor.thresholdMode() == ThresholdMode.OFF || !r.ready()) {
            return 0;
        }
        int pct = computeReadingPercent(r);
        if (pct < 0) return 0;
        return MatterMonitorOptions.alarmStrength(
                evaluateAlert(monitor.thresholdMode(), monitor.warnThreshold(), monitor.critThreshold(), pct),
                monitor.options().redstoneRule());
    }

    private void recordHistorySample(Reading reading, String key, @Nullable BlockEntity source) {
        history.observe(reading.ready(), key, source);
        if (!reading.ready() || !monitor.isMultiPanelWall() || !(monitor.getLevel() instanceof ServerLevel server)) return;
        long now = server.getGameTime();
        long interval = monitor.options().graphWindow().sampleIntervalTicks();
        int percent = computeReadingPercent(reading);
        if (percent >= 0) {
            history.recordPercent(percent, now, interval);
        } else if (monitor.displayMode() == DisplayMode.SUBSTANCE && monitor.effectiveSubstanceTarget() != null) {
            history.recordAmount(reading.primary(), now, interval);
        }
    }

    void refresh() {
        if (monitor.locked() || !monitor.isWallMaster()) return;
        boolean liveNow = monitor.networkLive();
        Reading reading;
        String sourceKey;
        @Nullable BlockEntity sourceBe;
        if (monitor.displayMode() == DisplayMode.TANK_LEVEL && monitor.getLevel() instanceof ServerLevel server) {
            var storageSample = MonitorStorageSampler.sample(monitor, server, null);
            reading = storageSample.reading();
            sourceKey = storageSample.sourceKey();
            sourceBe = storageSample.sourceBe();
        } else {
            reading = sample(null, rateTracker, primalRates);
            sourceKey = monitor.displayMode() == DisplayMode.QUANTUM_ENERGY
                    ? MonitorQuantumEnergy.sourceKey(monitor) : monitor.displayMode().id() + ":" + (monitor.target() == null ? "" : monitor.target()) + ":" + monitor.watchlist()
                    + ":" + (monitor.remoteTargetPos() == null ? "" : monitor.remoteTargetPos().asLong());
            sourceBe = null;
        }
        if (liveNow) needsInitialSample = false;
        sampleRevision++;
        currentReading = reading;
        recordHistorySample(reading, sourceKey, sourceBe);
        int nextAlarm = computeAlarmSignal(reading);
        boolean alarmChanged = nextAlarm != alarmSignal;
        alarmSignal = nextAlarm;
        MonitorWallMembers.updateActive(monitor, monitor.securityMode() == SecurityMode.PUBLIC && reading.ready());
        if (alarmChanged) monitor.notifyWallAlarmNeighbors();
        if (lastSync == null || !lastSync.matches(monitor, currentReading, history)) syncClient();
    }

    void syncClient() {
        lastSync = new MonitorSyncSnapshot(monitor, currentReading);
        if (monitor.getLevel() instanceof ServerLevel server) {
            BlockState state = monitor.getBlockState();
            server.sendBlockUpdated(monitor.getBlockPos(), state, state, Block.UPDATE_CLIENTS);
        }
    }
}
