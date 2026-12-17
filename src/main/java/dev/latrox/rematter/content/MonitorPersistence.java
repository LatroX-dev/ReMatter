package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_WATCHLIST;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/** World storage for monitor settings. Unreadable ownership and security data must lock the entire panel. */
final class MonitorPersistence {
    private MonitorPersistence() {}

    private static final int SCHEMA_VERSION = 1;

    record Header(@Nullable UUID owner, SecurityMode mode, @Nullable String rejection) {}

    /** Keep a recoverable owner even if the remaining data requires a lock. */
    static Header header(CompoundTag raw) {
        UUID owner = null;
        if (raw.get("owner") instanceof StringTag tag) {
            try {
                owner = UUID.fromString(tag.value());
            } catch (IllegalArgumentException ignored) {
                // A missing UUID on a present owner field is rejected below.
            }
        }
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA_VERSION) {
            return new Header(owner, SecurityMode.PRIVATE, "unsupported schema " + raw.get("schema"));
        }
        if (raw.contains("owner") && owner == null) {
            String reason = raw.get("owner") instanceof StringTag ? "invalid owner UUID" : "malformed owner tag";
            return new Header(null, SecurityMode.PRIVATE, reason);
        }
        if (!raw.contains("security")) return new Header(owner, SecurityMode.PUBLIC, null);
        if (!(raw.get("security") instanceof StringTag security)) {
            return new Header(owner, SecurityMode.PRIVATE, "malformed security tag");
        }
        if (!SecurityMode.validName(security.value())) {
            return new Header(owner, SecurityMode.PRIVATE, "invalid security mode '" + security.value() + "'");
        }
        return new Header(owner, SecurityMode.load(security.value()), null);
    }

    static @Nullable SubstanceKey key(String id, String phase) {
        if (id.isEmpty() || id.length() > CellPartitionData.MAX_ID_LENGTH || phase.isEmpty() || phase.length() > 16) {
            return null;
        }
        try {
            return new SubstanceKey(SubstanceId.parse(id), Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    static List<SubstanceKey> watchlist(CompoundTag raw) {
        if (!(raw.get("watchlist") instanceof ListTag list)) return List.of();
        var parsed = new ArrayList<SubstanceKey>(Math.min(MAX_WATCHLIST, list.size()));
        for (int i = 0; i < list.size() && parsed.size() < MAX_WATCHLIST; i++) {
            if (!(list.get(i) instanceof CompoundTag item)) continue;
            var key = key(item.getStringOr("id", ""), item.getStringOr("phase", ""));
            if (key != null) parsed.add(key);
        }
        return MatterMonitorWall.sanitizeWatchlist(parsed);
    }

    static void save(MatterMonitorBlockEntity monitor, ValueOutput output) {
        output.putInt("schema", SCHEMA_VERSION);
        if (monitor.owner() != null) output.putString("owner", monitor.owner().toString());
        if (monitor.securityMode() != SecurityMode.PUBLIC) output.putString("security", monitor.securityMode().getSerializedName());
        if (!monitor.customName().isEmpty()) output.putString("custom_name", monitor.customName());
        if (monitor.displayMode() != DisplayMode.SUBSTANCE) output.putString("mode", monitor.displayMode().id());
        if (monitor.quantumNetworkId() != null) output.store("quantum_network", UUIDUtil.CODEC, monitor.quantumNetworkId());
        if (monitor.target() != null) {
            output.putString("target_id", monitor.target().id().toString());
            output.putString("target_phase", monitor.target().phase().name().toLowerCase(Locale.ROOT));
        }
        if (monitor.thresholdMode() != ThresholdMode.OFF) output.putString("threshold_mode", monitor.thresholdMode().id());
        if (monitor.warnThreshold() != 30) output.putInt("warn_threshold", monitor.warnThreshold());
        if (monitor.critThreshold() != 10) output.putInt("crit_threshold", monitor.critThreshold());
        if (!monitor.wallLinked()) output.putBoolean("wall_linked", false);
        if (!monitor.showBar()) output.putBoolean("show_bar", false);
        if (monitor.redstoneAlarm()) output.putBoolean("redstone_alarm", true);
        monitor.options().saveTo(output);
        if (monitor.storageFilter() != StorageFilter.AUTO) output.putString("storage_filter", monitor.storageFilter().id());
        if (monitor.storageSlot() != 0) output.putInt("storage_slot", monitor.storageSlot());
        if (!monitor.watchlist().isEmpty()) {
            var encoded = new ArrayList<CompoundTag>(monitor.watchlist().size());
            for (var key : monitor.watchlist()) {
                var item = new CompoundTag();
                item.putString("id", key.id().toString());
                item.putString("phase", key.phase().name().toLowerCase(Locale.ROOT));
                encoded.add(item);
            }
            output.store("watchlist", CompoundTag.CODEC.listOf(), encoded);
        }
        if (monitor.remoteTargetPos() != null) {
            output.putLong("remote_pos", monitor.remoteTargetPos().asLong());
            output.putString("remote_face", monitor.remoteTargetFace().getName());
            if (!monitor.remoteTargetLabel().isEmpty()) output.putString("remote_label", monitor.remoteTargetLabel());
            if (monitor.remoteTargetBlock() != null) output.putString("remote_block", monitor.remoteTargetBlock().toString());
        }
        if (monitor.wallWidth() != 1) output.putInt("wall_w", monitor.wallWidth());
        if (monitor.wallHeight() != 1) output.putInt("wall_h", monitor.wallHeight());
        if (monitor.masterOffsetX() != 0) output.putInt("wall_ox", monitor.masterOffsetX());
        if (monitor.masterOffsetY() != 0) output.putInt("wall_oy", monitor.masterOffsetY());
    }
}
