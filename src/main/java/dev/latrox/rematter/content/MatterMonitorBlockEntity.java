package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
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

    public enum DisplayMode {
        SUBSTANCE("substance"),
        NETWORK_ENERGY("network_energy"),
        REACTOR_FLUX("reactor_flux"),
        NETWORK_STATUS("network_status"),
        TANK_LEVEL("tank_level"),
        OVERVIEW("overview"),
        QUANTUM_ENERGY("quantum_energy");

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

        public CompoundTag writeTag() { return MonitorPanelCodec.writeTag(this); }
        public static WallRow readTag(CompoundTag tag) { return MonitorPanelCodec.readWallRow(tag); }
        public void writeBuf(RegistryFriendlyByteBuf buf) { MonitorPanelCodec.writeBuf(this, buf); }
        public static WallRow readBuf(RegistryFriendlyByteBuf buf) { return MonitorPanelCodec.readWallRow(buf); }
    }

    /** Compact multi-metric dashboard snapshot used by {@link DisplayMode#OVERVIEW}. */
    public record OverviewData(
            long energyStored, long energyCap, long netFePerTick,
            long activeWorkers, long totalWorkers, long stalledWorkers,
            long primalStored, long primalCap,
            long storageUsed, long storageCap) {
        public static final OverviewData EMPTY = new OverviewData(0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);

        public CompoundTag writeTag() { return MonitorPanelCodec.writeTag(this); }
        public static OverviewData readTag(CompoundTag tag) { return MonitorPanelCodec.readOverviewData(tag); }
        public void writeBuf(RegistryFriendlyByteBuf buf) { MonitorPanelCodec.writeBuf(this, buf); }
        public static OverviewData readBuf(RegistryFriendlyByteBuf buf) { return MonitorPanelCodec.readOverviewData(buf); }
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
    private MonitorPanelSettings panel = new MonitorPanelSettings();
    private boolean wallLinked = true;
    private @Nullable CompoundTag unsupportedData;

    // Multi-panel wall geometry (master is always masterOffsetX==0 && masterOffsetY==0)
    private int wallWidth = 1;
    private int wallHeight = 1;
    private int masterOffsetX = 0;
    private int masterOffsetY = 0;

    private final MonitorTelemetry telemetry = new MonitorTelemetry(this);

    // Client-synced snapshot values (only populated when PUBLIC so private data never leaks to unprivileged clients).
    private boolean clientLocked;
    private boolean clientHasRemote;
    private boolean clientWatchlistActive;
    private @Nullable MachineMatterNetwork cachedNetwork;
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

    public MatterMonitorBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.MATTER_MONITOR_ENTITY.get(), pos, state);
    }

    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return panel.customName; }
    public @Nullable UUID quantumNetworkId() { return panel.quantumNetwork; }

    boolean cycleQuantumNetwork(Player player, boolean forward) {
        if (displayMode() != DisplayMode.QUANTUM_ENERGY || !isWallMaster() || !networkLive()
                || player.level() != level || player.isSpectator() || !canAccess(player)) return false;
        UUID next = MonitorQuantumEnergy.next(this, player, forward);
        if (next == null || next.equals(panel.quantumNetwork)) return false;
        panel.quantumNetwork = next;
        telemetry.history.reset();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        return true;
    }

    public DisplayMode displayMode() { return panel.displayMode; }
    public @Nullable SubstanceKey target() { return panel.target; }
    public ThresholdMode thresholdMode() { return panel.thresholdMode; }
    public int warnThreshold() { return panel.warnThreshold; }
    public int critThreshold() { return panel.critThreshold; }
    public boolean wallLinked() { return wallLinked; }
    public boolean showBar() { return panel.showBar; }
    public boolean redstoneAlarm() { return panel.redstoneAlarm; }
    public MatterMonitorOptions options() { return panel.options; }
    public StorageFilter storageFilter() { return panel.storageFilter; }
    public int storageSlot() { return panel.storageSlot; }
    public List<SubstanceKey> watchlist() { return panel.watchlist; }
    public @Nullable BlockPos remoteTargetPos() { return panel.remoteTargetPos; }
    public Direction remoteTargetFace() { return panel.remoteTargetFace; }
    public String remoteTargetLabel() { return panel.remoteTargetLabel; }
    public @Nullable Identifier remoteTargetBlock() { return panel.remoteTargetBlock; }
    public boolean hasRemoteTarget() { return panel.remoteTargetPos != null || clientHasRemote; }
    public boolean locked() { return unsupportedData != null; }
    public boolean watchlistActive() {
        return level != null && level.isClientSide()
                ? clientWatchlistActive
                : (panel.displayMode == DisplayMode.SUBSTANCE && !panel.watchlist.isEmpty());
    }

    /** Returns the active substance subject driving primary telemetry, GUI preview, Jade, and alarm (P2-05). */
    public @Nullable SubstanceKey effectiveSubstanceTarget() {
        return (isMultiPanelWall() && !panel.watchlist.isEmpty()) ? panel.watchlist.get(0) : panel.target;
    }
    public int wallWidth() { return wallWidth; }
    public int wallHeight() { return wallHeight; }
    public int masterOffsetX() { return masterOffsetX; }
    public int masterOffsetY() { return masterOffsetY; }
    public boolean isWallMaster() { return masterOffsetX == 0 && masterOffsetY == 0; }
    public long wallGeneration() { return wallGeneration; }
    public int alarmSignal() {
        if (telemetry.alarmSignal != 0 && displayMode() == DisplayMode.QUANTUM_ENERGY
                && MonitorQuantumEnergy.resolve(this, null) == null) return 0;
        return telemetry.alarmSignal;
    }

    /** Overflow-safe integer percentage in {@code [0, 100]} for arbitrary 64-bit quantities (including {@code Long.MAX_VALUE}). */
    public static int safePercent(long amount, long capacity) {
        return MatterMonitorWall.safePercent(amount, capacity);
    }

    public long primaryValue() { return telemetry.currentReading.primary(); }
    public long secondaryValue() { return telemetry.currentReading.secondary(); }
    public long trendValue() { return telemetry.currentReading.trend(); }
    public boolean networkReady() { return telemetry.currentReading.ready(); }
    public String detailLabel() { return telemetry.currentReading.detailLabel(); }
    public int detailColor() { return telemetry.currentReading.detailColor(); }
    public String detailUnit() { return telemetry.currentReading.detailUnit(); }
    public String detailSub() { return telemetry.currentReading.detailSub(); }
    public OverviewData overview() { return telemetry.currentReading.overview(); }
    public List<WallRow> wallRows() { return telemetry.currentReading.wallRows(); }
    public byte[] history() { return telemetry.history.copy(); }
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
        return panel.hasCustomConfig();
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
        panel.adopt(other.panel, worldPosition);
        telemetry.history.reset();
        markChunkDirtyOnly();
    }

    void clearSlaveConfig() {
        if (locked()) return;
        boolean hadAlarm = telemetry.alarmSignal != 0;
        if (!panel.hasCustomConfig() && panel.remoteTargetLabel.isEmpty() && panel.remoteTargetBlock == null
                && telemetry.currentReading.equals(Reading.EMPTY) && telemetry.history.isEmpty() && !hadAlarm) return;
        panel = new MonitorPanelSettings();
        telemetry.currentReading = Reading.EMPTY;
        telemetry.history.reset();
        telemetry.alarmSignal = 0;
        telemetry.needsInitialSample = true;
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

    /**
     * Resolves the loaded, mutually-consistent bottom-left master tile on the server without ever force-loading chunks.
     * Returns {@code null} if this tile is a slave whose master chunk is unloaded or whose wall membership no longer matches.
     */
    public @Nullable MatterMonitorBlockEntity findLoadedWallMaster() {
        return MonitorWallMembers.master(this);
    }

    /** Convenience resolver for client rendering and legacy callers; returns {@code this} if unloaded. */
    public MatterMonitorBlockEntity wallMaster() {
        var resolved = findLoadedWallMaster();
        return resolved != null ? resolved : this;
    }

    /** All block positions belonging to this master's wall (just {@code worldPosition} for 1x1 or non-master). */
    public List<BlockPos> wallPositions() {
        return MonitorWallMembers.positions(this);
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
        if (panel.customName.equals(clean)) return;
        panel.customName = clean;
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
        return MonitorWallMembers.stillValid(this, player);
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        return MonitorWallMembers.setSecurityMode(this, player, next, MatterMonitorBlockEntity::applySecuritySilent);
    }

    private void applySecuritySilent(SecurityMode next) {
        securityMode = next;
        if (next != SecurityMode.PUBLIC) {
            telemetry.alarmSignal = 0;
        }
        if (level != null) level.invalidateCapabilities(worldPosition);
        telemetry.rateTracker.reset();
        telemetry.primalRates.reset();
        telemetry.history.reset();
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

    MachineMatterNetwork matterNetwork(boolean deep) {
        return MonitorWallMembers.network(this, deep);
    }

    MachineMatterNetwork matterNetworkDirect(boolean deep) {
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
            panel.customName = fromItem;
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
        claimUnownedPanels(player.getUUID());
    }

    private void claimUnownedPanels(UUID claimed) {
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
                claimUnownedPanels(claimed);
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
        configure(nextMode, nextTarget, panel.thresholdMode, panel.warnThreshold, panel.critThreshold);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit) {
        configure(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                panel.showBar, panel.redstoneAlarm, panel.storageFilter, panel.storageSlot, panel.watchlist);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                          boolean nextShowBar, boolean nextRedstoneAlarm,
                          StorageFilter nextStorageFilter, int nextStorageSlot,
                          @Nullable List<SubstanceKey> nextWatchlist) {
        configure(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                nextShowBar, nextRedstoneAlarm, nextStorageFilter, nextStorageSlot, nextWatchlist, panel.options);
    }

    public void configure(DisplayMode nextMode, @Nullable SubstanceKey nextTarget,
                          ThresholdMode nextThresholdMode, int nextWarn, int nextCrit,
                          boolean nextShowBar, boolean nextRedstoneAlarm,
                          StorageFilter nextStorageFilter, int nextStorageSlot,
                          @Nullable List<SubstanceKey> nextWatchlist,
                          @Nullable MatterMonitorOptions nextOptions) {
        if (locked()) return;
        var next = new MonitorPanelSettings.Display(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                nextShowBar, nextRedstoneAlarm, nextStorageFilter, nextStorageSlot, nextWatchlist, nextOptions);
        if (!next.valid()) return;
        boolean gridChanged = panel.gridChanged(next);
        boolean seriesChanged = panel.seriesChanged(next);
        if (!seriesChanged && !gridChanged && !panel.styleChanged(next)) return;
        List<BlockPos> priorPositions = gridChanged ? wallPositions() : List.of();
        panel.apply(next);
        telemetry.primalRates.reset();
        if (seriesChanged) telemetry.history.reset();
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
        awardLogisticsGuidance();
    }

    /** Updates explicit grid dimensions in place before a card-paste wall recomputation. */
    void setGridHintBeforeRecompute(int gridWidth, int gridHeight) {
        if (locked()) return;
        MatterMonitorOptions next = panel.options.withGrid(gridWidth, gridHeight);
        if (!panel.options.equals(next)) {
            panel.options = next;
            markChunkDirtyOnly();
        }
    }

    /** Result of a single non-mutating remote-target validation pass (P2-04). */
    public record RemoteTargetCheck(boolean valid, @Nullable Identifier blockId) {
        public static final RemoteTargetCheck INVALID = new RemoteTargetCheck(false, null);
    }

    /**
     * Checks chunk safety before calling {@code getCapability} on an external target:
     * for any double {@code ChestBlock} (including Trapped and Copper chests), BOTH halves must already be loaded
     * via {@code getChunkNow} so {@code DoubleBlockCombiner} never triggers a synchronous chunk load (P1-03).
     */
    public static boolean isExternalTargetChunkSafe(ServerLevel server, BlockPos pos) {
        return MonitorExternalStorage.isExternalTargetChunkSafe(server, pos);
    }

    /**
     * Prevents passive or automated monitor reads from unpacking unopened Vanilla loot tables
     * ({@code RandomizableContainer#getLootTable()}) or bypassing Vanilla container locks (P2-06).
     */
    public static boolean isBlockedVanillaContainer(ServerLevel server, BlockPos pos) {
        return MonitorExternalStorage.isBlockedVanillaContainer(server, pos);
    }

    /** Pure pre-check validating a remote target bind against a specific anchor master position & wall footprint. */
    public RemoteTargetCheck checkRemoteTargetAt(ServerLevel server, Player player,
                                                 BlockPos anchorMasterPos, List<BlockPos> anchorWallPositions,
                                                 @Nullable UUID effectiveOwner, SecurityMode effectiveSecurity,
                                                 BlockPos targetPos, Direction accessFace) {
        return MonitorTargetAccess.validate(this, server, player, anchorMasterPos, anchorWallPositions,
                effectiveOwner, effectiveSecurity, targetPos, accessFace);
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
        return MonitorExternalStorage.hasAnyExternalReadableCap(server, pos, accessFace);
    }

    /** Applies an already-validated remote target atomically without re-querying external providers (P2-04). */
    void applyValidatedRemoteTarget(BlockPos targetPos, Direction accessFace, String label,
                                    @Nullable Identifier blockId, boolean switchToStorageIfUnset) {
        if (locked()) return;
        panel.bind(targetPos, accessFace, label, blockId, switchToStorageIfUnset);
        telemetry.history.reset();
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
                panel.options, applyRemoteOverride, nextRemotePos, nextRemoteFace, nextRemoteLabel, nextRemoteBlock);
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
        var next = new MonitorPanelSettings.Display(nextMode, nextTarget, nextThresholdMode, nextWarn, nextCrit,
                nextShowBar, nextRedstoneAlarm, nextStorageFilter, nextStorageSlot, nextWatchlist, nextOptions);
        if (!next.valid()) return;
        panel.apply(next);
        if (applyRemoteOverride) {
            if (nextRemotePos != null) {
                panel.bind(nextRemotePos, nextRemoteFace != null ? nextRemoteFace : Direction.UP,
                        nextRemoteLabel, nextRemoteBlock, false);
            } else {
                panel.clearRemote();
            }
        }
        telemetry.primalRates.reset();
        telemetry.history.reset();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        syncClient();
        notifyWallAlarmNeighbors();
        awardLogisticsGuidance();
    }

    private void awardLogisticsGuidance() {
        if (level instanceof ServerLevel srv && owner != null) {
            dev.latrox.rematter.guide.GuidanceProgress.award(srv, owner, dev.latrox.rematter.guide.GuidanceEvent.NETWORK_LOGISTICS);
        }
    }

    public void clearRemoteTarget() {
        if (locked()) return;
        if (panel.remoteTargetPos == null && panel.remoteTargetLabel.isEmpty() && panel.remoteTargetBlock == null) return;
        panel.clearRemote();
        telemetry.history.reset();
        markChunkDirtyOnly();
        refreshTelemetryNow();
        syncClient();
    }

    public void serverTick() {
        if (!networkLive() || !(level instanceof ServerLevel server)) return;
        if (!isWallMaster()) return;
        if (!telemetry.needsInitialSample && Math.floorMod(server.getGameTime() + worldPosition.asLong(), 20L) != 0L) return;
        refreshTelemetryNow();
    }

    long sampleRevision() { return telemetry.sampleRevision; }
    boolean needsInitialSample() { return telemetry.needsInitialSample; }

    Reading menuReading(Player viewer, NetworkRateTracker tracker, PrimalRateWindow viewerPrimalRates) {
        return telemetry.menuReading(viewer, tracker, viewerPrimalRates);
    }

    /** Viewer-scoped telemetry read for Jade providers (never leaks cached or unauthorized private telemetry). */
    public Reading jadeReading(@Nullable Player viewer) {
        return telemetry.jadeReading(viewer);
    }

    boolean isMultiPanelWall() {
        return wallWidth >= 2 || wallHeight >= 2;
    }

    public void refreshTelemetryNow() {
        telemetry.refresh();
    }

    private void notifySelfAlarmNeighbors() {
        MonitorWallMembers.notifySelf(this);
    }

    void notifyWallAlarmNeighbors() {
        MonitorWallMembers.notifyWall(this);
    }

    private void syncClient() {
        telemetry.syncClient();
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
        MonitorPanelCodec.writeMenu(this, telemetry.currentReading, buf, clickedWallLinked);
    }

    /** Immediately refreshes any adjacent loaded TANK_LEVEL Matter Monitors when a target's security mode changes. */
    public static void refreshAdjacentLoadedMonitors(ServerLevel server, BlockPos targetPos) {
        for (Direction d : Direction.values()) {
            BlockPos adj = targetPos.relative(d);
            var chunk = server.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4);
            if (chunk == null) continue;
            if (chunk.getBlockEntity(adj) instanceof MatterMonitorBlockEntity monitor) {
                var master = monitor.findLoadedWallMaster();
                if (master != null && master.displayMode() == DisplayMode.TANK_LEVEL) {
                    master.refreshTelemetryNow();
                    master.syncClient();
                }
            }
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return MonitorPanelCodec.updateTag(this, telemetry.currentReading, telemetry.history);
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
        panel.readUpdate(input, clientLocked);
        clientHasRemote = false;
        clientWatchlistActive = false;
        telemetry.history.reset();
        telemetry.currentReading = Reading.EMPTY;
        if (!clientLocked) {
            clientHasRemote = input.getBooleanOr("hr", false);
            clientWatchlistActive = input.getBooleanOr("wl_act", false);
            telemetry.currentReading = MonitorReadingCodec.read(input);
            input.read("hist", com.mojang.serialization.Codec.BYTE_BUFFER).ifPresent(telemetry.history::read);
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
            output.store(unsupportedData.copy());
            return;
        }
        MonitorPersistence.save(this, output);
    }

    private void lockUnsupported(CompoundTag raw, String reason) {
        unsupportedData = raw.copy();
        securityMode = SecurityMode.PRIVATE;
        wallLinked = false;
        wallWidth = 1;
        wallHeight = 1;
        masterOffsetX = 0;
        masterOffsetY = 0;
        telemetry.alarmSignal = 0;
        telemetry.currentReading = new Reading(telemetry.currentReading.primary(), telemetry.currentReading.secondary(), telemetry.currentReading.trend(), false,
                telemetry.currentReading.detailLabel(), telemetry.currentReading.detailColor(), telemetry.currentReading.detailUnit(), telemetry.currentReading.detailSub(),
                telemetry.currentReading.overview(), telemetry.currentReading.wallRows());
        ReMatter.LOGGER.warn("Matter Monitor data at {} is kept unchanged and locked: {}", worldPosition, reason);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        cacheNetwork(null);
        unsupportedData = null;
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        panel = new MonitorPanelSettings();
        wallLinked = true;
        wallWidth = 1;
        wallHeight = 1;
        masterOffsetX = 0;
        masterOffsetY = 0;
        telemetry.history.reset();
        telemetry.alarmSignal = 0;
        telemetry.needsInitialSample = true;

        CompoundTag raw = BlockEntityRawData.read(input).tag();
        if (raw.isEmpty()) return;
        var header = MonitorPersistence.header(raw);
        owner = header.owner();
        if (header.rejection() != null) {
            lockUnsupported(raw, header.rejection());
            return;
        }
        securityMode = header.mode();
        panel.load(raw, worldPosition);
        wallLinked = raw.getBooleanOr("wall_linked", true);
        wallWidth = Math.clamp(raw.getIntOr("wall_w", 1), 1, MatterMonitorWall.MAX_WIDTH);
        wallHeight = Math.clamp(raw.getIntOr("wall_h", 1), 1, MatterMonitorWall.MAX_HEIGHT);
        masterOffsetX = Math.clamp(raw.getIntOr("wall_ox", 0), 0, wallWidth - 1);
        masterOffsetY = Math.clamp(raw.getIntOr("wall_oy", 0), 0, wallHeight - 1);
        if (level instanceof ServerLevel) touchTopology();
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(panel.customName, "block.rematter.matter_monitor");
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new MatterMonitorMenu(id, inventory, this) : null;
    }
}
