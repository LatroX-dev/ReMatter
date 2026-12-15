package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Last data sent by a monitor. Compare without allocating on unchanged samples. */
final class MonitorSyncSnapshot {
    private final Reading reading;
    private final DisplayMode mode;
    private final @Nullable SubstanceKey target;
    private final ThresholdMode thresholdMode;
    private final int warn;
    private final int crit;
    private final boolean wallLinked;
    private final boolean showBar;
    private final boolean redstoneAlarm;
    private final MatterMonitorOptions options;
    private final StorageFilter storageFilter;
    private final int storageSlot;
    private final boolean hasRemote;
    private final boolean watchlistActive;
    private final String customName;
    private final byte[] history;

    MonitorSyncSnapshot(MatterMonitorBlockEntity monitor, Reading reading) {
        this.reading = reading;
        mode = monitor.displayMode();
        target = monitor.target();
        thresholdMode = monitor.thresholdMode();
        warn = monitor.warnThreshold();
        crit = monitor.critThreshold();
        wallLinked = monitor.wallLinked();
        showBar = monitor.showBar();
        redstoneAlarm = monitor.redstoneAlarm();
        options = monitor.options();
        storageFilter = monitor.storageFilter();
        storageSlot = monitor.storageSlot();
        hasRemote = monitor.remoteTargetPos() != null;
        watchlistActive = monitor.watchlistActive();
        customName = monitor.customName();
        history = monitor.history();
    }

    boolean matches(MatterMonitorBlockEntity monitor, Reading current, MonitorHistory samples) {
        return reading.equals(current) && mode == monitor.displayMode() && Objects.equals(target, monitor.target())
                && thresholdMode == monitor.thresholdMode() && warn == monitor.warnThreshold() && crit == monitor.critThreshold()
                && wallLinked == monitor.wallLinked() && showBar == monitor.showBar() && redstoneAlarm == monitor.redstoneAlarm()
                && options.equals(monitor.options()) && storageFilter == monitor.storageFilter() && storageSlot == monitor.storageSlot()
                && hasRemote == (monitor.remoteTargetPos() != null) && watchlistActive == monitor.watchlistActive()
                && customName.equals(monitor.customName()) && samples.matches(history);
    }
}
