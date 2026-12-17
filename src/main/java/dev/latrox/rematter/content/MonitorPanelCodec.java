package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH;
import static dev.latrox.rematter.content.MatterMonitorBlockEntity.MAX_ROW_TEXT;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.WallRow;
import dev.latrox.rematter.network.CellTransferPayload;
import java.util.Locale;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;

/** Dashboard codecs and visibility checks for menu initialization and public block updates. */
final class MonitorPanelCodec {
    private MonitorPanelCodec() {}

    static CompoundTag writeTag(WallRow value) {
        var tag = new CompoundTag();
        tag.putString("l", value.label());
        if (!value.detail().isEmpty()) tag.putString("d", value.detail());
        if (!value.rightText().isEmpty()) tag.putString("r", value.rightText());
        if (value.pct() >= 0) tag.putInt("p", value.pct());
        if (value.color() != 0) tag.putInt("c", value.color());
        return tag;
    }

    static WallRow readWallRow(CompoundTag tag) {
        return new WallRow(
                tag.getStringOr("l", ""),
                tag.getStringOr("d", ""),
                tag.getStringOr("r", ""),
                tag.getIntOr("p", -1),
                tag.getIntOr("c", 0));
    }

    static void writeBuf(WallRow value, RegistryFriendlyByteBuf buf) {
        buf.writeUtf(value.label(), MAX_ROW_TEXT);
        buf.writeUtf(value.detail(), MAX_ROW_TEXT);
        buf.writeUtf(value.rightText(), MAX_ROW_TEXT);
        buf.writeVarInt(value.pct() + 1);
        buf.writeInt(value.color());
    }

    static WallRow readWallRow(RegistryFriendlyByteBuf buf) {
        String l = buf.readUtf(MAX_ROW_TEXT);
        String d = buf.readUtf(MAX_ROW_TEXT);
        String r = buf.readUtf(MAX_ROW_TEXT);
        int p = Math.clamp(buf.readVarInt() - 1, -1, 100);
        int c = buf.readInt();
        return new WallRow(l, d, r, p, c);
    }

    static void writeBuf(OverviewData value, RegistryFriendlyByteBuf buf) {
        buf.writeVarLong(Math.max(0L, value.energyStored()));
        buf.writeVarLong(Math.max(0L, value.energyCap()));
        buf.writeLong(value.netFePerTick());
        buf.writeVarLong(Math.max(0L, value.activeWorkers()));
        buf.writeVarLong(Math.max(0L, value.totalWorkers()));
        buf.writeVarLong(Math.max(0L, value.stalledWorkers()));
        buf.writeVarLong(Math.max(0L, value.primalStored()));
        buf.writeVarLong(Math.max(0L, value.primalCap()));
        buf.writeVarLong(Math.max(0L, value.storageUsed()));
        buf.writeVarLong(Math.max(0L, value.storageCap()));
    }

    static OverviewData readOverviewData(RegistryFriendlyByteBuf buf) {
        return new OverviewData(
                Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()), buf.readLong(),
                Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()),
                Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()),
                Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()));
    }

    static CompoundTag writeTag(OverviewData value) {
        var tag = new CompoundTag();
        tag.putLong("es", value.energyStored());
        tag.putLong("ec", value.energyCap());
        tag.putLong("en", value.netFePerTick());
        tag.putLong("wa", value.activeWorkers());
        tag.putLong("wt", value.totalWorkers());
        tag.putLong("ws", value.stalledWorkers());
        tag.putLong("ps", value.primalStored());
        tag.putLong("pc", value.primalCap());
        tag.putLong("su", value.storageUsed());
        tag.putLong("sc", value.storageCap());
        return tag;
    }

    static OverviewData readOverviewData(CompoundTag tag) {
        return new OverviewData(
                Math.max(0L, tag.getLongOr("es", 0L)),
                Math.max(0L, tag.getLongOr("ec", 0L)),
                tag.getLongOr("en", 0L),
                Math.max(0L, tag.getLongOr("wa", 0L)),
                Math.max(0L, tag.getLongOr("wt", 0L)),
                Math.max(0L, tag.getLongOr("ws", 0L)),
                Math.max(0L, tag.getLongOr("ps", 0L)),
                Math.max(0L, tag.getLongOr("pc", 0L)),
                Math.max(0L, tag.getLongOr("su", 0L)),
                Math.max(0L, tag.getLongOr("sc", 0L)));
    }

    static void writeMenu(MatterMonitorBlockEntity monitor, Reading currentReading,
                          RegistryFriendlyByteBuf buf, boolean clickedWallLinked) {
        buf.writeBlockPos(monitor.getBlockPos());
        buf.writeEnum(monitor.displayMode());
        buf.writeBoolean(monitor.target() != null);
        if (monitor.target() != null) CellTransferPayload.writeKey(buf, monitor.target());
        buf.writeEnum(monitor.thresholdMode());
        buf.writeVarInt(monitor.warnThreshold());
        buf.writeVarInt(monitor.critThreshold());
        buf.writeVarInt(monitor.wallWidth());
        buf.writeVarInt(monitor.wallHeight());
        buf.writeBoolean(clickedWallLinked);
        buf.writeBoolean(monitor.showBar());
        buf.writeBoolean(monitor.redstoneAlarm());
        buf.writeEnum(monitor.storageFilter());
        buf.writeVarInt(monitor.storageSlot());
        buf.writeVarInt(monitor.watchlist().size());
        for (var key : monitor.watchlist()) CellTransferPayload.writeKey(buf, key);
        buf.writeBoolean(monitor.remoteTargetPos() != null);
        if (monitor.remoteTargetPos() != null) {
            buf.writeBlockPos(monitor.remoteTargetPos());
            buf.writeUtf(monitor.remoteTargetLabel(), MAX_REMOTE_LABEL_LENGTH);
        }
        // The init writer has no viewer. Non-public readings arrive via the authenticated menu state.
        boolean visible = !monitor.locked() && monitor.securityMode() == SecurityMode.PUBLIC;
        if (visible && monitor.displayMode() == DisplayMode.QUANTUM_ENERGY) {
            currentReading = MonitorQuantumEnergy.sample(monitor, null);
        }
        MonitorReadingCodec.writeMenu(buf, visible ? currentReading : Reading.EMPTY);
        buf.writeUtf(monitor.customName(), CustomNames.MAX_LENGTH);
        monitor.options().writeBuf(buf);
    }

    static CompoundTag updateTag(MatterMonitorBlockEntity monitor, Reading currentReading, MonitorHistory history) {
        CompoundTag tag = new CompoundTag();
        boolean publicVisible = !monitor.locked() && monitor.securityMode() == SecurityMode.PUBLIC;
        boolean suppressStale = false;
        if (publicVisible && monitor.isWallMaster() && monitor.displayMode() == DisplayMode.TANK_LEVEL
                && monitor.getLevel() instanceof ServerLevel server && server.getServer().isSameThread()) {
            var live = MonitorStorageSampler.sample(monitor, server, null);
            if (!live.reading().ready() || history.stale(live.sourceKey(), live.sourceBe())) {
                suppressStale = true;
            }
        }
        if (publicVisible && monitor.isWallMaster() && monitor.displayMode() == DisplayMode.QUANTUM_ENERGY) {
            currentReading = MonitorQuantumEnergy.sample(monitor, null);
            suppressStale = !currentReading.ready() || history.stale(MonitorQuantumEnergy.sourceKey(monitor), null);
        }
        tag.putBoolean("locked", !publicVisible);
        tag.putInt("ww", monitor.wallWidth());
        tag.putInt("wh", monitor.wallHeight());
        tag.putInt("ox", monitor.masterOffsetX());
        tag.putInt("oy", monitor.masterOffsetY());
        tag.putBoolean("wl", monitor.wallLinked());
        tag.putBoolean("ready", publicVisible && currentReading.ready() && !suppressStale);
        if (publicVisible && monitor.isWallMaster()) {
            tag.putString("mode", monitor.displayMode().id());
            tag.putString("tmode", monitor.thresholdMode().id());
            tag.putInt("twarn", monitor.warnThreshold());
            tag.putInt("tcrit", monitor.critThreshold());
            if (!monitor.showBar()) tag.putBoolean("sb", false);
            if (monitor.redstoneAlarm()) tag.putBoolean("ra", true);
            monitor.options().writeUpdateTag(tag);
            if (monitor.storageFilter() != StorageFilter.AUTO) tag.putString("sf", monitor.storageFilter().id());
            if (monitor.storageSlot() != 0) tag.putInt("ss", monitor.storageSlot());
            if (monitor.remoteTargetPos() != null) tag.putBoolean("hr", true);
            if (monitor.watchlistActive()) tag.putBoolean("wl_act", true);
            if (!monitor.customName().isEmpty()) tag.putString("cn", monitor.customName());
            if (monitor.target() != null) {
                tag.putString("target_id", monitor.target().id().toString());
                tag.putString("target_phase", monitor.target().phase().name().toLowerCase(Locale.ROOT));
            }
            if (!suppressStale) {
                MonitorReadingCodec.write(tag, currentReading, monitor.displayMode());
                if (monitor.isMultiPanelWall() && monitor.options().showGraph() && !history.isEmpty()) {
                    tag.putByteArray("hist", history.copy());
                }
            }
        }
        return tag;
    }
}
