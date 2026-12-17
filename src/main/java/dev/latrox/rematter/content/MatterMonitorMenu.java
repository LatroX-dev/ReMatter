package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.PrimalRateWindow;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import dev.latrox.rematter.network.CellTransferPayload;
import dev.latrox.rematter.network.MatterMonitorPayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Configuration menu for the wall-mounted Matter Monitor telemetry display. */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterMonitorMenu extends AbstractContainerMenu {
    public static final int CYCLE_SECURITY = 0;
    public static final int CYCLE_SECURITY_BACK = 1;
    public static final int TOGGLE_WALL_LINKED = 2;
    public static final int CLEAR_REMOTE_TARGET = 3;
    public static final int PREVIOUS_QUANTUM = 4;
    public static final int NEXT_QUANTUM = 5;

    private final Player viewer;
    private final @Nullable MatterMonitorBlockEntity monitor;
    private final BlockPos position;
    private final BlockPos clickedPosition;
    private long expectedWallGeneration;
    private final @Nullable Direction expectedFacing;
    private final DataSlot securityMode = DataSlot.standalone();
    private final DataSlot canManageSecurity = DataSlot.standalone();
    private DisplayMode displayMode = DisplayMode.SUBSTANCE;
    private @Nullable SubstanceKey target;
    private ThresholdMode thresholdMode = ThresholdMode.OFF;
    private int warnThreshold = 30;
    private int critThreshold = 10;
    private int wallWidth = 1;
    private int wallHeight = 1;
    private boolean wallLinked = true;
    private boolean showBar = true;
    private boolean redstoneAlarm = false;
    private MatterMonitorOptions options = MatterMonitorOptions.DEFAULT;
    private StorageFilter storageFilter = StorageFilter.AUTO;
    private int storageSlot = 0;
    private List<SubstanceKey> watchlist = List.of();
    private @Nullable BlockPos remotePos;
    private String remoteLabel = "";
    private final NetworkRateTracker viewerRates = new NetworkRateTracker();
    private final PrimalRateWindow viewerPrimalRates = new PrimalRateWindow();
    private long sampleRevision = Long.MIN_VALUE;
    private MatterMonitorBlockEntity.Reading reading = MatterMonitorBlockEntity.Reading.EMPTY;
    private long primaryValue;
    private long secondaryValue;
    private long trendValue;
    private boolean networkReady;
    private String detailLabel = "";
    private int detailColor;
    private String detailUnit = "";
    private String detailSub = "";
    private OverviewData overview = OverviewData.EMPTY;
    private String customName = "";
    private boolean initialSent;

    public MatterMonitorMenu(int id, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.MATTER_MONITOR_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.monitor = null;
        this.position = buf.readBlockPos();
        this.clickedPosition = this.position;
        this.expectedWallGeneration = 0L;
        this.expectedFacing = null;
        this.displayMode = buf.readEnum(DisplayMode.class);
        this.target = buf.readBoolean() ? CellTransferPayload.readKey(buf) : null;
        this.thresholdMode = buf.readEnum(ThresholdMode.class);
        this.warnThreshold = Math.clamp(buf.readVarInt(), 0, 100);
        this.critThreshold = Math.clamp(buf.readVarInt(), 0, 100);
        this.wallWidth = Math.clamp(buf.readVarInt(), 1, MatterMonitorWall.MAX_WIDTH);
        this.wallHeight = Math.clamp(buf.readVarInt(), 1, MatterMonitorWall.MAX_HEIGHT);
        this.wallLinked = buf.readBoolean();
        this.showBar = buf.readBoolean();
        this.redstoneAlarm = buf.readBoolean();
        this.storageFilter = buf.readEnum(StorageFilter.class);
        this.storageSlot = Math.clamp(buf.readVarInt(), 0, MatterMonitorBlockEntity.MAX_STORAGE_SLOT);
        int wCount = buf.readVarInt();
        if (wCount < 0 || wCount > MatterMonitorBlockEntity.MAX_WATCHLIST) {
            throw new IllegalArgumentException("Invalid Matter Monitor watchlist size: " + wCount);
        }
        var watch = new ArrayList<SubstanceKey>(wCount);
        for (int i = 0; i < wCount; i++) watch.add(CellTransferPayload.readKey(buf));
        this.watchlist = MatterMonitorBlockEntity.sanitizeWatchlist(watch);
        if (buf.readBoolean()) {
            this.remotePos = buf.readBlockPos();
            this.remoteLabel = buf.readUtf(MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH);
        }
        this.primaryValue = buf.readVarLong();
        this.secondaryValue = buf.readVarLong();
        this.trendValue = buf.readLong();
        this.networkReady = buf.readBoolean();
        this.detailLabel = buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_LABEL_LENGTH);
        this.detailColor = buf.readInt();
        this.detailUnit = buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_UNIT_LENGTH);
        this.detailSub = buf.readUtf(MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH);
        this.overview = OverviewData.readBuf(buf);
        if (buf.readableBytes() > 0) this.customName = CustomNames.sanitize(buf.readUtf(CustomNames.MAX_LENGTH));
        if (buf.readableBytes() > 0) this.options = MatterMonitorOptions.readBuf(buf);
        addDataSlot(securityMode);
        addDataSlot(canManageSecurity);
    }

    public MatterMonitorMenu(int id, Inventory playerInventory, MatterMonitorBlockEntity monitor) {
        this(id, playerInventory, monitor, monitor.getBlockPos());
    }

    public MatterMonitorMenu(int id, Inventory playerInventory, MatterMonitorBlockEntity monitor, BlockPos clickedPos) {
        super(ModContent.MATTER_MONITOR_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.monitor = monitor;
        this.position = monitor.getBlockPos();
        this.clickedPosition = clickedPos.immutable();
        this.expectedWallGeneration = monitor.wallGeneration();
        this.expectedFacing = monitor.getBlockState().hasProperty(MatterMonitorBlock.FACING)
                ? monitor.getBlockState().getValue(MatterMonitorBlock.FACING) : null;
        this.displayMode = monitor.displayMode();
        this.target = monitor.target();
        this.thresholdMode = monitor.thresholdMode();
        this.warnThreshold = monitor.warnThreshold();
        this.critThreshold = monitor.critThreshold();
        this.wallWidth = monitor.wallWidth();
        this.wallHeight = monitor.wallHeight();
        this.wallLinked = clickedWallLinked(monitor);
        this.showBar = monitor.showBar();
        this.redstoneAlarm = monitor.redstoneAlarm();
        this.options = monitor.options();
        this.storageFilter = monitor.storageFilter();
        this.storageSlot = monitor.storageSlot();
        this.watchlist = monitor.watchlist();
        this.remotePos = monitor.remoteTargetPos();
        this.remoteLabel = monitor.remoteTargetLabel();
        this.reading = monitor.menuReading(viewer, viewerRates, viewerPrimalRates);
        this.sampleRevision = monitor.sampleRevision();
        this.primaryValue = reading.primary();
        this.secondaryValue = reading.secondary();
        this.trendValue = reading.trend();
        this.networkReady = reading.ready();
        this.detailLabel = reading.detailLabel();
        this.detailColor = reading.detailColor();
        this.detailUnit = reading.detailUnit();
        this.detailSub = reading.detailSub();
        this.overview = reading.overview();
        this.customName = monitor.customName();
        securityMode.set(monitor.securityMode().ordinal());
        addDataSlot(securityMode);
        canManageSecurity.set(monitor.canManageSecurity(viewer) ? 1 : 0);
        addDataSlot(canManageSecurity);
    }

    private boolean clickedWallLinked(MatterMonitorBlockEntity master) {
        if (!clickedPosition.equals(position) && master.getLevel() instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(clickedPosition.getX() >> 4, clickedPosition.getZ() >> 4);
            if (chunk != null && chunk.getBlockEntity(clickedPosition) instanceof MatterMonitorBlockEntity clicked && !clicked.isRemoved()) {
                return clicked.wallLinked();
            }
        }
        return master.wallLinked();
    }

    public BlockPos position() { return position; }
    public DisplayMode displayMode() { return displayMode; }
    public @Nullable SubstanceKey target() { return target; }
    public ThresholdMode thresholdMode() { return thresholdMode; }
    public int warnThreshold() { return warnThreshold; }
    public int critThreshold() { return critThreshold; }
    public int wallWidth() { return wallWidth; }
    public int wallHeight() { return wallHeight; }
    public boolean wallLinked() { return wallLinked; }
    public boolean showBar() { return showBar; }
    public boolean redstoneAlarm() { return redstoneAlarm; }
    public MatterMonitorOptions options() { return options; }
    public StorageFilter storageFilter() { return storageFilter; }
    public int storageSlot() { return storageSlot; }
    public List<SubstanceKey> watchlist() { return watchlist; }
    public @Nullable BlockPos remotePos() { return remotePos; }
    public String remoteLabel() { return remoteLabel; }
    public long primaryValue() { return primaryValue; }
    public long secondaryValue() { return secondaryValue; }
    public long trendValue() { return trendValue; }
    public boolean networkReady() { return networkReady; }
    public String detailLabel() { return detailLabel; }
    public int detailColor() { return detailColor; }
    public String detailUnit() { return detailUnit; }
    public String detailSub() { return detailSub; }
    public OverviewData overview() { return overview; }
    public String customName() { return monitor != null ? monitor.customName() : customName; }
    public void setClientCustomName(String value) { customName = CustomNames.sanitize(value); }
    public SecurityMode securityMode() { return monitor != null ? monitor.securityMode() : SecurityMode.byIndex(securityMode.get()); }
    public boolean canManageSecurity() { return monitor != null ? monitor.canManageSecurity(viewer) : canManageSecurity.get() != 0; }

    public void renameFromClient(ServerPlayer player, String nextName) {
        if (monitor == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        monitor.setCustomName(nextName);
        broadcastChanges();
    }

    public void configureFromClient(ServerPlayer player, MatterMonitorPayload.Configure payload) {
        if (monitor == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        MatterMonitorOptions nextOptions = payload.options();
        boolean gridChanged = monitor.options().gridWidth() != nextOptions.gridWidth()
                || monitor.options().gridHeight() != nextOptions.gridHeight();
        if (gridChanged && monitor.wallLinked() && monitor.getLevel() instanceof ServerLevel server) {
            var predicted = MatterMonitorWall.previewWallAfterPaste(
                    server, monitor, monitor, true, monitor.owner(), monitor.securityMode(), false,
                    nextOptions.gridWidth(), nextOptions.gridHeight(), true);
            boolean permitted = server.mayInteract(player, predicted.masterPos());
            if (permitted) {
                for (BlockPos p : predicted.affectedComponent()) {
                    if (!server.mayInteract(player, p)) { permitted = false; break; }
                }
            }
            if (permitted) {
                for (BlockPos p : monitor.wallPositions()) {
                    if (!server.mayInteract(player, p)) { permitted = false; break; }
                }
            }
            if (!permitted) {
                nextOptions = nextOptions.withGrid(monitor.options().gridWidth(), monitor.options().gridHeight());
                gridChanged = false;
            }
        }
        boolean enteringQuantum = monitor.displayMode() != DisplayMode.QUANTUM_ENERGY
                && payload.displayMode() == DisplayMode.QUANTUM_ENERGY;
        monitor.configure(payload.displayMode(), payload.target(),
                payload.thresholdMode(), payload.warnThreshold(), payload.critThreshold(),
                payload.showBar(), payload.redstoneAlarm(), payload.storageFilter(),
                payload.storageSlot(), payload.watchlist(), nextOptions);
        if (enteringQuantum && monitor.quantumNetworkId() == null) monitor.cycleQuantumNetwork(player, true);
        if (gridChanged && monitor.isWallMaster() && !monitor.locked()) {
            boolean clickedStillMember = clickedPosition.equals(position);
            if (!clickedStillMember && monitor.getLevel() instanceof ServerLevel server) {
                var chunk = server.getChunkSource().getChunkNow(clickedPosition.getX() >> 4, clickedPosition.getZ() >> 4);
                if (chunk != null && chunk.getBlockEntity(clickedPosition) instanceof MatterMonitorBlockEntity found
                        && !found.isRemoved() && !found.locked() && found.findLoadedWallMaster() == monitor) {
                    clickedStillMember = true;
                }
            }
            if (clickedStillMember) {
                expectedWallGeneration = monitor.wallGeneration();
            }
        }
        broadcastChanges();
    }

    public void acceptState(MatterMonitorPayload.State state) {
        this.displayMode = state.displayMode();
        this.target = state.target();
        this.thresholdMode = state.thresholdMode();
        this.warnThreshold = state.warnThreshold();
        this.critThreshold = state.critThreshold();
        this.wallWidth = state.wallWidth();
        this.wallHeight = state.wallHeight();
        this.wallLinked = state.wallLinked();
        this.showBar = state.showBar();
        this.redstoneAlarm = state.redstoneAlarm();
        this.options = state.options();
        this.storageFilter = state.storageFilter();
        this.storageSlot = state.storageSlot();
        this.watchlist = state.watchlist();
        this.remotePos = state.remotePos();
        this.remoteLabel = state.remoteLabel();
        this.primaryValue = state.primaryValue();
        this.secondaryValue = state.secondaryValue();
        this.trendValue = state.trendValue();
        this.networkReady = state.networkReady();
        this.detailLabel = state.detailLabel();
        this.detailColor = state.detailColor();
        this.detailUnit = state.detailUnit();
        this.detailSub = state.detailSub();
        this.overview = state.overview();
        this.customName = state.customName();
    }

    @Override public boolean clickMenuButton(Player player, int action) {
        if (monitor == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return false;
        if (action == NEXT_QUANTUM || action == PREVIOUS_QUANTUM) {
            if (!monitor.cycleQuantumNetwork(player, action == NEXT_QUANTUM)) return false;
            broadcastChanges();
            return true;
        }
        if (action == CYCLE_SECURITY || action == CYCLE_SECURITY_BACK) {
            boolean changed = monitor.cycleSecurityMode(player, action == CYCLE_SECURITY);
            if (changed) {
                if (monitor.isWallMaster()) expectedWallGeneration = monitor.wallGeneration();
                broadcastChanges();
            }
            return changed;
        }
        if (action == TOGGLE_WALL_LINKED) {
            MatterMonitorBlockEntity clicked = monitor;
            if (!clickedPosition.equals(position) && monitor.getLevel() instanceof ServerLevel server) {
                var chunk = server.getChunkSource().getChunkNow(clickedPosition.getX() >> 4, clickedPosition.getZ() >> 4);
                if (chunk == null || !(chunk.getBlockEntity(clickedPosition) instanceof MatterMonitorBlockEntity found)
                        || found.isRemoved() || found.locked() || found.findLoadedWallMaster() != monitor) {
                    return false;
                }
                clicked = found;
            }
            boolean next = !clicked.wallLinked();
            clicked.setWallLinked(next);
            if (monitor.isWallMaster() && !monitor.locked()
                    && (clickedPosition.equals(position) || clicked.findLoadedWallMaster() == monitor)) {
                expectedWallGeneration = monitor.wallGeneration();
                broadcastChanges();
            }
            return true;
        }
        if (action == CLEAR_REMOTE_TARGET) {
            monitor.clearRemoteTarget();
            broadcastChanges();
            return true;
        }
        return false;
    }

    @Override public void broadcastChanges() {
        if (monitor != null && !stillValid(viewer)) return;
        if (monitor != null) {
            securityMode.set(monitor.securityMode().ordinal());
            canManageSecurity.set(monitor.canManageSecurity(viewer) ? 1 : 0);
        }
        super.broadcastChanges();
        if (monitor == null || !(viewer instanceof ServerPlayer serverPlayer)) return;
        var curMode = monitor.displayMode();
        var curTarget = monitor.target();
        var curTMode = monitor.thresholdMode();
        int curWarn = monitor.warnThreshold();
        int curCrit = monitor.critThreshold();
        int curW = monitor.wallWidth();
        int curH = monitor.wallHeight();
        boolean curLinked = clickedWallLinked(monitor);
        boolean curBar = monitor.showBar();
        boolean curRs = monitor.redstoneAlarm();
        var curOpts = monitor.options();
        var curFilter = monitor.storageFilter();
        int curSlot = monitor.storageSlot();
        var curWatch = monitor.watchlist();
        var curRemotePos = monitor.remoteTargetPos();
        var curRemoteLbl = monitor.remoteTargetLabel();
        // A permission change can precede the next one-second sample. Never resend its old network data.
        if (sampleRevision != monitor.sampleRevision() || curMode == DisplayMode.QUANTUM_ENERGY
                && reading.ready() && MonitorQuantumEnergy.resolve(monitor, viewer) == null) {
            reading = monitor.menuReading(viewer, viewerRates, viewerPrimalRates);
            sampleRevision = monitor.sampleRevision();
        }
        long curP = reading.primary();
        long curS = reading.secondary();
        long curT = reading.trend();
        boolean curReady = reading.ready();
        String curLabel = reading.detailLabel();
        int curColor = reading.detailColor();
        String curUnit = reading.detailUnit();
        String curSub = reading.detailSub();
        OverviewData curOv = reading.overview();
        String curName = monitor.customName();
        if (!initialSent || displayMode != curMode || !Objects.equals(target, curTarget)
                || thresholdMode != curTMode || warnThreshold != curWarn || critThreshold != curCrit
                || wallWidth != curW || wallHeight != curH || wallLinked != curLinked
                || showBar != curBar || redstoneAlarm != curRs || !options.equals(curOpts) || storageFilter != curFilter
                || storageSlot != curSlot || !watchlist.equals(curWatch)
                || !Objects.equals(remotePos, curRemotePos) || !remoteLabel.equals(curRemoteLbl)
                || primaryValue != curP || secondaryValue != curS || trendValue != curT
                || networkReady != curReady || !detailLabel.equals(curLabel) || detailColor != curColor
                || !detailUnit.equals(curUnit) || !detailSub.equals(curSub)
                || !overview.equals(curOv) || !customName.equals(curName)) {
            initialSent = true;
            displayMode = curMode;
            target = curTarget;
            thresholdMode = curTMode;
            warnThreshold = curWarn;
            critThreshold = curCrit;
            wallWidth = curW;
            wallHeight = curH;
            wallLinked = curLinked;
            showBar = curBar;
            redstoneAlarm = curRs;
            options = curOpts;
            storageFilter = curFilter;
            storageSlot = curSlot;
            watchlist = curWatch;
            remotePos = curRemotePos;
            remoteLabel = curRemoteLbl;
            primaryValue = curP;
            secondaryValue = curS;
            trendValue = curT;
            networkReady = curReady;
            detailLabel = curLabel;
            detailColor = curColor;
            detailUnit = curUnit;
            detailSub = curSub;
            overview = curOv;
            customName = curName;
            PacketDistributor.sendToPlayer(serverPlayer, new MatterMonitorPayload.State(
                    containerId, curMode, curTarget, curTMode, curWarn, curCrit, curW, curH,
                    curLinked, curBar, curRs, curFilter, curSlot, curWatch, curRemotePos, curRemoteLbl,
                    curP, curS, curT, curReady, curLabel, curColor, curUnit, curSub, curOv, curName, curOpts));
        }
    }

    @Override public boolean stillValid(Player player) {
        if (monitor == null) return true;
        if (monitor.isRemoved() || monitor.locked() || !monitor.isWallMaster() || monitor.wallGeneration() != expectedWallGeneration) {
            return false;
        }
        if (expectedFacing != null && (!monitor.getBlockState().hasProperty(MatterMonitorBlock.FACING)
                || monitor.getBlockState().getValue(MatterMonitorBlock.FACING) != expectedFacing)) {
            return false;
        }
        if (monitor.getLevel() instanceof ServerLevel server) {
            var clickedChunk = server.getChunkSource().getChunkNow(clickedPosition.getX() >> 4, clickedPosition.getZ() >> 4);
            if (clickedChunk == null) {
                return false;
            }
            if (server.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == null) {
                return false;
            }
            if (!server.mayInteract(player, clickedPosition) || !server.mayInteract(player, position)) {
                return false;
            }
            if (!clickedPosition.equals(position)) {
                if (!(clickedChunk.getBlockEntity(clickedPosition) instanceof MatterMonitorBlockEntity clicked)
                        || clicked.isRemoved() || clicked.locked() || clicked.findLoadedWallMaster() != monitor) {
                    return false;
                }
            }
        }
        return monitor.stillValid(player);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
}
