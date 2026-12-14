package dev.latrox.rematter.content;

import dev.latrox.rematter.network.PipeConnectorPayload;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Menu for the built-in Transport Pipe Connector UI (per-side Mode, Distribution, Priority, Redstone, Filter, Security). */
@IPNIgnore
@IPNPlayerSideOnly
public final class PipeConnectorMenu extends AbstractContainerMenu {
    public static final int CYCLE_SECURITY = 0;
    public static final int CYCLE_SECURITY_BACK = 1;

    public static final int TAB_CONNECTOR = 0;
    public static final int TAB_FILTER = 1;
    public static final int TAB_SETTINGS = 2;

    private final @Nullable TransportPipeBlockEntity pipe;
    private final Player player;
    private final BlockPos position;
    private final PipeMedium medium;
    private final PipeTier tier;
    private final Direction initialSide;
    private boolean redstoneRegionLoaded;
    private boolean redstoneActive;
    private int conduitMask;
    private int endpointMask;
    private int appliedSeq;
    private int clientSyncVersion;
    private final EnumMap<Direction, PipeSideOverride> overrides = new EnumMap<>(Direction.class);
    private final EnumMap<Direction, PipeConnectionMode> modes = new EnumMap<>(Direction.class);
    private final EnumMap<Direction, PipeConnectorConfig> configs = new EnumMap<>(Direction.class);
    private int activeTab = TAB_CONNECTOR;

    private final DataSlot securitySlot = DataSlot.standalone();
    private final DataSlot canManageSlot = DataSlot.standalone();
    private PipeConnectorPayload.@Nullable State sent;

    public PipeConnectorMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.PIPE_CONNECTOR_MENU.get(), id);
        this.pipe = null;
        this.player = inventory.player;
        this.position = buf.readBlockPos();
        int mOrd = buf.readVarInt();
        var mediums = PipeMedium.values();
        this.medium = mOrd >= 0 && mOrd < mediums.length ? mediums[mOrd] : PipeMedium.ITEM;
        int tOrd = buf.readVarInt();
        var tiers = PipeTier.values();
        this.tier = tOrd >= 0 && tOrd < tiers.length ? tiers[tOrd] : PipeTier.BASIC;
        int dOrd = buf.readVarInt();
        this.initialSide = dOrd >= 0 && dOrd < Direction.values().length ? Direction.values()[dOrd] : Direction.NORTH;
        this.redstoneRegionLoaded = buf.readBoolean();
        this.redstoneActive = buf.readBoolean();
        this.conduitMask = buf.readVarInt() & 0x3F;
        this.endpointMask = buf.readVarInt() & 0x3F;
        for (Direction d : Direction.values()) {
            overrides.put(d, PipeSideOverride.byIndex(buf.readVarInt()));
            int cmOrd = buf.readVarInt();
            var cmodes = PipeConnectionMode.values();
            modes.put(d, cmOrd >= 0 && cmOrd < cmodes.length ? cmodes[cmOrd] : PipeConnectionMode.NONE);
            configs.put(d, PipeConnectorConfig.decode(buf));
        }
        initSlots(inventory);
    }

    public PipeConnectorMenu(int id, Inventory inventory, TransportPipeBlockEntity pipe, Direction initialSide) {
        super(ModContent.PIPE_CONNECTOR_MENU.get(), id);
        this.pipe = pipe;
        this.player = inventory.player;
        this.position = pipe.getBlockPos();
        this.medium = pipe.medium();
        this.tier = pipe.tier();
        this.initialSide = initialSide == null ? Direction.NORTH : initialSide;
        this.redstoneRegionLoaded = pipe.getLevel() instanceof ServerLevel sl && pipe.isRedstoneRegionLoaded(sl);
        this.redstoneActive = pipe.getLevel() instanceof ServerLevel sl && pipe.hasLiveRedstoneSignal(sl);
        this.conduitMask = pipe.getLevel() instanceof ServerLevel sl ? pipe.conduitNeighborMask(sl) : 0;
        this.endpointMask = pipe.getLevel() instanceof ServerLevel sl ? pipe.deviceEndpointMask(sl) : 0;
        for (Direction d : Direction.values()) {
            overrides.put(d, pipe.sideOverride(d));
            modes.put(d, pipe.modeOn(d));
            configs.put(d, pipe.connectorConfig(d));
        }
        initSlots(inventory);
    }

    private void initSlots(Inventory inventory) {
        addDataSlot(securitySlot);
        addDataSlot(canManageSlot);
        int invX = 38, invY = 132;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new ToggleableSlot(inventory, col + row * 9 + 9, invX + col * 18, invY + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new ToggleableSlot(inventory, col, invX + col * 18, invY + 58));
        }
    }

    private final class ToggleableSlot extends Slot {
        ToggleableSlot(Inventory inv, int idx, int x, int y) { super(inv, idx, x, y); }
        @Override public boolean isActive() { return activeTab != TAB_SETTINGS; }
    }

    public void setActiveTab(int tab) { this.activeTab = tab; }
    public BlockPos position() { return position; }
    public PipeMedium medium() { return medium; }
    public PipeTier tier() { return tier; }
    public Direction initialSide() { return initialSide; }
    public boolean redstoneRegionLoaded() { return redstoneRegionLoaded; }
    public boolean redstoneActive() { return redstoneActive; }
    public boolean isConduitSide(Direction d) { return d != null && (conduitMask & (1 << d.ordinal())) != 0; }
    public boolean isDeviceEndpointSide(Direction d) { return d != null && (endpointMask & (1 << d.ordinal())) != 0; }
    public int endpointMask() { return endpointMask; }
    public int appliedSeq() { return appliedSeq; }
    public int clientSyncVersion() { return clientSyncVersion; }
    public PipeSideOverride sideOverride(Direction d) { return overrides.getOrDefault(d, PipeSideOverride.AUTO); }
    public PipeConnectionMode connectionMode(Direction d) { return modes.getOrDefault(d, PipeConnectionMode.NONE); }
    public PipeConnectorConfig connectorConfig(Direction d) { return configs.getOrDefault(d, PipeConnectorConfig.DEFAULT); }
    public SecurityMode securityMode() { return SecurityMode.byIndex(securitySlot.get()); }
    public boolean canManageSecurity() { return canManageSlot.get() != 0; }

    public void acceptState(PipeConnectorPayload.State state) {
        this.appliedSeq = state.appliedSeq();
        this.redstoneRegionLoaded = state.redstoneRegionLoaded();
        this.redstoneActive = state.redstoneActive();
        this.conduitMask = state.conduitMask();
        this.endpointMask = state.endpointMask();
        Direction[] dirs = Direction.values();
        for (int i = 0; i < dirs.length && i < state.sides().size(); i++) {
            var s = state.sides().get(i);
            overrides.put(dirs[i], s.override());
            modes.put(dirs[i], s.mode());
            configs.put(dirs[i], s.config());
        }
        this.clientSyncVersion++;
    }

    public void configureFromClient(ServerPlayer sp, PipeConnectorPayload.ConfigureSide pkt) {
        if (pipe == null || sp.isSpectator() || !stillValid(sp)) return;
        this.appliedSeq = Math.max(this.appliedSeq, pkt.clientSeq());
        if (pipe.getLevel() instanceof ServerLevel sl && pipe.isLiveDeviceEndpoint(sl, pkt.side(), true)) {
            pipe.setConnectorConfig(sp, pkt.side(), pkt.override(), pkt.config());
        }
        // Always echo authoritative state back so normalized or rejected drafts immediately snap to real server state.
        sent = null;
        broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player actor, int id) {
        if (pipe == null || actor.isSpectator() || !stillValid(actor)) return false;
        return switch (id) {
            case CYCLE_SECURITY -> pipe.setSecurityMode(actor, pipe.securityMode().next());
            case CYCLE_SECURITY_BACK -> pipe.setSecurityMode(actor, pipe.securityMode().previous());
            default -> false;
        };
    }

    @Override public ItemStack quickMoveStack(Player actor, int index) { return ItemStack.EMPTY; }

    @Override public void broadcastChanges() {
        if (pipe != null && player instanceof ServerPlayer sp) {
            if (!stillValid(sp)) {
                sp.closeContainer();
                return;
            }
            securitySlot.set(pipe.securityMode().ordinal());
            canManageSlot.set(pipe.canManageSecurity(sp) ? 1 : 0);
        }
        super.broadcastChanges();
        if (pipe == null || !(player instanceof ServerPlayer sp) || !stillValid(sp)) return;
        var list = new ArrayList<PipeConnectorPayload.SideSnapshot>(Direction.values().length);
        for (Direction d : Direction.values()) {
            list.add(new PipeConnectorPayload.SideSnapshot(pipe.sideOverride(d), pipe.modeOn(d), pipe.connectorConfig(d)));
        }
        boolean regionLoaded = pipe.getLevel() instanceof ServerLevel sl && pipe.isRedstoneRegionLoaded(sl);
        boolean rs = pipe.getLevel() instanceof ServerLevel sl && pipe.hasLiveRedstoneSignal(sl);
        int cMask = pipe.getLevel() instanceof ServerLevel sl ? pipe.conduitNeighborMask(sl) : 0;
        int eMask = pipe.getLevel() instanceof ServerLevel sl ? pipe.deviceEndpointMask(sl) : 0;
        this.conduitMask = cMask;
        this.endpointMask = eMask;
        var payload = new PipeConnectorPayload.State(containerId, appliedSeq, regionLoaded, rs, cMask, eMask, list);
        if (!payload.equals(sent)) {
            sent = payload;
            PacketDistributor.sendToPlayer(sp, payload);
        }
    }

    @Override public boolean stillValid(Player actor) { return pipe != null && pipe.stillValid(actor); }

    /**
     * Per-direction client draft state shared across {@code init()} (window resize rebuilds), side switches,
     * and {@code refresh()}. Each of the 6 directions tracks its own unconfirmed override, config, and pending
     * sequence so switching WEST -> NORTH -> WEST or resizing before server acknowledgement never discards an
     * in-flight edit while server-normalized conduit replies still snap back cleanly on confirmation.
     */
    public static final class DraftState {
        private final PipeSideOverride[] overrides = new PipeSideOverride[Direction.values().length];
        private final PipeConnectorConfig[] configs = new PipeConnectorConfig[Direction.values().length];
        private final int[] pendingSeqBySide = new int[Direction.values().length];
        private boolean initialized;
        private int nextClientSeq;
        private int lastSeenSyncVersion = -1;

        public DraftState() {
            java.util.Arrays.fill(overrides, PipeSideOverride.AUTO);
            java.util.Arrays.fill(configs, PipeConnectorConfig.DEFAULT);
        }

        public PipeSideOverride overrideOf(Direction d) { return overrides[d.ordinal()]; }
        public PipeConnectorConfig configOf(Direction d) { return configs[d.ordinal()]; }
        public int pendingSeqOf(Direction d) { return pendingSeqBySide[d.ordinal()]; }

        /** Called from {@code Screen.init()} on initial open AND every window resize rebuild. */
        public void onInit(PipeConnectorMenu menu) {
            onInit(menu::sideOverride, menu::connectorConfig, menu.clientSyncVersion(), menu.appliedSeq());
        }

        public void onInit(java.util.function.Function<Direction, PipeSideOverride> srvOverrides,
                           java.util.function.Function<Direction, PipeConnectorConfig> srvConfigs,
                           int syncVer, int appliedSeq) {
            if (!initialized) {
                initialized = true;
                for (Direction d : Direction.values()) {
                    overrides[d.ordinal()] = srvOverrides.apply(d);
                    configs[d.ordinal()] = srvConfigs.apply(d);
                }
                lastSeenSyncVersion = syncVer;
                return;
            }
            syncFromServer(srvOverrides, srvConfigs, syncVer, appliedSeq, Direction.NORTH);
        }

        /**
         * Syncs each direction whose pending sequence has been acknowledged by the server; preserves unconfirmed
         * drafts on any other direction. Returns true iff {@code selectedSide}'s filter list changed.
         */
        public boolean syncFromMenu(PipeConnectorMenu menu, Direction selectedSide) {
            return syncFromServer(menu::sideOverride, menu::connectorConfig, menu.clientSyncVersion(), menu.appliedSeq(), selectedSide);
        }

        public boolean syncFromServer(java.util.function.Function<Direction, PipeSideOverride> srvOverrides,
                                      java.util.function.Function<Direction, PipeConnectorConfig> srvConfigs,
                                      int syncVer, int acked, Direction selectedSide) {
            if (syncVer == lastSeenSyncVersion) return false;
            lastSeenSyncVersion = syncVer;
            boolean selectedFilterChanged = false;
            for (Direction d : Direction.values()) {
                int idx = d.ordinal();
                if (acked >= pendingSeqBySide[idx]) {
                    PipeConnectorConfig srvCfg = srvConfigs.apply(d);
                    if (d == selectedSide && !srvCfg.filterIds().equals(configs[idx].filterIds())) {
                        selectedFilterChanged = true;
                    }
                    overrides[idx] = srvOverrides.apply(d);
                    configs[idx] = srvCfg;
                }
            }
            return selectedFilterChanged;
        }

        /** Records a local per-side edit and returns the sequenced ConfigureSide payload to transmit. */
        public PipeConnectorPayload.ConfigureSide recordLocalEdit(
                int containerId, Direction side, PipeSideOverride nextOverride, PipeConnectorConfig nextConfig) {
            int idx = side.ordinal();
            overrides[idx] = nextOverride;
            configs[idx] = nextConfig;
            int seq = ++nextClientSeq;
            pendingSeqBySide[idx] = seq;
            return new PipeConnectorPayload.ConfigureSide(containerId, seq, side, nextOverride, nextConfig);
        }
    }
}
