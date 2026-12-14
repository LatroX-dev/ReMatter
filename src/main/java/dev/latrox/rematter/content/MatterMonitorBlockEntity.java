package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.network.CellTransferPayload;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

/**
 * Wall-mounted in-world telemetry panel synced to clients (respecting Private/Trusted visibility).
 * Supports standalone 1x1 panels (via Option 2A Sneak+Place or GUI toggle) and seamless rectangular
 * multi-panel walls up to 5x3 with live Sparklines, Watchlists, Stalled-Worker diagnostics,
 * optional Redstone Alarm output (7 WARN / 15 CRIT), Item/Fluid/Chemical/Energy storage inspection,
 * and chunk-safe Remote Target binding up to {@link #MAX_REMOTE_RANGE} blocks.
 */
public final class MatterMonitorBlockEntity extends BlockEntity implements MenuProvider {
    public static final int MAX_DETAIL_LABEL_LENGTH = 64;
    public static final int MAX_DETAIL_UNIT_LENGTH = 12;
    public static final int MAX_DETAIL_SUB_LENGTH = 32;
    public static final int MAX_REMOTE_LABEL_LENGTH = 48;
    public static final int MAX_STORAGE_SLOT = 8;
    public static final int MAX_WATCHLIST = 6;
    public static final int MAX_WALL_ROWS = 6;
    public static final int MAX_ROW_TEXT = 28;
    public static final int HISTORY_SIZE = 24;
    public static final int MAX_REMOTE_RANGE = 32;
    public static final int MAX_ITEM_SCAN_SLOTS = 256;
    private static final int MAX_TANK_SCAN_SLOTS = 64;
    private static final int SCHEMA_VERSION = 1;
    private static final Set<String> NBT_METADATA_KEYS = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final MapCodec<CompoundTag> RAW_DATA = new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) { return Stream.empty(); }
        @Override public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            var raw = new CompoundTag();
            input.entries().forEach(entry -> ops.getStringValue(entry.getFirst()).result()
                    .filter(key -> !NBT_METADATA_KEYS.contains(key))
                    .ifPresent(key -> raw.put(key, ops.convertTo(NbtOps.INSTANCE, entry.getSecond()))));
            return DataResult.success(raw);
        }
        @Override public <T> RecordBuilder<T> encode(CompoundTag raw, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (String key : raw.keySet()) prefix.add(key, NbtOps.INSTANCE.convertTo(ops, raw.get(key)));
            return prefix;
        }
    };

    public enum DisplayMode {
        SUBSTANCE("substance"),
        NETWORK_ENERGY("network_energy"),
        REACTOR_FLUX("reactor_flux"),
        NETWORK_STATUS("network_status"),
        TANK_LEVEL("tank_level"),
        OVERVIEW("overview");

        private final String id;
        DisplayMode(String id) { this.id = id; }
        public String id() { return id; }
        public DisplayMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static @Nullable DisplayMode tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static DisplayMode load(String raw) {
            DisplayMode parsed = tryLoad(raw);
            return parsed != null ? parsed : SUBSTANCE;
        }
    }

    public enum ThresholdMode {
        OFF("off"),
        LOW_ALERT("low"),
        HIGH_ALERT("high");

        private final String id;
        ThresholdMode(String id) { this.id = id; }
        public String id() { return id; }
        public ThresholdMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static @Nullable ThresholdMode tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static ThresholdMode load(String raw) {
            ThresholdMode parsed = tryLoad(raw);
            return parsed != null ? parsed : OFF;
        }
    }

    public enum StorageFilter {
        AUTO("auto"),
        FLUID("fluid"),
        CHEMICAL("chemical"),
        ENERGY("energy"),
        ITEMS("items");

        private final String id;
        StorageFilter(String id) { this.id = id; }
        public String id() { return id; }
        public StorageFilter next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public StorageFilter previous() { var v = values(); return v[Math.floorMod(ordinal() - 1, v.length)]; }
        public static @Nullable StorageFilter tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static StorageFilter load(String raw) {
            StorageFilter parsed = tryLoad(raw);
            return parsed != null ? parsed : AUTO;
        }
    }

    public enum AlertLevel { NONE, GOOD, WARN, CRIT }

    /** Bounded multi-panel dashboard row (Substance Watchlist / Auto Top-N or Stalled Worker diagnosis). */
    public record WallRow(String label, String detail, String rightText, int pct, int color) {
        public WallRow {
            label = clampText(label, MAX_ROW_TEXT);
            detail = clampText(detail, MAX_ROW_TEXT);
            rightText = clampText(rightText, MAX_ROW_TEXT);
            pct = Math.clamp(pct, -1, 100);
        }

        private static String clampText(@Nullable String s, int max) {
            if (s == null || s.isEmpty()) return "";
            String clean = s.strip();
            return clean.length() > max ? clean.substring(0, max) : clean;
        }

        public CompoundTag writeTag() {
            var tag = new CompoundTag();
            tag.putString("l", label);
            if (!detail.isEmpty()) tag.putString("d", detail);
            if (!rightText.isEmpty()) tag.putString("r", rightText);
            if (pct >= 0) tag.putInt("p", pct);
            if (color != 0) tag.putInt("c", color);
            return tag;
        }

        public static WallRow readTag(CompoundTag tag) {
            return new WallRow(
                    tag.getStringOr("l", ""),
                    tag.getStringOr("d", ""),
                    tag.getStringOr("r", ""),
                    tag.getIntOr("p", -1),
                    tag.getIntOr("c", 0));
        }

        public void writeBuf(RegistryFriendlyByteBuf buf) {
            buf.writeUtf(label, MAX_ROW_TEXT);
            buf.writeUtf(detail, MAX_ROW_TEXT);
            buf.writeUtf(rightText, MAX_ROW_TEXT);
            buf.writeVarInt(pct + 1);
            buf.writeInt(color);
        }

        public static WallRow readBuf(RegistryFriendlyByteBuf buf) {
            String l = buf.readUtf(MAX_ROW_TEXT);
            String d = buf.readUtf(MAX_ROW_TEXT);
            String r = buf.readUtf(MAX_ROW_TEXT);
            int p = Math.clamp(buf.readVarInt() - 1, -1, 100);
            int c = buf.readInt();
            return new WallRow(l, d, r, p, c);
        }
    }

    /** Compact multi-metric dashboard snapshot used by {@link DisplayMode#OVERVIEW}. */
    public record OverviewData(
            long energyStored, long energyCap, long netFePerTick,
            long activeWorkers, long totalWorkers, long stalledWorkers,
            long primalStored, long primalCap,
            long storageUsed, long storageCap) {
        public static final OverviewData EMPTY = new OverviewData(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);

        public void writeBuf(RegistryFriendlyByteBuf buf) {
            buf.writeVarLong(Math.max(0L, energyStored));
            buf.writeVarLong(Math.max(0L, energyCap));
            buf.writeLong(netFePerTick);
            buf.writeVarLong(Math.max(0L, activeWorkers));
            buf.writeVarLong(Math.max(0L, totalWorkers));
            buf.writeVarLong(Math.max(0L, stalledWorkers));
            buf.writeVarLong(Math.max(0L, primalStored));
            buf.writeVarLong(Math.max(0L, primalCap));
            buf.writeVarLong(Math.max(0L, storageUsed));
            buf.writeVarLong(Math.max(0L, storageCap));
        }

        public static OverviewData readBuf(RegistryFriendlyByteBuf buf) {
            return new OverviewData(
                    Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()), buf.readLong(),
                    Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()),
                    Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()),
                    Math.max(0L, buf.readVarLong()), Math.max(0L, buf.readVarLong()));
        }

        public CompoundTag writeTag() {
            var tag = new CompoundTag();
            tag.putLong("es", energyStored);
            tag.putLong("ec", energyCap);
            tag.putLong("en", netFePerTick);
            tag.putLong("wa", activeWorkers);
            tag.putLong("wt", totalWorkers);
            tag.putLong("ws", stalledWorkers);
            tag.putLong("ps", primalStored);
            tag.putLong("pc", primalCap);
            tag.putLong("su", storageUsed);
            tag.putLong("sc", storageCap);
            return tag;
        }

        public static OverviewData readTag(CompoundTag tag) {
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
    }

    /** Lightweight 2-point rate window for Primal Matter reserve trends (u/min). */
    static final class PrimalRateWindow {
        private long lastAmount = -1L;
        private long lastTick = -1L;
        private long ratePerMin;

        void reset() { lastAmount = -1L; lastTick = -1L; ratePerMin = 0L; }

        long record(long amount, long tick) {
            if (lastTick < 0L || tick <= lastTick) {
                lastAmount = amount;
                lastTick = tick;
                ratePerMin = 0L;
                return 0L;
            }
            long dt = tick - lastTick;
            if (dt >= 20L) {
                long delta = amount - lastAmount;
                ratePerMin = (delta / dt) * 1200L + ((delta % dt) * 1200L) / dt;
                lastAmount = amount;
                lastTick = tick;
            }
            return ratePerMin;
        }
    }

    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private DisplayMode displayMode = DisplayMode.SUBSTANCE;
    private @Nullable SubstanceKey target;
    private ThresholdMode thresholdMode = ThresholdMode.OFF;
    private int warnThreshold = 30;
    private int critThreshold = 10;
    private boolean wallLinked = true;
    private boolean showBar = true;
    private boolean redstoneAlarm = false;
    private MatterMonitorOptions options = MatterMonitorOptions.DEFAULT;
    private StorageFilter storageFilter = StorageFilter.AUTO;
    private int storageSlot = 0;
    private List<SubstanceKey> watchlist = List.of();
    private @Nullable BlockPos remoteTargetPos;
    private Direction remoteTargetFace = Direction.UP;
    private String remoteTargetLabel = "";
    private @Nullable Identifier remoteTargetBlock;
    private @Nullable CompoundTag unsupportedData;

    // Multi-panel wall geometry (master is always masterOffsetX==0 && masterOffsetY==0)
    private int wallWidth = 1;
    private int wallHeight = 1;
    private int masterOffsetX = 0;
    private int masterOffsetY = 0;

    // Live telemetry values (primaryValue / secondaryValue / trendValue interpreted per DisplayMode).
    private long primaryValue;
    private long secondaryValue;
    private long trendValue;
    private boolean networkReady;
    private String detailLabel = "";
    private int detailColor;
    private String detailUnit = "";
    private String detailSub = "";
    private OverviewData overview = OverviewData.EMPTY;
    private List<WallRow> wallRows = List.of();
    private byte[] history = new byte[0];
    private long lastHistorySampleTick = Long.MIN_VALUE;
    private long historyPeakScale = 1L;
    private int alarmSignal;

    // Client-synced snapshot values (only populated when PUBLIC so private data never leaks to unprivileged clients).
    private boolean clientLocked;
    private boolean clientHasRemote;
    private boolean clientWatchlistActive;
    private @Nullable MachineMatterNetwork cachedNetwork;
    private final NetworkRateTracker rateTracker = new NetworkRateTracker();
    private final PrimalRateWindow primalRates = new PrimalRateWindow();
    private long sampleRevision;
    private boolean needsInitialSample = true;
    private long wallGeneration = 1L;

    public record Reading(long primary, long secondary, long trend, boolean ready,
                          String detailLabel, int detailColor, String detailUnit, String detailSub,
                          OverviewData overview, List<WallRow> wallRows) {
        public static final Reading EMPTY = new Reading(0L, 0L, 0L, false, "", 0, "", "", OverviewData.EMPTY, List.of());
        static Reading simple(long primary, long secondary, long trend, boolean ready) {
            return new Reading(primary, secondary, trend, ready, "", 0, "", "", OverviewData.EMPTY, List.of());
        }
        static Reading withRows(long primary, long secondary, long trend, boolean ready, List<WallRow> rows) {
            return new Reading(primary, secondary, trend, ready, "", 0, "", "", OverviewData.EMPTY, rows);
        }
        static Reading storage(long primary, long secondary, String label, int color, String unit, String sub) {
            return new Reading(primary, secondary, 0L, true, label, color, unit, sub, OverviewData.EMPTY, List.of());
        }
    }

    private long lastSyncPrimary = Long.MIN_VALUE;
    private long lastSyncSecondary = Long.MIN_VALUE;
    private long lastSyncTrend = Long.MIN_VALUE;
    private boolean lastSyncReady;
    private DisplayMode lastSyncMode = DisplayMode.SUBSTANCE;
    private @Nullable SubstanceKey lastSyncTarget;
    private ThresholdMode lastSyncThresholdMode = ThresholdMode.OFF;
    private int lastSyncWarn = -1, lastSyncCrit = -1;
    private boolean lastSyncWallLinked = true;
    private boolean lastSyncShowBar = true;
    private boolean lastSyncRedstoneAlarm = false;
    private MatterMonitorOptions lastSyncOptions = MatterMonitorOptions.DEFAULT;
    private StorageFilter lastSyncStorageFilter = StorageFilter.AUTO;
    private int lastSyncStorageSlot = -1;
    private boolean lastSyncHasRemote = false;
    private boolean lastSyncWatchlistActive = false;
    private String lastSyncCustomName = "";
    private String lastSyncDetailLabel = "";
    private int lastSyncDetailColor;
    private String lastSyncDetailUnit = "";
    private String lastSyncDetailSub = "";
    private OverviewData lastSyncOverview = OverviewData.EMPTY;
    private List<WallRow> lastSyncWallRows = List.of();
    private byte[] lastSyncHistory = new byte[0];

    public MatterMonitorBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.MATTER_MONITOR_ENTITY.get(), pos, state);
    }

    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public DisplayMode displayMode() { return displayMode; }
    public @Nullable SubstanceKey target() { return target; }
    public ThresholdMode thresholdMode() { return thresholdMode; }
    public int warnThreshold() { return warnThreshold; }
    public int critThreshold() { return critThreshold; }
    public boolean wallLinked() { return wallLinked; }
    public boolean showBar() { return showBar; }
    public boolean redstoneAlarm() { return redstoneAlarm; }
    public MatterMonitorOptions options() { return options; }
    public StorageFilter storageFilter() { return storageFilter; }
    public int storageSlot() { return storageSlot; }
    public List<SubstanceKey> watchlist() { return watchlist; }
    public @Nullable BlockPos remoteTargetPos() { return remoteTargetPos; }
    public Direction remoteTargetFace() { return remoteTargetFace; }
    public String remoteTargetLabel() { return remoteTargetLabel; }
    public @Nullable Identifier remoteTargetBlock() { return remoteTargetBlock; }
    public boolean hasRemoteTarget() { return remoteTargetPos != null || clientHasRemote; }
    public boolean locked() { return unsupportedData != null; }
    public boolean watchlistActive() {
        return level != null && level.isClientSide()
                ? clientWatchlistActive
                : (displayMode == DisplayMode.SUBSTANCE && !watchlist.isEmpty());
    }

    /** Returns the active substance subject driving primary telemetry, GUI preview, Jade, and alarm (P2-05). */
    public @Nullable SubstanceKey effectiveSubstanceTarget() {
        return (isMultiPanelWall() && !watchlist.isEmpty()) ? watchlist.get(0) : target;
    }
    public int wallWidth() { return wallWidth; }
    public int wallHeight() { return wallHeight; }
    public int masterOffsetX() { return masterOffsetX; }
    public int masterOffsetY() { return masterOffsetY; }
    public boolean isWallMaster() { return masterOffsetX == 0 && masterOffsetY == 0; }
    public long wallGeneration() { return wallGeneration; }
    public int alarmSignal() { return alarmSignal; }

    /** Overflow-safe integer percentage in {@code [0, 100]} for arbitrary 64-bit quantities (including {@code Long.MAX_VALUE}). */
    public static int safePercent(long amount, long capacity) {
        return MatterMonitorWall.safePercent(amount, capacity);
    }

    public long primaryValue() { return primaryValue; }
    public long secondaryValue() { return secondaryValue; }
    public long trendValue() { return trendValue; }
    public boolean networkReady() { return networkReady; }
    public String detailLabel() { return detailLabel; }
    public int detailColor() { return detailColor; }
    public String detailUnit() { return detailUnit; }
    public String detailSub() { return detailSub; }
    public OverviewData overview() { return overview; }
    public List<WallRow> wallRows() { return wallRows; }
    public byte[] history() { return history.length == 0 ? history : history.clone(); }
    public boolean clientLocked() { return clientLocked; }

    public static List<SubstanceKey> sanitizeWatchlist(@Nullable List<SubstanceKey> raw) {
        return MatterMonitorWall.sanitizeWatchlist(raw);
    }

    public static AlertLevel evaluateAlert(ThresholdMode mode, int warnPct, int critPct, int pct) {
        if (mode == null || mode == ThresholdMode.OFF) return AlertLevel.NONE;
        int p = Math.clamp(pct, 0, 100);
        int w = Math.clamp(warnPct, 0, 100);
        int c = Math.clamp(critPct, 0, 100);
        if (mode == ThresholdMode.LOW_ALERT) {
            if (p <= c) return AlertLevel.CRIT;
            if (p <= w) return AlertLevel.WARN;
            return AlertLevel.GOOD;
        }
        if (p >= c) return AlertLevel.CRIT;
        if (p >= w) return AlertLevel.WARN;
        return AlertLevel.GOOD;
    }

    public static int alarmStrengthFor(AlertLevel alert) {
        return MatterMonitorWall.alarmStrengthFor(alert);
    }

    public boolean hasCustomConfig() {
        return displayMode != DisplayMode.SUBSTANCE
                || target != null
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

    /** Marks the loaded owning chunk dirty without calling Level.updateNeighbourForOutputSignal (never force-loads neighbor chunks). */
    private void markChunkDirtyOnly() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            level.blockEntityChanged(worldPosition);
        }
    }

    /** Matter Monitors have no comparator output; never invoke Level.updateNeighbourForOutputSignal (P1-04). */
    @Override public void setChanged() {
        markChunkDirtyOnly();
    }

    void adoptConfigFrom(MatterMonitorBlockEntity other) {
        if (locked()) return;
        this.displayMode = other.displayMode;
        this.target = other.target;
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
                && !other.remoteTargetPos.equals(this.worldPosition)
                && this.worldPosition.distSqr(other.remoteTargetPos) <= (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE) {
            this.remoteTargetPos = other.remoteTargetPos;
            this.remoteTargetFace = other.remoteTargetFace;
            this.remoteTargetLabel = other.remoteTargetLabel;
            this.remoteTargetBlock = other.remoteTargetBlock;
        } else {
            this.remoteTargetPos = null;
            this.remoteTargetFace = Direction.UP;
            this.remoteTargetLabel = "";
            this.remoteTargetBlock = null;
        }
        if (this.customName.isEmpty() && !other.customName.isEmpty()) {
            this.customName = other.customName;
        }
        resetHistory();
        markChunkDirtyOnly();
    }

    void clearSlaveConfig() {
        if (locked()) return;
        boolean hadAlarm = alarmSignal != 0;
        if (displayMode == DisplayMode.SUBSTANCE && target == null
                && thresholdMode == ThresholdMode.OFF && warnThreshold == 30 && critThreshold == 10
                && showBar && !redstoneAlarm && options.isDefault()
                && storageFilter == StorageFilter.AUTO && storageSlot == 0
                && watchlist.isEmpty() && remoteTargetPos == null && remoteTargetLabel.isEmpty()
                && remoteTargetBlock == null
                && customName.isEmpty() && primaryValue == 0L && secondaryValue == 0L
                && trendValue == 0L && !networkReady && detailLabel.isEmpty()
                && detailColor == 0 && detailUnit.isEmpty() && detailSub.isEmpty()
                && overview.equals(OverviewData.EMPTY) && wallRows.isEmpty() && history.length == 0
                && !hadAlarm) {
            return;
        }
        displayMode = DisplayMode.SUBSTANCE;
        target = null;
        thresholdMode = ThresholdMode.OFF;
        warnThreshold = 30;
        critThreshold = 10;
        showBar = true;
        redstoneAlarm = false;
        options = MatterMonitorOptions.DEFAULT;
        storageFilter = StorageFilter.AUTO;
        storageSlot = 0;
        watchlist = List.of();
        remoteTargetPos = null;
        remoteTargetFace = Direction.UP;
        remoteTargetLabel = "";
        remoteTargetBlock = null;
        customName = "";
        primaryValue = 0L;
        secondaryValue = 0L;
        trendValue = 0L;
        networkReady = false;
        detailLabel = "";
        detailColor = 0;
        detailUnit = "";
        detailSub = "";
        overview = OverviewData.EMPTY;
        wallRows = List.of();
        resetHistory();
        alarmSignal = 0;
        needsInitialSample = true;
        markChunkDirtyOnly();
        if (hadAlarm) notifySelfAlarmNeighbors();
    }

    void applyWallGeometry(int width, int height, int offX, int offY) {
        int cw = Math.clamp(width, 1, MatterMonitorWall.MAX_WIDTH);
        int ch = Math.clamp(height, 1, MatterMonitorWall.MAX_HEIGHT);
        int cx = Math.clamp(offX, 0, cw - 1);
        int cy = Math.clamp(offY, 0, ch - 1);
        boolean changed = wallWidth != cw || wallHeight != ch || masterOffsetX != cx || masterOffsetY != cy;
        wallWidth = cw;
        wallHeight = ch;
        masterOffsetX = cx;
        masterOffsetY = cy;
        if (changed) {
            wallGeneration++;
            markChunkDirtyOnly();
            syncClient();
            notifySelfAlarmNeighbors();
        }
    }

    private void resetHistory() {
        history = new byte[0];
        lastHistorySampleTick = Long.MIN_VALUE;
        historyPeakScale = 1L;
    }

    /**
     * Resolves the loaded, mutually-consistent bottom-left master tile on the server without ever force-loading chunks.
     * Returns {@code null} if this tile is a slave whose master chunk is unloaded or whose wall membership no longer matches.
     */
    public @Nullable MatterMonitorBlockEntity findLoadedWallMaster() {
        if (isRemoved() || level == null) return null;
        if (locked()) return isWallMaster() ? this : null;
        if (isWallMaster()) {
            if (level instanceof ServerLevel server
                    && server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4) == null) {
                return null;
            }
            return this;
        }
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return null;
        Direction facing = state.getValue(MatterMonitorBlock.FACING);
        Direction left = MatterMonitorWall.wallLeft(facing);
        BlockPos masterPos = worldPosition.relative(left, masterOffsetX).below(masterOffsetY);
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(masterPos.getX() >> 4, masterPos.getZ() >> 4);
            if (chunk == null) return null;
            BlockState masterState = chunk.getBlockState(masterPos);
            if (!(masterState.getBlock() instanceof MatterMonitorBlock)
                    || masterState.getValue(MatterMonitorBlock.FACING) != facing) {
                return null;
            }
            if (chunk.getBlockEntity(masterPos) instanceof MatterMonitorBlockEntity candidate
                    && !candidate.isRemoved() && !candidate.locked() && candidate.isWallMaster()
                    && candidate.wallLinked && wallLinked
                    && candidate.securityMode == securityMode && Objects.equals(candidate.owner, owner)
                    && candidate.wallWidth == wallWidth && candidate.wallHeight == wallHeight
                    && masterOffsetX < candidate.wallWidth && masterOffsetY < candidate.wallHeight) {
                return candidate;
            }
            return null;
        }
        return level.getBlockEntity(masterPos) instanceof MatterMonitorBlockEntity candidate
                && !candidate.isRemoved() && !candidate.locked() && candidate.isWallMaster() ? candidate : null;
    }

    /** Convenience resolver for client rendering and legacy callers; returns {@code this} if unloaded. */
    public MatterMonitorBlockEntity wallMaster() {
        var resolved = findLoadedWallMaster();
        return resolved != null ? resolved : this;
    }

    /** All block positions belonging to this master's wall (just {@code worldPosition} for 1x1 or non-master). */
    public List<BlockPos> wallPositions() {
        if (!isWallMaster() || (wallWidth <= 1 && wallHeight <= 1)) return List.of(worldPosition);
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return List.of(worldPosition);
        Direction right = MatterMonitorWall.wallRight(state.getValue(MatterMonitorBlock.FACING));
        var list = new ArrayList<BlockPos>(wallWidth * wallHeight);
        for (int dx = 0; dx < wallWidth; dx++) {
            for (int dy = 0; dy < wallHeight; dy++) {
                list.add(worldPosition.relative(right, dx).above(dy));
            }
        }
        return list;
    }

    public void setWallLinked(boolean next) {
        if (locked() || wallLinked == next) return;
        List<BlockPos> priorPositions = List.of(worldPosition);
        if (level instanceof ServerLevel server) {
            var priorMaster = findLoadedWallMaster();
            if (priorMaster != null) priorPositions = priorMaster.wallPositions();
        }
        wallLinked = next;
        markChunkDirtyOnly();
        syncClient();
        if (level instanceof ServerLevel server && getBlockState().getBlock() instanceof MatterMonitorBlock) {
            Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
            Block block = getBlockState().getBlock();
            MatterMonitorWall.recomputeAround(server, worldPosition, facing);
            var master = findLoadedWallMaster();
            if (master != null) master.refreshTelemetryNow();
            for (BlockPos p : priorPositions) {
                MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
            }
        }
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        markChunkDirtyOnly();
        syncClient();
    }

    public boolean canManageSecurity(Player player) { return !locked() && MachineAccess.canManage(owner, player); }
    public boolean canAccess(Player player) { return !locked() && MachineAccess.allows(level, owner, securityMode, player); }
    public boolean canRemove(Player player) {
        if (locked()) {
            if (player instanceof FakePlayer || player.isSpectator()) return false;
            if (player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) return true;
            return owner != null && owner.equals(player.getUUID());
        }
        return canAccess(player);
    }

    public boolean stillValid(Player player) {
        if (locked() || !canAccess(player) || isRemoved() || level == null || level.getBlockEntity(worldPosition) != this) return false;
        if (wallWidth <= 1 && wallHeight <= 1) return Container.stillValidBlockEntity(this, player);
        BlockState state = getBlockState();
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return Container.stillValidBlockEntity(this, player);
        Direction right = MatterMonitorWall.wallRight(state.getValue(MatterMonitorBlock.FACING));
        BlockPos farCorner = worldPosition.relative(right, wallWidth - 1).above(wallHeight - 1);
        AABB box = new AABB(
                Math.min(worldPosition.getX(), farCorner.getX()),
                Math.min(worldPosition.getY(), farCorner.getY()),
                Math.min(worldPosition.getZ(), farCorner.getZ()),
                Math.max(worldPosition.getX(), farCorner.getX()) + 1.0,
                Math.max(worldPosition.getY(), farCorner.getY()) + 1.0,
                Math.max(worldPosition.getZ(), farCorner.getZ()) + 1.0);
        return box.distanceToSqr(player.position()) <= 64.0;
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (locked() || !networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        if (level instanceof ServerLevel server && getBlockState().getBlock() instanceof MatterMonitorBlock) {
            Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
            Block block = getBlockState().getBlock();
            List<BlockPos> affectedPositions = new ArrayList<>();
            if (isWallMaster() && (wallWidth > 1 || wallHeight > 1)) {
                Direction right = MatterMonitorWall.wallRight(facing);
                var members = new ArrayList<MatterMonitorBlockEntity>(wallWidth * wallHeight);
                for (int dx = 0; dx < wallWidth; dx++) {
                    for (int dy = 0; dy < wallHeight; dy++) {
                        BlockPos p = worldPosition.relative(right, dx).above(dy);
                        affectedPositions.add(p);
                        var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                        if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                                && !member.isRemoved() && !member.locked() && Objects.equals(member.owner, owner)
                                && member.wallWidth == wallWidth && member.wallHeight == wallHeight
                                && member.masterOffsetX == dx && member.masterOffsetY == dy) {
                            members.add(member);
                        }
                    }
                }
                // Apply security mode to ALL tiles FIRST so slaves and master agree before telemetry & alarm updates (P2-01).
                for (var member : members) {
                    member.applySecuritySilent(next);
                }
            } else {
                affectedPositions.add(worldPosition);
                applySecuritySilent(next);
            }
            // Only linked panels participate in multi-panel wall topology; Solo panels never recompute neighbor walls (P2-02).
            if (wallLinked) {
                MatterMonitorWall.recomputeAround(server, worldPosition, facing);
            }
            var resolvedMaster = findLoadedWallMaster();
            if (resolvedMaster != null) {
                resolvedMaster.refreshTelemetryNow();
            }
            for (BlockPos p : affectedPositions) {
                MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
            }
            return true;
        }
        applySecuritySilent(next);
        return true;
    }

    private void applySecuritySilent(SecurityMode next) {
        securityMode = next;
        if (next != SecurityMode.PUBLIC) {
            alarmSignal = 0;
        }
        if (level != null) level.invalidateCapabilities(worldPosition);
        rateTracker.reset();
        primalRates.reset();
        resetHistory();
        cacheNetwork(null);
        markChunkDirtyOnly();
        touchTopology();
        syncClient();
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    boolean networkLive() {
        if (locked() || !(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || owner == null) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    List<Direction> connectionSides() {
        return List.of(getBlockState().getValue(MatterMonitorBlock.FACING).getOpposite());
    }

    void cacheNetwork(@Nullable MachineMatterNetwork network) { cachedNetwork = network; }

    private static int networkScore(MachineMatterNetwork net) {
        if (!net.managementAvailable()) return 0;
        if (net.ready()) return 4;
        if (!net.machines().isEmpty()) return 3;
        if (net.hasCables()) return 2;
        return 1;
    }

    MachineMatterNetwork matterNetwork(boolean deep) {
        if (cachedNetwork == null || !cachedNetwork.current(this, deep)) {
            cacheNetwork(MachineMatterNetwork.discover(this));
        }
        MachineMatterNetwork best = cachedNetwork;
        int bestScore = networkScore(best);
        if (bestScore >= 4 || !isWallMaster() || (wallWidth <= 1 && wallHeight <= 1)
                || !(level instanceof ServerLevel server)) {
            return best;
        }
        Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
        Direction right = MatterMonitorWall.wallRight(facing);
        for (int dx = 0; dx < wallWidth; dx++) {
            for (int dy = 0; dy < wallHeight; dy++) {
                if (dx == 0 && dy == 0) continue;
                BlockPos p = worldPosition.relative(right, dx).above(dy);
                var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                        && !member.isRemoved() && member.wallLinked
                        && member.securityMode == securityMode && Objects.equals(member.owner, owner)
                        && member.wallWidth == wallWidth && member.wallHeight == wallHeight
                        && member.masterOffsetX == dx && member.masterOffsetY == dy) {
                    var memberNet = member.matterNetworkDirect(deep);
                    int score = networkScore(memberNet);
                    if (score > bestScore) {
                        best = memberNet;
                        bestScore = score;
                        if (bestScore >= 4) return best;
                    }
                }
            }
        }
        return best;
    }

    private MachineMatterNetwork matterNetworkDirect(boolean deep) {
        if (cachedNetwork == null || !cachedNetwork.current(this, deep)) {
            cacheNetwork(MachineMatterNetwork.discover(this));
        }
        return cachedNetwork;
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server && getBlockState().getBlock() instanceof MatterMonitorBlock block) {
            server.scheduleTick(worldPosition, block, 1);
        }
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (securityMode == SecurityMode.PUBLIC) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        // Option 2A: Normal placement links into multi-panel walls; Sneak + Place starts as an independent 1x1 Solo panel.
        if (placer instanceof Player player && !(player instanceof FakePlayer) && player.isShiftKeyDown()) {
            wallLinked = false;
            setChanged();
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) {
            customName = fromItem;
            setChanged();
        }
        UUID next = placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null;
        if (!Objects.equals(owner, next)) {
            owner = next;
            cacheNetwork(null);
            setChanged();
            touchTopology();
        }
    }

    /**
     * Claims an unowned monitor (or its current unowned wall) without triggering premature wall-merge recomputation,
     * used by {@link ConfigurationCardInteractions} directly before link/security mutations so an unowned panel
     * detaching to Solo or switching security never transiently merges with a neighbor wall.
     */
    void claimUnownedBeforeCardApply(Player player) {
        if (locked() || owner != null || player instanceof FakePlayer || player.isSpectator()) return;
        UUID claimed = player.getUUID();
        if (level instanceof ServerLevel server && getBlockState().getBlock() instanceof MatterMonitorBlock) {
            if (isWallMaster() && (wallWidth > 1 || wallHeight > 1)) {
                for (BlockPos p : wallPositions()) {
                    var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                    if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                            && !member.isRemoved() && !member.locked() && member.owner == null) {
                        member.owner = claimed;
                        member.cacheNetwork(null);
                        member.markChunkDirtyOnly();
                        member.touchTopology();
                    }
                }
                return;
            }
        }
        owner = claimed;
        cacheNetwork(null);
        markChunkDirtyOnly();
        touchTopology();
    }

    public boolean interact(Player player) {
        if (locked()) {
            if (!player.level().isClientSide()) {
                player.sendSystemMessage(Component.translatable("status.rematter.unsupported_data"));
            }
            return false;
        }
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            UUID claimed = player.getUUID();
            if (level instanceof ServerLevel server && getBlockState().getBlock() instanceof MatterMonitorBlock) {
                Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
                if (isWallMaster() && (wallWidth > 1 || wallHeight > 1)) {
                    for (BlockPos p : wallPositions()) {
                        var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                        if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity member
                                && !member.isRemoved() && !member.locked() && member.owner == null) {
                            member.owner = claimed;
                            member.cacheNetwork(null);
                            member.markChunkDirtyOnly();
                            member.touchTopology();
                        }
                    }
                } else {
                    owner = claimed;
                    cacheNetwork(null);
                    markChunkDirtyOnly();
                    touchTopology();
                }
                // Only linked panels participate in multi-panel wall topology; claiming a Solo panel never touches neighbor walls (P2-02).
                if (wallLinked) {
                    MatterMonitorWall.recomputeAround(server, worldPosition, facing);
                } else {
                    refreshTelemetryNow();
                }
            } else {
                owner = claimed;
                cacheNetwork(null);
                setChanged();
                touchTopology();
            }
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget) {
        configure(nextMode, nextTarget, thresholdMode, warnThreshold, critThreshold);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit) {
        configure(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                showBar, redstoneAlarm, storageFilter, storageSlot, watchlist);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                          boolean nextShowBar, boolean nextRedstoneAlarm,
                          StorageFilter nextStorageFilter, int nextStorageSlot,
                          @Nullable List<SubstanceKey> nextWatchlist) {
        configure(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                nextShowBar, nextRedstoneAlarm, nextStorageFilter, nextStorageSlot, nextWatchlist, options);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                          boolean nextShowBar, boolean nextRedstoneAlarm,
                          StorageFilter nextStorageFilter, int nextStorageSlot,
                          @Nullable List<SubstanceKey> nextWatchlist,
                          @Nullable MatterMonitorOptions nextOptions) {
        if (locked()) return;
        DisplayMode resolved = nextMode == null ? DisplayMode.SUBSTANCE : nextMode;
        ThresholdMode resolvedThreshold = nextThresholdMode == null ? ThresholdMode.OFF : nextThresholdMode;
        int resolvedWarn = Math.clamp(nextWarn, 0, 100);
        int resolvedCrit = Math.clamp(nextCrit, 0, 100);
        StorageFilter resolvedFilter = nextStorageFilter == null ? StorageFilter.AUTO : nextStorageFilter;
        int resolvedSlot = Math.clamp(nextStorageSlot, 0, MAX_STORAGE_SLOT);
        List<SubstanceKey> resolvedWatch = sanitizeWatchlist(nextWatchlist);
        MatterMonitorOptions resolvedOptions = nextOptions == null ? MatterMonitorOptions.DEFAULT : nextOptions;
        if (nextTarget != null && nextTarget.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        boolean gridChanged = options.gridWidth() != resolvedOptions.gridWidth()
                || options.gridHeight() != resolvedOptions.gridHeight();
        boolean seriesChanged = displayMode != resolved
                || !Objects.equals(target, nextTarget)
                || storageFilter != resolvedFilter
                || storageSlot != resolvedSlot
                || !watchlist.equals(resolvedWatch)
                || options.graphWindow() != resolvedOptions.graphWindow();
        if (!seriesChanged && !gridChanged && options.equals(resolvedOptions)
                && thresholdMode == resolvedThreshold && warnThreshold == resolvedWarn && critThreshold == resolvedCrit
                && showBar == nextShowBar && redstoneAlarm == nextRedstoneAlarm) {
            return;
        }
        List<BlockPos> priorPositions = gridChanged ? wallPositions() : List.of();
        displayMode = resolved;
        target = nextTarget;
        thresholdMode = resolvedThreshold;
        warnThreshold = resolvedWarn;
        critThreshold = resolvedCrit;
        showBar = nextShowBar;
        redstoneAlarm = nextRedstoneAlarm;
        options = resolvedOptions;
        storageFilter = resolvedFilter;
        storageSlot = resolvedSlot;
        watchlist = resolvedWatch;
        primalRates.reset();
        if (seriesChanged) resetHistory();
        markChunkDirtyOnly();
        if (gridChanged && wallLinked && level instanceof ServerLevel server
                && getBlockState().getBlock() instanceof MatterMonitorBlock block) {
            Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
            MatterMonitorWall.recomputeAround(server, worldPosition, facing);
            var resolvedMaster = findLoadedWallMaster();
            if (resolvedMaster != null) resolvedMaster.refreshTelemetryNow();
            syncClient();
            for (BlockPos p : priorPositions) {
                MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
            }
        } else {
            refreshTelemetryNow();
            syncClient();
        }
        if (level instanceof ServerLevel srv && owner != null) {
            dev.latrox.rematter.guide.GuidanceProgress.award(srv, owner, dev.latrox.rematter.guide.GuidanceEvent.NETWORK_LOGISTICS);
        }
    }

    /** Updates explicit grid dimensions in place before a card-paste wall recomputation. */
    void setGridHintBeforeRecompute(int gridWidth, int gridHeight) {
        if (locked()) return;
        MatterMonitorOptions next = options.withGrid(gridWidth, gridHeight);
        if (!options.equals(next)) {
            options = next;
            markChunkDirtyOnly();
        }
    }

    /** Result of a single non-mutating remote-target validation pass (P2-04). */
    public record RemoteTargetCheck(boolean valid, @Nullable Identifier blockId) {
        public static final RemoteTargetCheck INVALID = new RemoteTargetCheck(false, null);
    }

    /**
     * Checks chunk safety before calling {@code getCapability} on an external target:
     * for any double {@link ChestBlock} (including Trapped and Copper chests), BOTH halves must already be loaded
     * via {@code getChunkNow} so {@code DoubleBlockCombiner} never triggers a synchronous chunk load (P1-03).
     */
    public static boolean isExternalTargetChunkSafe(ServerLevel server, BlockPos pos) {
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return false;
        BlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            return server.getChunkSource().getChunkNow(other.getX() >> 4, other.getZ() >> 4) != null;
        }
        return true;
    }

    /**
     * Prevents passive or automated monitor reads from unpacking unopened Vanilla loot tables
     * ({@link RandomizableContainer#getLootTable()}) or bypassing Vanilla container locks (P2-06).
     */
    public static boolean isBlockedVanillaContainer(ServerLevel server, BlockPos pos) {
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return true;
        if (isBlockedContainerEntity(chunk.getBlockEntity(pos))) return true;
        BlockState state = chunk.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock
                && state.hasProperty(ChestBlock.TYPE)
                && state.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            BlockPos other = pos.relative(ChestBlock.getConnectedDirection(state));
            var otherChunk = server.getChunkSource().getChunkNow(other.getX() >> 4, other.getZ() >> 4);
            if (otherChunk == null) return true;
            if (isBlockedContainerEntity(otherChunk.getBlockEntity(other))) return true;
        }
        return false;
    }

    private static boolean isBlockedContainerEntity(@Nullable BlockEntity be) {
        if (be instanceof RandomizableContainer rc && rc.getLootTable() != null) return true;
        return be instanceof BaseContainerBlockEntity base && base.isLocked();
    }

    /** Pure pre-check validating a remote target bind against a specific anchor master position & wall footprint. */
    public RemoteTargetCheck checkRemoteTargetAt(ServerLevel server, Player player,
                                                 BlockPos anchorMasterPos, List<BlockPos> anchorWallPositions,
                                                 @Nullable UUID effectiveOwner, SecurityMode effectiveSecurity,
                                                 BlockPos targetPos, Direction accessFace) {
        if (locked() || targetPos == null || accessFace == null || isRemoved()) return RemoteTargetCheck.INVALID;
        if (targetPos.equals(anchorMasterPos) || anchorWallPositions.contains(targetPos)) return RemoteTargetCheck.INVALID;
        if (anchorMasterPos.distSqr(targetPos) > (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE) return RemoteTargetCheck.INVALID;
        if (!server.getWorldBorder().isWithinBounds(targetPos)) return RemoteTargetCheck.INVALID;
        if (!isExternalTargetChunkSafe(server, targetPos)) return RemoteTargetCheck.INVALID;
        var chunk = server.getChunkSource().getChunkNow(targetPos.getX() >> 4, targetPos.getZ() >> 4);
        if (chunk == null) return RemoteTargetCheck.INVALID;
        if (!server.mayInteract(player, targetPos)) return RemoteTargetCheck.INVALID;
        BlockState targetState = chunk.getBlockState(targetPos);
        Identifier blockId = BuiltInRegistries.BLOCK.getKey(targetState.getBlock());
        BlockEntity be = chunk.getBlockEntity(targetPos);
        if (be instanceof ChemicalTankBlockEntity tank) {
            boolean ok = !tank.locked() && tank.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, tank.owner(), tank.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof StorageBinBlockEntity bin) {
            boolean ok = !bin.locked() && bin.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, bin.owner(), bin.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof FluidPumpBlockEntity pump) {
            boolean ok = !pump.locked() && pump.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, pump.owner(), pump.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            boolean ok = !pad.locked() && pad.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, pad.owner(), pad.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof EnergyCubeBlockEntity cube) {
            boolean ok = !cube.locked() && cube.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, cube.owner(), cube.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof MachineBlockEntity machine) {
            boolean readableEnergy = machine.kind().isEnergyMatrix() || machine.kind().isEnergyReactor() || machine.energyCapacity() > 0L;
            boolean ok = readableEnergy && !machine.hasUnsupportedData() && machine.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, machine.networkOwner(), machine.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be instanceof MachinePortBlockEntity port) {
            var ctrl = port.controller(accessFace);
            if (ctrl == null) ctrl = port.controller(null);
            boolean ok = ctrl != null && !ctrl.hasUnsupportedData() && ctrl.canAccess(player)
                    && allowsReMatterDeviceWith(effectiveOwner, effectiveSecurity, ctrl.networkOwner(), ctrl.securityMode(), player);
            return ok ? new RemoteTargetCheck(true, blockId) : RemoteTargetCheck.INVALID;
        }
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return RemoteTargetCheck.INVALID;
        }
        if (isBlockedVanillaContainer(server, targetPos)) return RemoteTargetCheck.INVALID;
        return hasAnyExternalReadableCap(server, targetPos, accessFace)
                ? new RemoteTargetCheck(true, blockId)
                : RemoteTargetCheck.INVALID;
    }

    /** Pure pre-check validating a remote target bind without mutating ownership or state, returning the bound block ID. */
    public RemoteTargetCheck checkRemoteTarget(ServerLevel server, Player player, BlockPos targetPos, Direction accessFace,
                                               @Nullable SecurityMode plannedSecurity) {
        UUID effectiveOwner = owner != null ? owner
                : (!(player instanceof FakePlayer) && !player.isSpectator() ? player.getUUID() : null);
        SecurityMode effectiveSecurity = plannedSecurity != null ? plannedSecurity : securityMode;
        return checkRemoteTargetAt(server, player, worldPosition, wallPositions(), effectiveOwner, effectiveSecurity, targetPos, accessFace);
    }

    public boolean canBindRemoteTarget(ServerLevel server, Player player, BlockPos targetPos, Direction accessFace) {
        return isWallMaster() && checkRemoteTarget(server, player, targetPos, accessFace, null).valid();
    }

    /**
     * Checks whether an external non-ReMatter block offers at least one readable Fluid, Chemical, Energy, or Item
     * capability under the exact same chunk, loot/lock, and bounded-scan rules used during sampling (P1-03, P2-06, P2-12).
     */
    public static boolean hasAnyExternalReadableCap(ServerLevel server, BlockPos pos, Direction accessFace) {
        if (!isExternalTargetChunkSafe(server, pos)) return false;
        if (isBlockedVanillaContainer(server, pos)) return false;
        if (readExternalFluidRaw(server, pos, accessFace, 0) != null) return true;
        if (GasExternalBridge.readTankSummary(server, pos, accessFace, -1) != null) return true;
        if (readExternalEnergyRaw(server, pos, accessFace) != null) return true;
        return hasReadableExternalItems(server, pos, accessFace);
    }

    /** Applies an already-validated remote target atomically without re-querying external providers (P2-04). */
    void applyValidatedRemoteTarget(BlockPos targetPos, Direction accessFace, String label,
                                    @Nullable Identifier blockId, boolean switchToStorageIfUnset) {
        if (locked()) return;
        remoteTargetPos = targetPos.immutable();
        remoteTargetFace = accessFace;
        remoteTargetLabel = cleanRemoteLabel(label);
        remoteTargetBlock = blockId;
        if (switchToStorageIfUnset && displayMode == DisplayMode.SUBSTANCE && target == null && watchlist.isEmpty()) {
            displayMode = DisplayMode.TANK_LEVEL;
        }
        resetHistory();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        syncClient();
    }

    public boolean bindRemoteTarget(ServerLevel server, Player player, BlockPos targetPos, Direction accessFace, String label,
                                    boolean switchToStorageIfUnset) {
        if (!isWallMaster()) return false;
        var check = checkRemoteTarget(server, player, targetPos, accessFace, null);
        if (!check.valid()) return false;
        applyValidatedRemoteTarget(targetPos, accessFace, label, check.blockId(), switchToStorageIfUnset);
        return true;
    }

    void applyCardPaste(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                        ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                        boolean nextShowBar, boolean nextRedstoneAlarm,
                        StorageFilter nextStorageFilter, int nextStorageSlot,
                        @Nullable List<SubstanceKey> nextWatchlist,
                        boolean applyRemoteOverride, @Nullable BlockPos nextRemotePos,
                        Direction nextRemoteFace, String nextRemoteLabel, @Nullable Identifier nextRemoteBlock) {
        applyCardPaste(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                nextShowBar, nextRedstoneAlarm, nextStorageFilter, nextStorageSlot, nextWatchlist,
                options, applyRemoteOverride, nextRemotePos, nextRemoteFace, nextRemoteLabel, nextRemoteBlock);
    }

    /** Atomically applies all pasted Configuration Card fields and publishes once (P2-04 / P2-05). */
    void applyCardPaste(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                        ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                        boolean nextShowBar, boolean nextRedstoneAlarm,
                        StorageFilter nextStorageFilter, int nextStorageSlot,
                        @Nullable List<SubstanceKey> nextWatchlist,
                        @Nullable MatterMonitorOptions nextOptions,
                        boolean applyRemoteOverride, @Nullable BlockPos nextRemotePos,
                        Direction nextRemoteFace, String nextRemoteLabel, @Nullable Identifier nextRemoteBlock) {
        if (locked()) return;
        DisplayMode resolved = nextMode == null ? DisplayMode.SUBSTANCE : nextMode;
        ThresholdMode resolvedThreshold = nextThresholdMode == null ? ThresholdMode.OFF : nextThresholdMode;
        StorageFilter resolvedFilter = nextStorageFilter == null ? StorageFilter.AUTO : nextStorageFilter;
        int resolvedSlot = Math.clamp(nextStorageSlot, 0, MAX_STORAGE_SLOT);
        List<SubstanceKey> resolvedWatch = sanitizeWatchlist(nextWatchlist);
        MatterMonitorOptions resolvedOptions = nextOptions == null ? MatterMonitorOptions.DEFAULT : nextOptions;
        if (nextTarget != null && nextTarget.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        displayMode = resolved;
        target = nextTarget;
        thresholdMode = resolvedThreshold;
        warnThreshold = Math.clamp(nextWarn, 0, 100);
        critThreshold = Math.clamp(nextCrit, 0, 100);
        showBar = nextShowBar;
        redstoneAlarm = nextRedstoneAlarm;
        options = resolvedOptions;
        storageFilter = resolvedFilter;
        storageSlot = resolvedSlot;
        watchlist = resolvedWatch;
        if (applyRemoteOverride) {
            if (nextRemotePos != null) {
                remoteTargetPos = nextRemotePos.immutable();
                remoteTargetFace = nextRemoteFace != null ? nextRemoteFace : Direction.UP;
                remoteTargetLabel = cleanRemoteLabel(nextRemoteLabel);
                remoteTargetBlock = nextRemoteBlock;
            } else {
                remoteTargetPos = null;
                remoteTargetFace = Direction.UP;
                remoteTargetLabel = "";
                remoteTargetBlock = null;
            }
        }
        primalRates.reset();
        resetHistory();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        syncClient();
        notifyWallAlarmNeighbors();
        if (level instanceof ServerLevel srv && owner != null) {
            dev.latrox.rematter.guide.GuidanceProgress.award(srv, owner, dev.latrox.rematter.guide.GuidanceEvent.NETWORK_LOGISTICS);
        }
    }

    public void clearRemoteTarget() {
        if (locked()) return;
        if (remoteTargetPos == null && remoteTargetLabel.isEmpty() && remoteTargetBlock == null) return;
        remoteTargetPos = null;
        remoteTargetFace = Direction.UP;
        remoteTargetLabel = "";
        remoteTargetBlock = null;
        resetHistory();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        syncClient();
    }

    public void serverTick() {
        if (!networkLive() || !(level instanceof ServerLevel server)) return;
        if (!isWallMaster()) return;
        if (!needsInitialSample && Math.floorMod(server.getGameTime() + worldPosition.asLong(), 20L) != 0L) return;
        refreshTelemetryNow();
    }

    long sampleRevision() { return sampleRevision; }
    boolean needsInitialSample() { return needsInitialSample; }

    Reading menuReading(Player viewer, NetworkRateTracker tracker, PrimalRateWindow viewerPrimalRates) {
        if (!canAccess(viewer)) return Reading.EMPTY;
        if (securityMode != SecurityMode.PUBLIC || displayMode == DisplayMode.TANK_LEVEL) {
            return sample(viewer, tracker, viewerPrimalRates);
        }
        return new Reading(primaryValue, secondaryValue, trendValue, networkReady,
                detailLabel, detailColor, detailUnit, detailSub, overview, wallRows);
    }

    /** Viewer-scoped telemetry read for Jade providers (never leaks cached or unauthorized private telemetry). */
    public Reading jadeReading(@Nullable Player viewer) {
        if (viewer == null || !canAccess(viewer)) return Reading.EMPTY;
        if (securityMode != SecurityMode.PUBLIC || displayMode == DisplayMode.TANK_LEVEL) {
            return sample(viewer, new NetworkRateTracker(), new PrimalRateWindow());
        }
        return new Reading(primaryValue, secondaryValue, trendValue, networkReady,
                detailLabel, detailColor, detailUnit, detailSub, overview, wallRows);
    }

    private boolean isMultiPanelWall() {
        return wallWidth >= 2 || wallHeight >= 2;
    }

    private Reading sample(@Nullable Player viewer, NetworkRateTracker tracker, PrimalRateWindow primalTracker) {
        if (!networkLive() || !(level instanceof ServerLevel server)) return Reading.EMPTY;
        if (displayMode == DisplayMode.TANK_LEVEL) {
            return sampleStorage(server, viewer);
        }
        var net = matterNetwork(false);
        if (!net.managementAvailable()) return Reading.EMPTY;
        return switch (displayMode) {
            case SUBSTANCE -> sampleSubstance(server, net, viewer, tracker, primalTracker);
            case NETWORK_ENERGY -> {
                var energy = TerminalMonitorCollector.collectEnergy(net, viewer, securityMode);
                yield Reading.simple(energy.stored(), energy.capacity(), energy.generatedPerTick() - energy.consumedPerTick(), true);
            }
            case REACTOR_FLUX -> {
                long maxFlux = 0L, totalGen = 0L, reactorCount = 0L;
                for (var m : net.machines()) {
                    if (m.kind() != MachineKind.ENERGY_REACTOR || !MachineMatterNetwork.visible(securityMode, m, viewer)) continue;
                    reactorCount++;
                    maxFlux = Math.max(maxFlux, m.extensions().reactorFlux());
                    totalGen = satAdd(totalGen, Math.max(0L, m.extensions().reactorGenRate()));
                }
                yield Reading.simple(maxFlux, reactorCount, totalGen, true);
            }
            case NETWORK_STATUS -> sampleNetworkStatus(net, viewer);
            case OVERVIEW -> sampleOverview(net, viewer);
            case TANK_LEVEL -> Reading.EMPTY;
        };
    }

    private Reading sampleSubstance(ServerLevel server, MachineMatterNetwork net, @Nullable Player viewer,
                                    NetworkRateTracker tracker, PrimalRateWindow primalTracker) {
        var inv = net.telemetryInventory(securityMode, viewer);
        long primalAmt = net.primalAmount(securityMode, viewer);
        long primalCap = net.primalCapacity(securityMode, viewer);
        long primalRate = primalTracker.record(primalAmt, server.getGameTime());
        if (inv != null) {
            tracker.recordSample(inv, server.getGameTime());
        } else {
            tracker.reset();
        }
        Map<SubstanceKey, Long> rates = tracker.ratesPerMinute();

        List<WallRow> rows = List.of();
        if (isMultiPanelWall() && (inv != null || primalCap > 0L || primalAmt > 0L)) {
            if (!watchlist.isEmpty()) {
                rows = buildWatchlistRows(watchlist, inv, rates, primalAmt, primalCap, primalRate, options.listSort(), options.maxListRows());
            } else if (target == null) {
                rows = buildTopSubstanceRows(inv, rates, primalAmt, primalCap, primalRate, options.listSort(), options.maxListRows());
            }
        }

        // On multi-panel walls with an active Watchlist, align primary metric & alarm subject with Watchlist #1 (P2-08).
        SubstanceKey primaryKey = (isMultiPanelWall() && !watchlist.isEmpty()) ? watchlist.get(0) : target;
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
        record Entry(SubstanceKey key, long amount, long capacity, long rate, int pct) {}
        var all = new ArrayList<Entry>();
        if (inv != null) {
            long cap = inv.capacity();
            for (var e : inv.contents().entrySet()) {
                if (e.getValue() != null && e.getValue() > 0L) {
                    long amt = e.getValue();
                    int pct = cap > 0L ? safePercent(amt, cap) : -1;
                    all.add(new Entry(e.getKey(), amt, cap, rates.getOrDefault(e.getKey(), 0L), pct));
                }
            }
        }
        if (primalAmt > 0L) {
            int pct = primalCap > 0L ? safePercent(primalAmt, primalCap) : -1;
            all.add(new Entry(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID), primalAmt, primalCap, primalRate, pct));
        }
        Comparator<Entry> cmp = switch (sort) {
            case LOWEST -> Comparator.comparingInt((Entry e) -> e.pct() < 0 ? 101 : e.pct())
                    .thenComparingLong(Entry::amount).thenComparing(Entry::key);
            case NAME -> Comparator.comparing((Entry e) -> e.key().id().path()).thenComparing(Entry::key);
            default -> Comparator.comparingLong(Entry::amount).reversed().thenComparing(Entry::key);
        };
        all.sort(cmp);
        int count = Math.min(Math.clamp(maxRows, MatterMonitorOptions.MIN_LIST_ROWS, MAX_WALL_ROWS), all.size());
        var rows = new ArrayList<WallRow>(count);
        for (int i = 0; i < count; i++) {
            var e = all.get(i);
            rows.add(makeSubstanceRow(e.key(), e.amount(), e.rate(), e.pct()));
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

    private Reading sampleNetworkStatus(MachineMatterNetwork net, @Nullable Player viewer) {
        long active = 0L, total = 0L, stalled = 0L;
        var stalledList = isMultiPanelWall() ? new ArrayList<MachineBlockEntity>() : null;
        for (var w : net.workers()) {
            if (!MachineMatterNetwork.visible(securityMode, w, viewer)) continue;
            total++;
            if (TerminalMonitorCollector.isWorkingStatus(w)) active++;
            else if (TerminalMonitorCollector.isStalledStatus(w.work().status)) {
                stalled++;
                if (stalledList != null) stalledList.add(w);
            }
        }
        List<WallRow> rows = List.of();
        if (stalledList != null && !stalledList.isEmpty()) {
            if (options.listSort() == MatterMonitorOptions.ListSort.NAME) {
                stalledList.sort(Comparator.comparing((MachineBlockEntity m) -> !m.customName().isEmpty()
                                ? m.customName().toLowerCase(Locale.ROOT) : m.kind().id())
                        .thenComparing(BlockEntity::getBlockPos));
            } else {
                stalledList.sort(Comparator.comparing((MachineBlockEntity m) -> m.getLevel() == null ? "" : m.getLevel().dimension().identifier().toString())
                        .thenComparing(BlockEntity::getBlockPos));
            }
            int count = Math.min(Math.clamp(options.maxListRows(), MatterMonitorOptions.MIN_LIST_ROWS, MAX_WALL_ROWS), stalledList.size());
            var built = new ArrayList<WallRow>(count);
            for (int i = 0; i < count; i++) {
                var w = stalledList.get(i);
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

    private Reading sampleOverview(MachineMatterNetwork net, @Nullable Player viewer) {
        var energy = TerminalMonitorCollector.collectEnergy(net, viewer, securityMode);
        long active = 0L, total = 0L, stalled = 0L;
        for (var w : net.workers()) {
            if (!MachineMatterNetwork.visible(securityMode, w, viewer)) continue;
            total++;
            if (TerminalMonitorCollector.isWorkingStatus(w)) active++;
            else if (TerminalMonitorCollector.isStalledStatus(w.work().status)) stalled++;
        }
        long primalAmt = net.primalAmount(securityMode, viewer);
        long primalCap = net.primalCapacity(securityMode, viewer);
        var inv = net.telemetryInventory(securityMode, viewer);
        long used = inv != null ? inv.total() : 0L;
        long cap = inv != null ? inv.capacity() : 0L;
        long netFe = energy.generatedPerTick() - energy.consumedPerTick();
        var data = new OverviewData(energy.stored(), energy.capacity(), netFe, active, total, stalled, primalAmt, primalCap, used, cap);
        long energyPct = safePercent(energy.stored(), energy.capacity());
        return new Reading(energyPct, 100L, netFe, true, "", 0, "%", "", data, List.of());
    }

    private record StorageSample(Reading reading, String sourceKey, @Nullable BlockEntity sourceBe) {
        static final StorageSample EMPTY = new StorageSample(Reading.EMPTY, "", null);
    }

    private String lastHistorySourceKey = "";
    private java.lang.ref.@Nullable WeakReference<BlockEntity> lastHistorySourceBe;

    private Reading sampleStorage(ServerLevel server, @Nullable Player viewer) {
        return sampleStorageWithSource(server, viewer).reading();
    }

    private StorageSample sampleStorageWithSource(ServerLevel server, @Nullable Player viewer) {
        if (remoteTargetPos != null) {
            if (worldPosition.distSqr(remoteTargetPos) > (long) MAX_REMOTE_RANGE * MAX_REMOTE_RANGE
                    || !server.getWorldBorder().isWithinBounds(remoteTargetPos)
                    || !isExternalTargetChunkSafe(server, remoteTargetPos)) {
                return StorageSample.EMPTY;
            }
            var chunk = server.getChunkSource().getChunkNow(remoteTargetPos.getX() >> 4, remoteTargetPos.getZ() >> 4);
            if (chunk == null) return StorageSample.EMPTY;
            Identifier currentId = BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(remoteTargetPos).getBlock());
            if (remoteTargetBlock != null && !remoteTargetBlock.equals(currentId)) {
                return StorageSample.EMPTY;
            }
            Reading remote = readBlockAt(server, remoteTargetPos, remoteTargetFace, viewer);
            if (remote == null) return StorageSample.EMPTY;
            BlockEntity be = chunk.getBlockEntity(remoteTargetPos);
            String key = "remote:" + remoteTargetPos.asLong() + ":" + currentId + ":" + storageFilter.id() + ":" + storageSlot;
            return new StorageSample(remote, key, be);
        }
        Direction facing = getBlockState().getValue(MatterMonitorBlock.FACING);
        Direction rearDir = facing.getOpposite();
        StorageSample emptyFallback = null;
        for (BlockPos panelPos : wallPositions()) {
            BlockPos rearPos = panelPos.relative(rearDir);
            if (!isExternalTargetChunkSafe(server, rearPos)) continue;
            Reading found = readBlockAt(server, rearPos, facing, viewer);
            if (found != null) {
                var chunk = server.getChunkSource().getChunkNow(rearPos.getX() >> 4, rearPos.getZ() >> 4);
                Identifier blockId = chunk == null ? null : BuiltInRegistries.BLOCK.getKey(chunk.getBlockState(rearPos).getBlock());
                BlockEntity be = chunk == null ? null : chunk.getBlockEntity(rearPos);
                String key = "rear:" + rearPos.asLong() + ":" + blockId + ":" + storageFilter.id() + ":" + storageSlot;
                if (found.primary() > 0L) return new StorageSample(found, key, be);
                if (emptyFallback == null) emptyFallback = new StorageSample(found, key, be);
            }
        }
        return emptyFallback != null ? emptyFallback : StorageSample.EMPTY;
    }

    private @Nullable Reading readMachineBlock(MachineBlockEntity machine, @Nullable Player viewer) {
        if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
        if (storageSlot > 1) return null;
        if (machine.isRemoved() || machine.hasUnsupportedData()) return null;
        if (!allowsReMatterDevice(machine.networkOwner(), machine.securityMode(), viewer)) return null;
        if (!MachineMatterNetwork.visible(securityMode, machine, viewer)) return null;
        if (machine.kind().isEnergyMatrix()) {
            long cap = machine.extensions().matrixCapacity();
            return cap > 0L ? Reading.storage(machine.extensions().matrixEnergy(), cap, "MATRIX", 0xFFE66A2C, "FE", "") : null;
        }
        if (machine.kind().isEnergyReactor()) {
            long cap = machine.extensions().reactorCapacity();
            return cap > 0L ? Reading.storage(machine.extensions().reactorEnergy(), cap, "REACTOR", 0xFFE66A2C, "FE", "") : null;
        }
        long eCap = machine.energyCapacity();
        if (eCap > 0L) {
            return Reading.storage(machine.energy().getAmountAsLong(), eCap,
                    cleanDetailLabel("rematter:" + machine.kind().id()), 0xFFE66A2C, "FE", "");
        }
        return null;
    }

    private @Nullable Reading readBlockAt(ServerLevel server, BlockPos targetPos, Direction accessSide, @Nullable Player viewer) {
        var chunk = server.getChunkSource().getChunkNow(targetPos.getX() >> 4, targetPos.getZ() >> 4);
        if (chunk == null) return null;
        BlockEntity be = chunk.getBlockEntity(targetPos);
        if (be instanceof ChemicalTankBlockEntity tank) {
            if (storageFilter == StorageFilter.ENERGY || storageFilter == StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!allowsReMatterDevice(tank.owner(), tank.securityMode(), viewer)) return null;
            if (tank.locked()) return null;
            long cap = tank.capacity();
            long amt = tank.storedAmount();
            if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.FLUID)
                    && !tank.storedFluid().isEmpty() && amt > 0L) {
                Fluid fluid = tank.storedFluid().getFluid();
                Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
                return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", "");
            }
            if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL)
                    && tank.storedSubstance() != null && amt > 0L) {
                String label = cleanDetailLabel(tank.storedSubstance().id().toString());
                return Reading.storage(amt, cap, label, 0xFF38D4BA, "u", "");
            }
            if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL)
                    && tank.storedExternalChemical() != null && amt > 0L) {
                String label = cleanDetailLabel(tank.storedExternalChemical().toString());
                return Reading.storage(amt, cap, label, 0xFFC7B882, "u", "");
            }
            if (amt > 0L) return null;
            return Reading.storage(0L, cap, "EMPTY", 0xFF5A6572, storageFilter == StorageFilter.CHEMICAL ? "u" : "mB", "");
        }
        if (be instanceof EnergyCubeBlockEntity cube) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
            if (storageSlot > 1) return null;
            if (!allowsReMatterDevice(cube.owner(), cube.securityMode(), viewer) || cube.locked()) return null;
            return Reading.storage(cube.energy(), cube.tier().capacity(), "ENERGY", 0xFFE66A2C, "FE", "");
        }
        if (be instanceof StorageBinBlockEntity bin) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!allowsReMatterDevice(bin.owner(), bin.securityMode(), viewer) || bin.locked()) return null;
            long cap = bin.capacity();
            long cnt = bin.storedCount();
            var item = bin.storedItem();
            String label = item.isEmpty() ? "EMPTY" : cleanDetailLabel(BuiltInRegistries.ITEM.getKey(item.getItem()).toString());
            int col = item.isEmpty() ? 0xFF5A6572 : 0xFF3EF090;
            String flags = (bin.lockedFilter() ? "LOCK" : "")
                    + (bin.lockedFilter() && bin.voidOverflow() ? "·" : "")
                    + (bin.voidOverflow() ? "VOID" : "");
            return Reading.storage(cnt, cap, label, col, "", flags);
        }
        if (be instanceof FluidPumpBlockEntity pump) {
            if (storageFilter == StorageFilter.CHEMICAL || storageFilter == StorageFilter.ITEMS) return null;
            if (storageSlot > 1) return null;
            if (!allowsReMatterDevice(pump.owner(), pump.securityMode(), viewer) || pump.locked()) return null;
            long fluidAmt = pump.storedFluidAmount();
            if (storageFilter == StorageFilter.FLUID || (storageFilter == StorageFilter.AUTO && fluidAmt > 0L)) {
                var fluidRes = pump.storedFluid();
                if (!fluidRes.isEmpty() && fluidAmt > 0L) {
                    Fluid f = fluidRes.getFluid();
                    Identifier id = BuiltInRegistries.FLUID.getKey(f);
                    return Reading.storage(fluidAmt, FluidPumpBlockEntity.TANK_CAPACITY,
                            cleanDetailLabel(id != null ? id.toString() : "fluid"), fluidHintColor(f), "mB", "");
                }
                return Reading.storage(0L, FluidPumpBlockEntity.TANK_CAPACITY, "EMPTY", 0xFF5A6572, "mB", "");
            }
            return Reading.storage(pump.energyStored(), FluidPumpBlockEntity.ENERGY_CAPACITY, "PUMP FE", 0xFFE66A2C, "FE", "");
        }
        if (be instanceof ChargingPadBlockEntity pad) {
            if (storageFilter != StorageFilter.AUTO && storageFilter != StorageFilter.ENERGY) return null;
            if (storageSlot > 1) return null;
            if (!allowsReMatterDevice(pad.owner(), pad.securityMode(), viewer) || pad.locked()) return null;
            return Reading.storage(pad.energyStored(), ChargingPadBlockEntity.ENERGY_CAPACITY,
                    pad.chargingActive() ? "CHARGING" : "ENERGY", pad.chargingActive() ? 0xFF4FE18E : 0xFFE66A2C, "FE", "");
        }
        if (be instanceof MachineBlockEntity machine) {
            return readMachineBlock(machine, viewer);
        }
        if (be instanceof MachinePortBlockEntity port) {
            // Never fall through to external capabilities on ReMatter multiblock ports (P0-02):
            // resolve the formed controller and enforce full ReMatter ownership/security checks.
            var controller = port.controller(accessSide);
            if (controller == null) controller = port.controller(null);
            return controller != null ? readMachineBlock(controller, viewer) : null;
        }
        // Any other ReMatter BlockEntity (pipes, valves, relays, links, anchors, monitors) must never leak via external fallbacks.
        if (be != null && be.getClass().getPackageName().startsWith("dev.latrox.rematter.")) {
            return null;
        }
        if (!isExternalTargetChunkSafe(server, targetPos)) return null;
        // Enforce Vanilla loot/lock protection uniformly across Fluid, Chemical, Energy, AND Item reads (P2-04).
        if (isBlockedVanillaContainer(server, targetPos)) return null;

        // 1. External FluidHandler (vanilla / modded tanks & machines)
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.FLUID) {
            Reading fluidReading = readExternalFluidRaw(server, targetPos, accessSide, storageSlot);
            if (fluidReading != null) return fluidReading;
        }
        // 2. External Mekanism ChemicalHandler
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.CHEMICAL) {
            int tankIdx = storageSlot > 0 ? storageSlot - 1 : -1;
            var chem = GasExternalBridge.readTankSummary(server, targetPos, accessSide, tankIdx);
            if (chem != null && chem.capacity() > 0L) {
                String label = chem.chemicalId() != null ? cleanDetailLabel(chem.chemicalId().toString()) : "EMPTY";
                int color = chem.tintColor() != 0 ? chem.tintColor() : 0xFFC7B882;
                String sub = storageSlot > 0 ? "TANK #" + storageSlot : "";
                return Reading.storage(chem.amount(), chem.capacity(), label, color, "u", sub);
            }
        }
        // 3. External EnergyHandler
        if ((storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.ENERGY) && storageSlot <= 1) {
            Reading energyReading = readExternalEnergyRaw(server, targetPos, accessSide);
            if (energyReading != null) return energyReading;
        }
        // 4. External ItemHandler (Vanilla chests/barrels, Sophisticated Storage, Functional Storage, Mekanism Bins, etc.)
        if (storageFilter == StorageFilter.AUTO || storageFilter == StorageFilter.ITEMS) {
            Reading itemReading = readExternalItems(server, targetPos, accessSide);
            if (itemReading != null) return itemReading;
        }
        return null;
    }

    private static @Nullable Reading readExternalEnergyRaw(ServerLevel server, BlockPos targetPos, Direction accessSide) {
        try {
            var energyCap = server.getCapability(Capabilities.Energy.BLOCK, targetPos, accessSide);
            if (energyCap == null) return null;
            long cap = energyCap.getCapacityAsLong();
            if (cap <= 0L) return null;
            long amt = Math.clamp(energyCap.getAmountAsLong(), 0L, cap);
            return Reading.storage(amt, cap, "ENERGY", 0xFFE66A2C, "FE", "");
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static @Nullable Reading readExternalFluidRaw(ServerLevel server, BlockPos targetPos, Direction accessSide, int slotSelection) {
        try {
            var fluidCap = server.getCapability(Capabilities.Fluid.BLOCK, targetPos, accessSide);
            if (fluidCap == null) return null;
            int size = fluidCap.size();
            if (size <= 0) return null;
            if (slotSelection > 0) {
                int idx = slotSelection - 1;
                if (idx >= size) return null;
                FluidResource res = fluidCap.getResource(idx);
                if (res == null) return null;
                long amt = Math.max(0L, fluidCap.getAmountAsLong(idx));
                String sub = "TANK #" + slotSelection;
                if (!res.isEmpty() && amt > 0L) {
                    Fluid fluid = res.getFluid();
                    Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                    long cap = Math.max(amt, fluidCap.getCapacityAsLong(idx, res));
                    if (cap <= 0L) return null;
                    String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
                    return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", sub);
                }
                long emptyCap = Math.max(0L, fluidCap.getCapacityAsLong(idx, FluidResource.EMPTY));
                return emptyCap > 0L ? Reading.storage(0L, emptyCap, "EMPTY", 0xFF5A6572, "mB", sub) : null;
            }
            int scanned = Math.min(size, MAX_TANK_SCAN_SLOTS);
            long firstEmptyCap = 0L;
            for (int i = 0; i < scanned; i++) {
                FluidResource res = fluidCap.getResource(i);
                if (res == null) continue;
                long amt = Math.max(0L, fluidCap.getAmountAsLong(i));
                if (!res.isEmpty() && amt > 0L) {
                    Fluid fluid = res.getFluid();
                    Identifier id = BuiltInRegistries.FLUID.getKey(fluid);
                    long cap = Math.max(amt, fluidCap.getCapacityAsLong(i, res));
                    if (cap <= 0L) continue;
                    String label = cleanDetailLabel(id != null ? id.toString() : "fluid");
                    return Reading.storage(amt, cap, label, fluidHintColor(fluid), "mB", "");
                }
                if (firstEmptyCap == 0L) {
                    firstEmptyCap = Math.max(0L, fluidCap.getCapacityAsLong(i, FluidResource.EMPTY));
                }
            }
            return firstEmptyCap > 0L ? Reading.storage(0L, firstEmptyCap, "EMPTY", 0xFF5A6572, "mB", "") : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean hasReadableExternalItems(ServerLevel server, BlockPos targetPos, Direction accessSide) {
        if (!isExternalTargetChunkSafe(server, targetPos) || isBlockedVanillaContainer(server, targetPos)) return false;
        try {
            var itemCap = server.getCapability(Capabilities.Item.BLOCK, targetPos, accessSide);
            if (itemCap == null) return false;
            int size = itemCap.size();
            if (size <= 0) return false;
            int probe = Math.min(size, MAX_ITEM_SCAN_SLOTS);
            for (int i = 0; i < probe; i++) {
                ItemResource res = itemCap.getResource(i);
                if (res == null) continue;
                long amt = Math.max(0L, itemCap.getAmountAsLong(i));
                if (!res.isEmpty() && amt > 0L) return true;
                if (itemCap.getCapacityAsLong(i, ItemResource.EMPTY) > 0L) return true;
            }
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private @Nullable Reading readExternalItems(ServerLevel server, BlockPos targetPos, Direction accessSide) {
        if (!isExternalTargetChunkSafe(server, targetPos) || isBlockedVanillaContainer(server, targetPos)) return null;
        try {
            var itemCap = server.getCapability(Capabilities.Item.BLOCK, targetPos, accessSide);
            if (itemCap == null) return null;
            int totalSize = itemCap.size();
            if (totalSize <= 0) return null;
            if (storageSlot > 0) {
                int idx = storageSlot - 1;
                if (idx >= totalSize) return null;
                ItemResource res = itemCap.getResource(idx);
                if (res == null) return null;
                long amt = Math.max(0L, itemCap.getAmountAsLong(idx));
                long cap;
                if (!res.isEmpty() && amt > 0L) {
                    cap = Math.max(amt, itemCap.getCapacityAsLong(idx, res));
                } else {
                    long rawEmpty = Math.max(0L, itemCap.getCapacityAsLong(idx, ItemResource.EMPTY));
                    cap = rawEmpty == Item.ABSOLUTE_MAX_STACK_SIZE ? Item.DEFAULT_MAX_STACK_SIZE : rawEmpty;
                }
                if (cap <= 0L) return null;
                String sub = "SLOT #" + storageSlot;
                if (!res.isEmpty() && amt > 0L) {
                    Identifier id = BuiltInRegistries.ITEM.getKey(res.getItem());
                    String label = cleanDetailLabel(id != null ? id.toString() : "item");
                    return Reading.storage(amt, cap, label, 0xFFE3A94B, "items", sub);
                }
                return Reading.storage(0L, cap, "EMPTY", 0xFF5A6572, "items", sub);
            }
            int scanned = Math.min(totalSize, MAX_ITEM_SCAN_SLOTS);
            long totalItems = 0L;
            long totalCap = 0L;
            BigInteger bigItems = null;
            BigInteger bigCap = null;
            int occupiedSlots = 0;
            int validSlots = 0;
            Map<Item, BigInteger> counts = null;
            Item dominant = null;
            BigInteger dominantCount = BigInteger.ZERO;
            for (int i = 0; i < scanned; i++) {
                ItemResource res = itemCap.getResource(i);
                if (res == null) continue;
                long amt = Math.max(0L, itemCap.getAmountAsLong(i));
                long slotCap;
                if (!res.isEmpty() && amt > 0L) {
                    occupiedSlots++;
                    slotCap = Math.max(amt, itemCap.getCapacityAsLong(i, res));
                    if (bigItems != null) {
                        bigItems = bigItems.add(BigInteger.valueOf(amt));
                    } else if (Long.MAX_VALUE - totalItems < amt) {
                        bigItems = BigInteger.valueOf(totalItems).add(BigInteger.valueOf(amt));
                    } else {
                        totalItems += amt;
                    }
                    Item item = res.getItem();
                    if (counts == null) counts = new HashMap<>(16);
                    BigInteger prev = counts.get(item);
                    BigInteger updated = prev == null ? BigInteger.valueOf(amt) : prev.add(BigInteger.valueOf(amt));
                    counts.put(item, updated);
                    if (updated.compareTo(dominantCount) > 0) {
                        dominantCount = updated;
                        dominant = item;
                    }
                } else {
                    long rawEmpty = Math.max(0L, itemCap.getCapacityAsLong(i, ItemResource.EMPTY));
                    slotCap = rawEmpty == Item.ABSOLUTE_MAX_STACK_SIZE ? Item.DEFAULT_MAX_STACK_SIZE : rawEmpty;
                }
                if (slotCap <= 0L) continue;
                validSlots++;
                if (bigCap != null) {
                    bigCap = bigCap.add(BigInteger.valueOf(slotCap));
                } else if (Long.MAX_VALUE - totalCap < slotCap) {
                    bigCap = BigInteger.valueOf(totalCap).add(BigInteger.valueOf(slotCap));
                } else {
                    totalCap += slotCap;
                }
            }
            if (validSlots == 0 && occupiedSlots == 0) return null;
            long finalItems = totalItems;
            long finalCap = totalCap;
            if (bigItems != null || bigCap != null) {
                BigInteger exactItems = bigItems != null ? bigItems : BigInteger.valueOf(totalItems);
                BigInteger exactCap = bigCap != null ? bigCap : BigInteger.valueOf(totalCap);
                long[] scaled = MatterMonitorWall.scaleOverflowingRatio(exactItems, exactCap);
                finalItems = scaled[0];
                finalCap = scaled[1];
            }
            if (finalCap <= 0L) return null;
            String label = dominant != null
                    ? cleanDetailLabel(BuiltInRegistries.ITEM.getKey(dominant).toString())
                    : "EMPTY";
            String sub = occupiedSlots + "/" + scanned + (totalSize > scanned ? "+ SLOTS" : " SLOTS");
            int color = finalItems > 0L ? 0xFFE3A94B : 0xFF5A6572;
            return Reading.storage(finalItems, finalCap, label, color, "items", sub);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private boolean allowsReMatterDevice(@Nullable UUID targetOwner, SecurityMode targetMode, @Nullable Player viewer) {
        return allowsReMatterDeviceWith(owner, securityMode, targetOwner, targetMode, viewer);
    }

    private boolean allowsReMatterDeviceWith(@Nullable UUID effectiveOwner, SecurityMode effectiveSecurity,
                                             @Nullable UUID targetOwner, SecurityMode targetMode, @Nullable Player viewer) {
        if (!MachineMatterNetwork.visible(effectiveSecurity, targetMode)) return false;
        if (!MachineAccess.canConnectCableToDevice(level, effectiveOwner, effectiveSecurity, targetOwner, targetMode)) return false;
        return viewer == null || MachineAccess.allows(level, targetOwner, targetMode, viewer);
    }

    private static int fluidHintColor(Fluid fluid) {
        if (fluid == Fluids.WATER || fluid == Fluids.FLOWING_WATER) return 0xFF3F76E4;
        if (fluid == Fluids.LAVA || fluid == Fluids.FLOWING_LAVA) return 0xFFE86320;
        return 0xFF54B8F1;
    }

    private static String cleanDetailLabel(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_LABEL_LENGTH ? trimmed.substring(0, MAX_DETAIL_LABEL_LENGTH) : trimmed;
    }

    private static String cleanDetailUnit(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_UNIT_LENGTH ? trimmed.substring(0, MAX_DETAIL_UNIT_LENGTH) : trimmed;
    }

    private static String cleanDetailSub(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_DETAIL_SUB_LENGTH ? trimmed.substring(0, MAX_DETAIL_SUB_LENGTH) : trimmed;
    }

    private static String cleanRemoteLabel(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String trimmed = raw.strip();
        return trimmed.length() > MAX_REMOTE_LABEL_LENGTH ? trimmed.substring(0, MAX_REMOTE_LABEL_LENGTH) : trimmed;
    }

    private int computeReadingPercent(Reading r) {
        if (!r.ready()) return -1;
        return switch (displayMode) {
            case SUBSTANCE -> {
                boolean hasSubject = target != null || (isMultiPanelWall() && !watchlist.isEmpty());
                yield hasSubject && r.secondary() > 0L ? safePercent(r.primary(), r.secondary()) : -1;
            }
            case NETWORK_ENERGY, TANK_LEVEL, NETWORK_STATUS -> r.secondary() > 0L ? safePercent(r.primary(), r.secondary()) : -1;
            case REACTOR_FLUX -> (int) Math.clamp(r.primary() / 10L, 0L, 100L);
            case OVERVIEW -> r.overview().energyCap() > 0L ? safePercent(r.overview().energyStored(), r.overview().energyCap()) : -1;
        };
    }

    private int computeAlarmSignal(Reading r) {
        // Physical redstone output is strictly gated to PUBLIC monitors to prevent private threshold telemetry leaks (P1-04).
        if (locked() || securityMode != SecurityMode.PUBLIC || !redstoneAlarm || thresholdMode == ThresholdMode.OFF || !r.ready()) {
            return 0;
        }
        int pct = computeReadingPercent(r);
        if (pct < 0) return 0;
        return MatterMonitorOptions.alarmStrength(
                evaluateAlert(thresholdMode, warnThreshold, critThreshold, pct),
                options.redstoneRule());
    }

    private boolean sameHistorySource(String sourceKey, @Nullable BlockEntity sourceBe) {
        if (!sourceKey.equals(lastHistorySourceKey)) return false;
        BlockEntity prevBe = lastHistorySourceBe == null ? null : lastHistorySourceBe.get();
        return prevBe == sourceBe;
    }

    private void recordHistorySample(Reading r, String sourceKey, @Nullable BlockEntity sourceBe) {
        if (!r.ready()) {
            if (history.length > 0 || !lastHistorySourceKey.isEmpty() || lastHistorySourceBe != null) {
                history = new byte[0];
                lastHistorySampleTick = Long.MIN_VALUE;
                historyPeakScale = 0L;
                lastHistorySourceKey = "";
                lastHistorySourceBe = null;
            }
            return;
        }
        if (!sameHistorySource(sourceKey, sourceBe)) {
            history = new byte[0];
            lastHistorySampleTick = Long.MIN_VALUE;
            historyPeakScale = 0L;
            lastHistorySourceKey = sourceKey;
            lastHistorySourceBe = sourceBe == null ? null : new java.lang.ref.WeakReference<>(sourceBe);
        }
        if (!isMultiPanelWall() || !(level instanceof ServerLevel server)) return;
        int samplePct = computeReadingPercent(r);
        if (samplePct < 0) {
            boolean hasSubject = target != null || !watchlist.isEmpty();
            if (displayMode == DisplayMode.SUBSTANCE && hasSubject) {
                historyPeakScale = Math.max(1L, Math.max(historyPeakScale, r.primary()));
                samplePct = safePercent(r.primary(), historyPeakScale);
            } else {
                return;
            }
        }
        long now = server.getGameTime();
        long interval = options.graphWindow().sampleIntervalTicks();
        boolean take = history.length == 0
                || lastHistorySampleTick == Long.MIN_VALUE
                || now < lastHistorySampleTick
                || now - lastHistorySampleTick >= interval;
        if (!take) return;
        lastHistorySampleTick = now;
        byte val = (byte) Math.clamp(samplePct, 0, 100);
        if (history.length < HISTORY_SIZE) {
            byte[] next = Arrays.copyOf(history, history.length + 1);
            next[next.length - 1] = val;
            history = next;
        } else {
            byte[] next = new byte[HISTORY_SIZE];
            System.arraycopy(history, 1, next, 0, HISTORY_SIZE - 1);
            next[HISTORY_SIZE - 1] = val;
            history = next;
        }
    }

    public void refreshTelemetryNow() {
        if (locked() || !isWallMaster()) return;
        boolean liveNow = networkLive();
        Reading reading;
        String sourceKey;
        @Nullable BlockEntity sourceBe;
        if (displayMode == DisplayMode.TANK_LEVEL && level instanceof ServerLevel server) {
            var storageSample = sampleStorageWithSource(server, null);
            reading = storageSample.reading();
            sourceKey = storageSample.sourceKey();
            sourceBe = storageSample.sourceBe();
        } else {
            reading = sample(null, rateTracker, primalRates);
            sourceKey = displayMode.id() + ":" + (target == null ? "" : target) + ":" + watchlist
                    + ":" + (remoteTargetPos == null ? "" : remoteTargetPos.asLong());
            sourceBe = null;
        }
        if (liveNow) needsInitialSample = false;
        sampleRevision++;
        primaryValue = reading.primary();
        secondaryValue = reading.secondary();
        trendValue = reading.trend();
        networkReady = reading.ready();
        detailLabel = reading.detailLabel();
        detailColor = reading.detailColor();
        detailUnit = reading.detailUnit();
        detailSub = reading.detailSub();
        overview = reading.overview();
        wallRows = reading.wallRows();
        recordHistorySample(reading, sourceKey, sourceBe);
        int nextAlarm = computeAlarmSignal(reading);
        boolean alarmChanged = nextAlarm != alarmSignal;
        alarmSignal = nextAlarm;
        updateWallActiveState(securityMode == SecurityMode.PUBLIC && networkReady);
        if (alarmChanged) notifyWallAlarmNeighbors();
        boolean curWatchActive = watchlistActive();
        if (primaryValue != lastSyncPrimary || secondaryValue != lastSyncSecondary || trendValue != lastSyncTrend
                || networkReady != lastSyncReady || displayMode != lastSyncMode || !Objects.equals(target, lastSyncTarget)
                || thresholdMode != lastSyncThresholdMode || warnThreshold != lastSyncWarn || critThreshold != lastSyncCrit
                || wallLinked != lastSyncWallLinked || showBar != lastSyncShowBar || redstoneAlarm != lastSyncRedstoneAlarm
                || !options.equals(lastSyncOptions)
                || storageFilter != lastSyncStorageFilter || storageSlot != lastSyncStorageSlot
                || (remoteTargetPos != null) != lastSyncHasRemote || curWatchActive != lastSyncWatchlistActive
                || !customName.equals(lastSyncCustomName)
                || !detailLabel.equals(lastSyncDetailLabel) || detailColor != lastSyncDetailColor
                || !detailUnit.equals(lastSyncDetailUnit) || !detailSub.equals(lastSyncDetailSub)
                || !overview.equals(lastSyncOverview) || !wallRows.equals(lastSyncWallRows)
                || !Arrays.equals(history, lastSyncHistory)) {
            syncClient();
        }
    }

    private void notifySelfAlarmNeighbors() {
        if (!(level instanceof ServerLevel server)) return;
        BlockState state = getBlockState();
        if (state.getBlock() instanceof MatterMonitorBlock) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, worldPosition, state.getValue(MatterMonitorBlock.FACING), state.getBlock());
        }
    }

    void notifyWallAlarmNeighbors() {
        if (!(level instanceof ServerLevel server)) return;
        BlockState masterState = getBlockState();
        if (!(masterState.getBlock() instanceof MatterMonitorBlock)) return;
        Direction facing = masterState.getValue(MatterMonitorBlock.FACING);
        Block block = masterState.getBlock();
        for (BlockPos p : wallPositions()) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, p, facing, block);
        }
    }

    private static long satAdd(long a, long b) {
        if (b <= 0L) return a;
        return Long.MAX_VALUE - a < b ? Long.MAX_VALUE : a + b;
    }

    private void updateWallActiveState(boolean active) {
        if (!(level instanceof ServerLevel server)) return;
        for (BlockPos p : wallPositions()) {
            var chunk = server.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            if (chunk == null) continue;
            BlockState state = chunk.getBlockState(p);
            if (state.getBlock() instanceof MatterMonitorBlock && state.getValue(MatterMonitorBlock.ACTIVE) != active) {
                server.setBlock(p, state.setValue(MatterMonitorBlock.ACTIVE, active), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
    }

    private void syncClient() {
        lastSyncPrimary = primaryValue;
        lastSyncSecondary = secondaryValue;
        lastSyncTrend = trendValue;
        lastSyncReady = networkReady;
        lastSyncMode = displayMode;
        lastSyncTarget = target;
        lastSyncThresholdMode = thresholdMode;
        lastSyncWarn = warnThreshold;
        lastSyncCrit = critThreshold;
        lastSyncWallLinked = wallLinked;
        lastSyncShowBar = showBar;
        lastSyncRedstoneAlarm = redstoneAlarm;
        lastSyncOptions = options;
        lastSyncStorageFilter = storageFilter;
        lastSyncStorageSlot = storageSlot;
        lastSyncHasRemote = remoteTargetPos != null;
        lastSyncWatchlistActive = watchlistActive();
        lastSyncCustomName = customName;
        lastSyncDetailLabel = detailLabel;
        lastSyncDetailColor = detailColor;
        lastSyncDetailUnit = detailUnit;
        lastSyncDetailSub = detailSub;
        lastSyncOverview = overview;
        lastSyncWallRows = wallRows;
        lastSyncHistory = history.length == 0 ? history : history.clone();
        if (level instanceof ServerLevel server) {
            BlockState state = getBlockState();
            server.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }
    }

    private void touchTopology() {
        if (level instanceof ServerLevel server) {
            ChunkRevisions.touchLoaded(server, worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
        }
    }

    public void afterRotation(ServerLevel server) {
        afterRotation(server, getBlockState().getValue(MatterMonitorBlock.FACING));
    }

    public void afterRotation(ServerLevel server, Direction previousFacing) {
        if (locked()) return;
        wallGeneration++;
        cacheNetwork(null);
        applyWallGeometry(1, 1, 0, 0);
        markChunkDirtyOnly();
        touchTopology();
        MatterMonitorWall.recomputeAround(server, worldPosition, previousFacing);
        Direction currentFacing = getBlockState().getValue(MatterMonitorBlock.FACING);
        if (currentFacing != previousFacing) {
            MatterMonitorWall.recomputeAround(server, worldPosition, currentFacing);
        }
        var master = findLoadedWallMaster();
        if (master != null) master.refreshTelemetryNow();
        // Notify BOTH old and new backing-block receivers unconditionally even if numeric alarmSignal is unchanged (P2-01).
        Block block = getBlockState().getBlock();
        MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, worldPosition, previousFacing, block);
        if (currentFacing != previousFacing) {
            MatterMonitorBlock.notifyLoadedAlarmNeighbors(server, worldPosition, currentFacing, block);
        }
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        writeMenuInit(buf, wallLinked);
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf, boolean clickedWallLinked) {
        buf.writeBlockPos(worldPosition);
        buf.writeEnum(displayMode);
        buf.writeBoolean(target != null);
        if (target != null) CellTransferPayload.writeKey(buf, target);
        buf.writeEnum(thresholdMode);
        buf.writeVarInt(warnThreshold);
        buf.writeVarInt(critThreshold);
        buf.writeVarInt(wallWidth);
        buf.writeVarInt(wallHeight);
        buf.writeBoolean(clickedWallLinked);
        buf.writeBoolean(showBar);
        buf.writeBoolean(redstoneAlarm);
        buf.writeEnum(storageFilter);
        buf.writeVarInt(storageSlot);
        buf.writeVarInt(watchlist.size());
        for (var key : watchlist) CellTransferPayload.writeKey(buf, key);
        buf.writeBoolean(remoteTargetPos != null);
        if (remoteTargetPos != null) {
            buf.writeBlockPos(remoteTargetPos);
            buf.writeUtf(remoteTargetLabel, MAX_REMOTE_LABEL_LENGTH);
        }
        // The init writer has no viewer. Non-public readings arrive via the authenticated menu state.
        boolean visible = !locked() && securityMode == SecurityMode.PUBLIC;
        buf.writeVarLong(visible ? Math.max(0L, primaryValue) : 0L);
        buf.writeVarLong(visible ? Math.max(0L, secondaryValue) : 0L);
        buf.writeLong(visible ? trendValue : 0L);
        buf.writeBoolean(visible && networkReady);
        buf.writeUtf(visible ? detailLabel : "", MAX_DETAIL_LABEL_LENGTH);
        buf.writeInt(visible ? detailColor : 0);
        buf.writeUtf(visible ? detailUnit : "", MAX_DETAIL_UNIT_LENGTH);
        buf.writeUtf(visible ? detailSub : "", MAX_DETAIL_SUB_LENGTH);
        (visible ? overview : OverviewData.EMPTY).writeBuf(buf);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
        options.writeBuf(buf);
    }

    /** Immediately refreshes any adjacent loaded TANK_LEVEL Matter Monitors when a target's security mode changes. */
    public static void refreshAdjacentLoadedMonitors(ServerLevel server, BlockPos targetPos) {
        for (Direction d : Direction.values()) {
            BlockPos adj = targetPos.relative(d);
            var chunk = server.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4);
            if (chunk == null) continue;
            if (chunk.getBlockEntity(adj) instanceof MatterMonitorBlockEntity monitor) {
                var master = monitor.findLoadedWallMaster();
                if (master != null && master.displayMode == DisplayMode.TANK_LEVEL) {
                    master.refreshTelemetryNow();
                    master.syncClient();
                }
            }
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        boolean publicVisible = !locked() && securityMode == SecurityMode.PUBLIC;
        boolean suppressStaleTank = false;
        if (publicVisible && isWallMaster() && displayMode == DisplayMode.TANK_LEVEL
                && level instanceof ServerLevel server && server.getServer().isSameThread()) {
            var live = sampleStorageWithSource(server, null);
            if (!live.reading().ready() || (!lastHistorySourceKey.isEmpty() && !sameHistorySource(live.sourceKey(), live.sourceBe()))) {
                suppressStaleTank = true;
            }
        }
        tag.putBoolean("locked", !publicVisible);
        tag.putInt("ww", wallWidth);
        tag.putInt("wh", wallHeight);
        tag.putInt("ox", masterOffsetX);
        tag.putInt("oy", masterOffsetY);
        tag.putBoolean("wl", wallLinked);
        tag.putBoolean("ready", publicVisible && networkReady && !suppressStaleTank);
        if (publicVisible && isWallMaster()) {
            tag.putString("mode", displayMode.id());
            tag.putString("tmode", thresholdMode.id());
            tag.putInt("twarn", warnThreshold);
            tag.putInt("tcrit", critThreshold);
            if (!showBar) tag.putBoolean("sb", false);
            if (redstoneAlarm) tag.putBoolean("ra", true);
            options.writeUpdateTag(tag);
            if (storageFilter != StorageFilter.AUTO) tag.putString("sf", storageFilter.id());
            if (storageSlot != 0) tag.putInt("ss", storageSlot);
            if (remoteTargetPos != null) tag.putBoolean("hr", true);
            if (watchlistActive()) tag.putBoolean("wl_act", true);
            if (!customName.isEmpty()) tag.putString("cn", customName);
            if (target != null) {
                tag.putString("target_id", target.id().toString());
                tag.putString("target_phase", target.phase().name().toLowerCase(Locale.ROOT));
            }
            if (!suppressStaleTank) {
                tag.putLong("p", primaryValue);
                tag.putLong("s", secondaryValue);
                tag.putLong("t", trendValue);
                if (!detailLabel.isEmpty()) tag.putString("dl", detailLabel);
                if (detailColor != 0) tag.putInt("dc", detailColor);
                if (!detailUnit.isEmpty()) tag.putString("du", detailUnit);
                if (!detailSub.isEmpty()) tag.putString("ds", detailSub);
                if (displayMode == DisplayMode.OVERVIEW) {
                    tag.put("ov", overview.writeTag());
                }
                if (!wallRows.isEmpty()) {
                    var rowList = new ListTag();
                    for (var r : wallRows) rowList.add(r.writeTag());
                    tag.put("rows", rowList);
                }
                if (isMultiPanelWall() && options.showGraph() && history.length > 0) {
                    tag.putByteArray("hist", history);
                }
            }
        }
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        clientLocked = input.getBooleanOr("locked", false);
        wallWidth = Math.clamp(input.getIntOr("ww", 1), 1, MatterMonitorWall.MAX_WIDTH);
        wallHeight = Math.clamp(input.getIntOr("wh", 1), 1, MatterMonitorWall.MAX_HEIGHT);
        masterOffsetX = Math.clamp(input.getIntOr("ox", 0), 0, wallWidth - 1);
        masterOffsetY = Math.clamp(input.getIntOr("oy", 0), 0, wallHeight - 1);
        wallLinked = input.getBooleanOr("wl", true);
        networkReady = !clientLocked && input.getBooleanOr("ready", false);
        target = null;
        customName = "";
        showBar = true;
        redstoneAlarm = false;
        options = MatterMonitorOptions.DEFAULT;
        storageFilter = StorageFilter.AUTO;
        storageSlot = 0;
        clientHasRemote = false;
        clientWatchlistActive = false;
        detailLabel = "";
        detailColor = 0;
        detailUnit = "";
        detailSub = "";
        overview = OverviewData.EMPTY;
        wallRows = List.of();
        history = new byte[0];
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
            clientHasRemote = input.getBooleanOr("hr", false);
            clientWatchlistActive = input.getBooleanOr("wl_act", false);
            customName = CustomNames.sanitize(input.getStringOr("cn", ""));
            var rawId = input.getString("target_id");
            var rawPhase = input.getString("target_phase");
            if (rawId.isPresent() && rawPhase.isPresent()
                    && rawId.get().length() <= CellPartitionData.MAX_ID_LENGTH
                    && rawPhase.get().length() <= 16) {
                try {
                    target = new SubstanceKey(SubstanceId.parse(rawId.get()), Phase.valueOf(rawPhase.get().toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException ignored) { target = null; }
            }
            primaryValue = input.getLongOr("p", 0L);
            secondaryValue = input.getLongOr("s", 0L);
            trendValue = input.getLongOr("t", 0L);
            detailLabel = cleanDetailLabel(input.getStringOr("dl", ""));
            detailColor = input.getIntOr("dc", 0);
            detailUnit = cleanDetailUnit(input.getStringOr("du", ""));
            detailSub = cleanDetailSub(input.getStringOr("ds", ""));
            input.read("ov", CompoundTag.CODEC).ifPresent(ov -> overview = OverviewData.readTag(ov));
            input.read("rows", CompoundTag.CODEC.listOf(0, MAX_WALL_ROWS)).ifPresent(list -> {
                var parsed = new ArrayList<WallRow>(list.size());
                for (var rowTag : list) parsed.add(WallRow.readTag(rowTag));
                wallRows = List.copyOf(parsed);
            });
            input.read("hist", com.mojang.serialization.Codec.BYTE_BUFFER).ifPresent(bb -> {
                int len = Math.min(HISTORY_SIZE, bb.remaining());
                if (len > 0) {
                    byte[] arr = new byte[len];
                    bb.get(arr);
                    for (int i = 0; i < len; i++) arr[i] = (byte) Math.clamp(arr[i] & 0xFF, 0, 100);
                    history = arr;
                }
            });
        } else {
            displayMode = DisplayMode.SUBSTANCE;
            thresholdMode = ThresholdMode.OFF;
            warnThreshold = 30;
            critThreshold = 10;
            primaryValue = secondaryValue = trendValue = 0L;
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) {
        handleUpdateTag(input);
    }

    @Override public void setRemoved() {
        cacheNetwork(null);
        if (level instanceof ServerLevel server) {
            ChunkRevisions.touchLoaded(server, worldPosition);
        }
        super.setRemoved();
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (locked()) {
            output.store(RAW_DATA, unsupportedData);
            return;
        }
        output.putInt("schema", SCHEMA_VERSION);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (displayMode != DisplayMode.SUBSTANCE) output.putString("mode", displayMode.id());
        if (target != null) {
            output.putString("target_id", target.id().toString());
            output.putString("target_phase", target.phase().name().toLowerCase(Locale.ROOT));
        }
        if (thresholdMode != ThresholdMode.OFF) output.putString("threshold_mode", thresholdMode.id());
        if (warnThreshold != 30) output.putInt("warn_threshold", warnThreshold);
        if (critThreshold != 10) output.putInt("crit_threshold", critThreshold);
        if (!wallLinked) output.putBoolean("wall_linked", false);
        if (!showBar) output.putBoolean("show_bar", false);
        if (redstoneAlarm) output.putBoolean("redstone_alarm", true);
        options.saveTo(output);
        if (storageFilter != StorageFilter.AUTO) output.putString("storage_filter", storageFilter.id());
        if (storageSlot != 0) output.putInt("storage_slot", storageSlot);
        if (!watchlist.isEmpty()) {
            var encoded = new ArrayList<CompoundTag>(watchlist.size());
            for (var key : watchlist) {
                var item = new CompoundTag();
                item.putString("id", key.id().toString());
                item.putString("phase", key.phase().name().toLowerCase(Locale.ROOT));
                encoded.add(item);
            }
            output.store("watchlist", CompoundTag.CODEC.listOf(), encoded);
        }
        if (remoteTargetPos != null) {
            output.putLong("remote_pos", remoteTargetPos.asLong());
            output.putString("remote_face", remoteTargetFace.getName());
            if (!remoteTargetLabel.isEmpty()) output.putString("remote_label", remoteTargetLabel);
            if (remoteTargetBlock != null) output.putString("remote_block", remoteTargetBlock.toString());
        }
        if (wallWidth != 1) output.putInt("wall_w", wallWidth);
        if (wallHeight != 1) output.putInt("wall_h", wallHeight);
        if (masterOffsetX != 0) output.putInt("wall_ox", masterOffsetX);
        if (masterOffsetY != 0) output.putInt("wall_oy", masterOffsetY);
    }

    private void lockUnsupported(CompoundTag raw, String reason) {
        unsupportedData = raw.copy();
        UUID preservedOwner = null;
        if (raw.get("owner") instanceof StringTag) {
            try {
                preservedOwner = UUID.fromString(raw.getStringOr("owner", ""));
            } catch (IllegalArgumentException ignored) {}
        }
        owner = preservedOwner;
        securityMode = SecurityMode.PRIVATE;
        wallLinked = false;
        wallWidth = 1;
        wallHeight = 1;
        masterOffsetX = 0;
        masterOffsetY = 0;
        alarmSignal = 0;
        networkReady = false;
        ReMatter.LOGGER.warn("Matter Monitor data at {} is kept unchanged and locked: {}", worldPosition, reason);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        cacheNetwork(null);
        unsupportedData = null;
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        displayMode = DisplayMode.SUBSTANCE;
        target = null;
        thresholdMode = ThresholdMode.OFF;
        warnThreshold = 30;
        critThreshold = 10;
        wallLinked = true;
        showBar = true;
        redstoneAlarm = false;
        options = MatterMonitorOptions.DEFAULT;
        storageFilter = StorageFilter.AUTO;
        storageSlot = 0;
        watchlist = List.of();
        remoteTargetPos = null;
        remoteTargetFace = Direction.UP;
        remoteTargetLabel = "";
        remoteTargetBlock = null;
        wallWidth = 1;
        wallHeight = 1;
        masterOffsetX = 0;
        masterOffsetY = 0;
        resetHistory();
        alarmSignal = 0;
        needsInitialSample = true;

        CompoundTag raw = input.read(RAW_DATA).orElseGet(CompoundTag::new);
        if (raw.isEmpty()) return;
        // Fail closed on unsupported schema or explicitly malformed security/owner tags (P2-11).
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA_VERSION) {
            lockUnsupported(raw, "unsupported schema " + raw.get("schema"));
            return;
        }
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof StringTag)) {
                lockUnsupported(raw, "malformed owner tag");
                return;
            }
            try {
                owner = UUID.fromString(raw.getStringOr("owner", ""));
            } catch (IllegalArgumentException invalidUuid) {
                lockUnsupported(raw, "invalid owner UUID");
                return;
            }
        }
        if (raw.contains("security")) {
            if (!(raw.get("security") instanceof StringTag)) {
                lockUnsupported(raw, "malformed security tag");
                return;
            }
            String secRaw = raw.getStringOr("security", "");
            if (!SecurityMode.validName(secRaw)) {
                lockUnsupported(raw, "invalid security mode '" + secRaw + "'");
                return;
            }
            securityMode = SecurityMode.load(secRaw);
        }
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        displayMode = DisplayMode.load(raw.getStringOr("mode", "substance"));
        String rawId = raw.getStringOr("target_id", "");
        String rawPhase = raw.getStringOr("target_phase", "");
        if (!rawId.isEmpty() && !rawPhase.isEmpty()
                && rawId.length() <= CellPartitionData.MAX_ID_LENGTH
                && rawPhase.length() <= 16) {
            try {
                target = new SubstanceKey(SubstanceId.parse(rawId), Phase.valueOf(rawPhase.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) { target = null; }
        }
        thresholdMode = ThresholdMode.load(raw.getStringOr("threshold_mode", "off"));
        warnThreshold = Math.clamp(raw.getIntOr("warn_threshold", 30), 0, 100);
        critThreshold = Math.clamp(raw.getIntOr("crit_threshold", 10), 0, 100);
        wallLinked = raw.getBooleanOr("wall_linked", true);
        showBar = raw.getBooleanOr("show_bar", true);
        redstoneAlarm = raw.getBooleanOr("redstone_alarm", false);
        options = MatterMonitorOptions.loadLenient(raw);
        storageFilter = StorageFilter.load(raw.getStringOr("storage_filter", "auto"));
        storageSlot = Math.clamp(raw.getIntOr("storage_slot", 0), 0, MAX_STORAGE_SLOT);
        if (raw.get("watchlist") instanceof ListTag listTag) {
            int limit = Math.min(MAX_WATCHLIST, listTag.size());
            var parsed = new ArrayList<SubstanceKey>(limit);
            for (int i = 0; i < listTag.size() && parsed.size() < MAX_WATCHLIST; i++) {
                if (!(listTag.get(i) instanceof CompoundTag item)) continue;
                String idStr = item.getStringOr("id", "");
                String phStr = item.getStringOr("phase", "");
                if (idStr.isEmpty() || idStr.length() > CellPartitionData.MAX_ID_LENGTH
                        || phStr.isEmpty() || phStr.length() > 16) continue;
                try {
                    parsed.add(new SubstanceKey(SubstanceId.parse(idStr), Phase.valueOf(phStr.toUpperCase(Locale.ROOT))));
                } catch (IllegalArgumentException ignored) {}
            }
            watchlist = sanitizeWatchlist(parsed);
        }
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
        wallWidth = Math.clamp(raw.getIntOr("wall_w", 1), 1, MatterMonitorWall.MAX_WIDTH);
        wallHeight = Math.clamp(raw.getIntOr("wall_h", 1), 1, MatterMonitorWall.MAX_HEIGHT);
        masterOffsetX = Math.clamp(raw.getIntOr("wall_ox", 0), 0, wallWidth - 1);
        masterOffsetY = Math.clamp(raw.getIntOr("wall_oy", 0), 0, wallHeight - 1);
        if (level instanceof ServerLevel) touchTopology();
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, "block.rematter.matter_monitor");
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new MatterMonitorMenu(id, inventory, this) : null;
    }
}
