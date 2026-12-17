package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_REMOTE_RANGE;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_STORAGE_SLOT;
import static dev.latrox.rematter.content.MatterMonitorWall.sanitizeWatchlist;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.ValueInput;
import org.jspecify.annotations.Nullable;

/** Display choices and remote binding, independent of ownership and wall geometry. */
final class MonitorPanelSettings {
    String customName = "";
    DisplayMode displayMode = DisplayMode.SUBSTANCE;
    @Nullable SubstanceKey target;
    @Nullable UUID quantumNetwork;
    ThresholdMode thresholdMode = ThresholdMode.OFF;
    int warnThreshold = 30;
    int critThreshold = 10;
    boolean showBar = true;
    boolean redstoneAlarm = false;
    MatterMonitorOptions options = MatterMonitorOptions.DEFAULT;
    StorageFilter storageFilter = StorageFilter.AUTO;
    int storageSlot = 0;
    List<SubstanceKey> watchlist = List.of();
    @Nullable BlockPos remoteTargetPos;
    Direction remoteTargetFace = Direction.UP;
    String remoteTargetLabel = "";
    @Nullable Identifier remoteTargetBlock;

    boolean hasCustomConfig() {
        return displayMode != DisplayMode.SUBSTANCE
                || target != null
                || quantumNetwork != null
                || thresholdMode != ThresholdMode.OFF
                || warnThreshold != 30
                || critThreshold != 10
                || !showBar
                || redstoneAlarm
                || !options.isDefault()
                || storageFilter != StorageFilter.AUTO
                || storageSlot != 0
                || !watchlist.isEmpty()
                || remoteTargetPos != null
                || !customName.isEmpty();
    }

    void adopt(MonitorPanelSettings other, BlockPos worldPosition) {
        this.displayMode = other.displayMode;
        this.target = other.target;
        this.quantumNetwork = other.quantumNetwork;
        this.thresholdMode = other.thresholdMode;
        this.warnThreshold = other.warnThreshold;
        this.critThreshold = other.critThreshold;
        this.showBar = other.showBar;
        this.redstoneAlarm = other.redstoneAlarm;
        this.options = other.options;
        this.storageFilter = other.storageFilter;
        this.storageSlot = other.storageSlot;
        this.watchlist = other.watchlist;
        // Re-verify remote target range from the newly elected master's worldPosition (P2-07).
        if (other.remoteTargetPos != null
                && !other.remoteTargetPos.equals(worldPosition)
                && worldPosition.distSqr(other.remoteTargetPos) <= (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE) {
            this.remoteTargetPos = other.remoteTargetPos;
            this.remoteTargetFace = other.remoteTargetFace;
            this.remoteTargetLabel = other.remoteTargetLabel;
            this.remoteTargetBlock = other.remoteTargetBlock;
        } else {
            clearRemote();
        }
        if (this.customName.isEmpty() && !other.customName.isEmpty()) {
            this.customName = other.customName;
        }
    }

    void clearRemote() {
        remoteTargetPos = null;
        remoteTargetFace = Direction.UP;
        remoteTargetLabel = "";
        remoteTargetBlock = null;
    }

    static String cleanRemoteLabel(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_REMOTE_LABEL_LENGTH ? trimmed.substring(0, MAX_REMOTE_LABEL_LENGTH) : trimmed;
    }

    void load(CompoundTag raw, BlockPos worldPosition) {
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        displayMode = DisplayMode.load(raw.getStringOr("mode", "substance"));
        quantumNetwork = raw.read("quantum_network", UUIDUtil.CODEC).orElse(null);
        target = MonitorPersistence.key(raw.getStringOr("target_id", ""), raw.getStringOr("target_phase", ""));
        thresholdMode = ThresholdMode.load(raw.getStringOr("threshold_mode", "off"));
        warnThreshold = Math.clamp(raw.getIntOr("warn_threshold", 30), 0, 100);
        critThreshold = Math.clamp(raw.getIntOr("crit_threshold", 10), 0, 100);
        showBar = raw.getBooleanOr("show_bar", true);
        redstoneAlarm = raw.getBooleanOr("redstone_alarm", false);
        options = MatterMonitorOptions.loadLenient(raw);
        storageFilter = StorageFilter.load(raw.getStringOr("storage_filter", "auto"));
        storageSlot = Math.clamp(raw.getIntOr("storage_slot", 0), 0, MAX_STORAGE_SLOT);
        watchlist = MonitorPersistence.watchlist(raw);
        if (raw.contains("remote_pos")) {
            BlockPos loadedPos = BlockPos.of(raw.getLongOr("remote_pos", 0L));
            if (worldPosition.distSqr(loadedPos) <= (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE
                    && !loadedPos.equals(worldPosition)) {
                remoteTargetPos = loadedPos;
                Direction parsedFace = Direction.byName(raw.getStringOr("remote_face", "up"));
                remoteTargetFace = parsedFace != null ? parsedFace : Direction.UP;
                remoteTargetLabel = cleanRemoteLabel(raw.getStringOr("remote_label", ""));
                String rawBlock = raw.getStringOr("remote_block", "");
                if (!rawBlock.isEmpty() && rawBlock.length() <= CellPartitionData.MAX_ID_LENGTH) {
                    remoteTargetBlock = Identifier.tryParse(rawBlock);
                }
            }
        }
    }

    void readUpdate(ValueInput input, boolean clientLocked) {
        target = null;
        customName = "";
        showBar = true;
        redstoneAlarm = false;
        options = MatterMonitorOptions.DEFAULT;
        storageFilter = StorageFilter.AUTO;
        storageSlot = 0;
        if (!clientLocked) {
            displayMode = DisplayMode.load(input.getStringOr("mode", "substance"));
            thresholdMode = ThresholdMode.load(input.getStringOr("tmode", "off"));
            warnThreshold = Math.clamp(input.getIntOr("twarn", 30), 0, 100);
            critThreshold = Math.clamp(input.getIntOr("tcrit", 10), 0, 100);
            showBar = input.getBooleanOr("sb", true);
            redstoneAlarm = input.getBooleanOr("ra", false);
            options = MatterMonitorOptions.readUpdateTag(input);
            storageFilter = StorageFilter.load(input.getStringOr("sf", "auto"));
            storageSlot = Math.clamp(input.getIntOr("ss", 0), 0, MAX_STORAGE_SLOT);
            customName = CustomNames.sanitize(input.getStringOr("cn", ""));
            target = MonitorPersistence.key(input.getStringOr("target_id", ""), input.getStringOr("target_phase", ""));
        } else {
            displayMode = DisplayMode.SUBSTANCE;
            thresholdMode = ThresholdMode.OFF;
            warnThreshold = 30;
            critThreshold = 10;
        }
    }
    /** Both the menu and configuration cards use the same normalized values. */
    record Display(DisplayMode mode, @Nullable SubstanceKey subject, ThresholdMode threshold, int warn, int crit,
                   boolean bar, boolean alarm, StorageFilter filter, int slot,
                   List<SubstanceKey> watch, MatterMonitorOptions settings) {
        Display {
            mode = mode == null ? DisplayMode.SUBSTANCE : mode;
            threshold = threshold == null ? ThresholdMode.OFF : threshold;
            warn = Math.clamp(warn, 0, 100);
            crit = Math.clamp(crit, 0, 100);
            filter = filter == null ? StorageFilter.AUTO : filter;
            slot = Math.clamp(slot, 0, MAX_STORAGE_SLOT);
            watch = sanitizeWatchlist(watch);
            settings = settings == null ? MatterMonitorOptions.DEFAULT : settings;
        }

        boolean valid() {
            return subject == null || subject.id().toString().length() <= CellPartitionData.MAX_ID_LENGTH;
        }
    }

    boolean gridChanged(Display next) {
        return options.gridWidth() != next.settings.gridWidth() || options.gridHeight() != next.settings.gridHeight();
    }

    boolean seriesChanged(Display next) {
        return displayMode != next.mode || !Objects.equals(target, next.subject)
                || storageFilter != next.filter || storageSlot != next.slot || !watchlist.equals(next.watch)
                || options.graphWindow() != next.settings.graphWindow();
    }

    boolean styleChanged(Display next) {
        return !options.equals(next.settings) || thresholdMode != next.threshold || warnThreshold != next.warn
                || critThreshold != next.crit || showBar != next.bar || redstoneAlarm != next.alarm;
    }

    void apply(Display next) {
        displayMode = next.mode;
        target = next.subject;
        thresholdMode = next.threshold;
        warnThreshold = next.warn;
        critThreshold = next.crit;
        showBar = next.bar;
        redstoneAlarm = next.alarm;
        options = next.settings;
        storageFilter = next.filter;
        storageSlot = next.slot;
        watchlist = next.watch;
    }

    void bind(BlockPos pos, Direction face, String label, @Nullable Identifier block, boolean switchToStorageIfUnset) {
        remoteTargetPos = pos.immutable();
        remoteTargetFace = face;
        remoteTargetLabel = cleanRemoteLabel(label);
        remoteTargetBlock = block;
        if (switchToStorageIfUnset && displayMode == DisplayMode.SUBSTANCE && target == null && watchlist.isEmpty()) {
            displayMode = DisplayMode.TANK_LEVEL;
        }
    }
}
