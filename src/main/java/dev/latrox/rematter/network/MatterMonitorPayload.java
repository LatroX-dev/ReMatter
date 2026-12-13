package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.MatterMonitorBlockEntity;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import dev.latrox.rematter.content.MatterMonitorMenu;
import dev.latrox.rematter.content.MatterMonitorOptions;
import dev.latrox.rematter.content.MatterMonitorWall;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

/** Network payloads for Matter Monitor C2S configuration and S2C telemetry state. */
public final class MatterMonitorPayload {
    private MatterMonitorPayload() {}

    public record Configure(int containerId, DisplayMode displayMode, @Nullable SubstanceKey target,
                            ThresholdMode thresholdMode, int warnThreshold, int critThreshold,
                            boolean showBar, boolean redstoneAlarm, StorageFilter storageFilter,
                            int storageSlot, List<SubstanceKey> watchlist,
                            MatterMonitorOptions options) implements CustomPacketPayload {
        public Configure(int containerId, DisplayMode displayMode, @Nullable SubstanceKey target,
                         ThresholdMode thresholdMode, int warnThreshold, int critThreshold,
                         boolean showBar, boolean redstoneAlarm, StorageFilter storageFilter,
                         int storageSlot, List<SubstanceKey> watchlist) {
            this(containerId, displayMode, target, thresholdMode, warnThreshold, critThreshold,
                    showBar, redstoneAlarm, storageFilter, storageSlot, watchlist, MatterMonitorOptions.DEFAULT);
        }
        public static final Type<Configure> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_monitor_configure"));
        public Configure {
            if (displayMode == null) displayMode = DisplayMode.SUBSTANCE;
            if (thresholdMode == null) thresholdMode = ThresholdMode.OFF;
            if (storageFilter == null) storageFilter = StorageFilter.AUTO;
            if (options == null) options = MatterMonitorOptions.DEFAULT;
            warnThreshold = Math.clamp(warnThreshold, 0, 100);
            critThreshold = Math.clamp(critThreshold, 0, 100);
            storageSlot = Math.clamp(storageSlot, 0, MatterMonitorBlockEntity.MAX_STORAGE_SLOT);
            watchlist = MatterMonitorBlockEntity.sanitizeWatchlist(watchlist);
            if (containerId < 0 || (target != null && target.id().toString().length() > CellPartitionData.MAX_ID_LENGTH)) {
                throw new IllegalArgumentException("Invalid Matter Monitor configuration");
            }
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Configure> CODEC = new StreamCodec<>() {
            @Override public Configure decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                DisplayMode mode = buf.readEnum(DisplayMode.class);
                SubstanceKey tgt = buf.readBoolean() ? CellTransferPayload.readKey(buf) : null;
                ThresholdMode tMode = buf.readEnum(ThresholdMode.class);
                int warn = buf.readVarInt();
                int crit = buf.readVarInt();
                boolean bar = buf.readBoolean();
                boolean rs = buf.readBoolean();
                StorageFilter sf = buf.readEnum(StorageFilter.class);
                int slot = buf.readVarInt();
                int count = buf.readVarInt();
                if (count < 0 || count > MatterMonitorBlockEntity.MAX_WATCHLIST) {
                    throw new IllegalArgumentException("Invalid Matter Monitor watchlist size: " + count);
                }
                var watch = new ArrayList<SubstanceKey>(count);
                for (int i = 0; i < count; i++) watch.add(CellTransferPayload.readKey(buf));
                MatterMonitorOptions opts = MatterMonitorOptions.readBuf(buf);
                return new Configure(cid, mode, tgt, tMode, warn, crit, bar, rs, sf, slot, watch, opts);
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Configure payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeEnum(payload.displayMode);
                buf.writeBoolean(payload.target != null);
                if (payload.target != null) CellTransferPayload.writeKey(buf, payload.target);
                buf.writeEnum(payload.thresholdMode);
                buf.writeVarInt(payload.warnThreshold);
                buf.writeVarInt(payload.critThreshold);
                buf.writeBoolean(payload.showBar);
                buf.writeBoolean(payload.redstoneAlarm);
                buf.writeEnum(payload.storageFilter);
                buf.writeVarInt(payload.storageSlot);
                buf.writeVarInt(payload.watchlist.size());
                for (var key : payload.watchlist) CellTransferPayload.writeKey(buf, key);
                payload.options.writeBuf(buf);
            }
        };
        @Override public Type<Configure> type() { return TYPE; }
    }

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_monitor_rename"));
        public Rename {
            if (containerId < 0) throw new IllegalArgumentException("Invalid containerId");
            customName = CustomNames.sanitize(customName);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> CODEC = new StreamCodec<>() {
            @Override public Rename decode(RegistryFriendlyByteBuf buf) { return new Rename(buf.readVarInt(), buf.readUtf(CustomNames.MAX_LENGTH)); }
            @Override public void encode(RegistryFriendlyByteBuf buf, Rename payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
            }
        };
        @Override public Type<Rename> type() { return TYPE; }
    }

    public record State(int containerId, DisplayMode displayMode, @Nullable SubstanceKey target,
                        ThresholdMode thresholdMode, int warnThreshold, int critThreshold,
                        int wallWidth, int wallHeight,
                        boolean wallLinked, boolean showBar, boolean redstoneAlarm,
                        StorageFilter storageFilter, int storageSlot, List<SubstanceKey> watchlist,
                        @Nullable BlockPos remotePos, String remoteLabel,
                        long primaryValue, long secondaryValue, long trendValue,
                        boolean networkReady, String detailLabel, int detailColor, String detailUnit, String detailSub,
                        OverviewData overview, String customName,
                        MatterMonitorOptions options) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_monitor_state"));
        public State {
            if (displayMode == null) displayMode = DisplayMode.SUBSTANCE;
            if (thresholdMode == null) thresholdMode = ThresholdMode.OFF;
            if (storageFilter == null) storageFilter = StorageFilter.AUTO;
            if (options == null) options = MatterMonitorOptions.DEFAULT;
            warnThreshold = Math.clamp(warnThreshold, 0, 100);
            critThreshold = Math.clamp(critThreshold, 0, 100);
            storageSlot = Math.clamp(storageSlot, 0, MatterMonitorBlockEntity.MAX_STORAGE_SLOT);
            watchlist = MatterMonitorBlockEntity.sanitizeWatchlist(watchlist);
            wallWidth = Math.clamp(wallWidth, 1, MatterMonitorWall.MAX_WIDTH);
            wallHeight = Math.clamp(wallHeight, 1, MatterMonitorWall.MAX_HEIGHT);
            remoteLabel = remoteLabel == null ? "" : remoteLabel.length() > MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH
                    ? remoteLabel.substring(0, MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH) : remoteLabel;
            detailLabel = detailLabel == null ? "" : detailLabel.length() > MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH
                    ? detailLabel.substring(0, MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH) : detailLabel;
            detailUnit = detailUnit == null ? "" : detailUnit.length() > MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH
                    ? detailUnit.substring(0, MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH) : detailUnit;
            detailSub = detailSub == null ? "" : detailSub.length() > MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH
                    ? detailSub.substring(0, MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH) : detailSub;
            if (overview == null) overview = OverviewData.EMPTY;
            customName = CustomNames.sanitize(customName);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = new StreamCodec<>() {
            @Override public State decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                DisplayMode mode = buf.readEnum(DisplayMode.class);
                SubstanceKey tgt = buf.readBoolean() ? CellTransferPayload.readKey(buf) : null;
                ThresholdMode tMode = buf.readEnum(ThresholdMode.class);
                int warn = buf.readVarInt();
                int crit = buf.readVarInt();
                int ww = buf.readVarInt();
                int wh = buf.readVarInt();
                boolean wl = buf.readBoolean();
                boolean sb = buf.readBoolean();
                boolean ra = buf.readBoolean();
                StorageFilter sf = buf.readEnum(StorageFilter.class);
                int ss = buf.readVarInt();
                int wCount = buf.readVarInt();
                if (wCount < 0 || wCount > MatterMonitorBlockEntity.MAX_WATCHLIST) {
                    throw new IllegalArgumentException("Invalid Matter Monitor state watchlist size: " + wCount);
                }
                var watch = new ArrayList<SubstanceKey>(wCount);
                for (int i = 0; i < wCount; i++) watch.add(CellTransferPayload.readKey(buf));
                BlockPos rPos = buf.readBoolean() ? buf.readBlockPos() : null;
                String rLbl = rPos != null ? buf.readUtf(MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH) : "";
                return new State(
                        cid, mode, tgt, tMode, warn, crit, ww, wh, wl, sb, ra, sf, ss, watch, rPos, rLbl,
                        buf.readVarLong(),
                        buf.readVarLong(),
                        buf.readLong(),
                        buf.readBoolean(),
                        buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH),
                        buf.readInt(),
                        buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH),
                        buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH),
                        OverviewData.readBuf(buf),
                        buf.readUtf(CustomNames.MAX_LENGTH),
                        MatterMonitorOptions.readBuf(buf));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, State payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeEnum(payload.displayMode);
                buf.writeBoolean(payload.target != null);
                if (payload.target != null) CellTransferPayload.writeKey(buf, payload.target);
                buf.writeEnum(payload.thresholdMode);
                buf.writeVarInt(payload.warnThreshold);
                buf.writeVarInt(payload.critThreshold);
                buf.writeVarInt(payload.wallWidth);
                buf.writeVarInt(payload.wallHeight);
                buf.writeBoolean(payload.wallLinked);
                buf.writeBoolean(payload.showBar);
                buf.writeBoolean(payload.redstoneAlarm);
                buf.writeEnum(payload.storageFilter);
                buf.writeVarInt(payload.storageSlot);
                buf.writeVarInt(payload.watchlist.size());
                for (var key : payload.watchlist) CellTransferPayload.writeKey(buf, key);
                buf.writeBoolean(payload.remotePos != null);
                if (payload.remotePos != null) {
                    buf.writeBlockPos(payload.remotePos);
                    buf.writeUtf(payload.remoteLabel, MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH);
                }
                buf.writeVarLong(Math.max(0L, payload.primaryValue));
                buf.writeVarLong(Math.max(0L, payload.secondaryValue));
                buf.writeLong(payload.trendValue);
                buf.writeBoolean(payload.networkReady);
                buf.writeUtf(payload.detailLabel, MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH);
                buf.writeInt(payload.detailColor);
                buf.writeUtf(payload.detailUnit, MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH);
                buf.writeUtf(payload.detailSub, MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH);
                payload.overview.writeBuf(buf);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
                payload.options.writeBuf(buf);
            }
        };
        @Override public Type<State> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("4");
        registrar.playToServer(Configure.TYPE, Configure.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof MatterMonitorMenu menu
                    && menu.containerId == payload.containerId) {
                menu.configureFromClient(player, payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof MatterMonitorMenu menu
                    && menu.containerId == payload.containerId) {
                menu.renameFromClient(player, payload.customName);
            }
        });
        registrar.playToClient(State.TYPE, State.CODEC, (payload, ctx) -> {
            if (ctx.player().containerMenu instanceof MatterMonitorMenu menu && menu.containerId == payload.containerId) {
                menu.acceptState(payload);
            }
        });
    }
}
