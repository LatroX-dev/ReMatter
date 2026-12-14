package dev.latrox.rematter.content;

import dev.latrox.rematter.network.MatterVoidPayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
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

/** Menu for the Universal Void / Matter Annihilator (filter editor, manual trash slot, 6-side ports, Redstone/Security). */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterVoidMenu extends AbstractContainerMenu {
    // 0..5 side forward, 6..11 side backward
    public static final int CYCLE_SECURITY = 12;
    public static final int CYCLE_SECURITY_BACK = 13;
    public static final int CYCLE_REDSTONE = 14;
    public static final int CYCLE_REDSTONE_BACK = 15;
    public static final int TOGGLE_AUTOMATION = 16;
    public static final int SELECT_TAB_VOID = 17;
    public static final int SELECT_TAB_FILTER = 18;
    public static final int SELECT_TAB_SETTINGS = 19;
    public static final int TOGGLE_PAUSED = 20;

    public static final int TAB_VOID = 0;
    public static final int TAB_FILTER = 1;
    public static final int TAB_SETTINGS = 2;

    private final @Nullable MatterVoidBlockEntity matterVoid;
    private final Player player;
    private final BlockPos position;
    private boolean filterWhitelist;
    private List<Identifier> filterIds;
    private int filterRevision;
    private int appliedSeq;
    private int clientSyncVersion;
    private int ownChainBase = -1;
    private int ownChainHead = -1;
    private int portModes;
    private RedstoneMode redstoneMode;
    private boolean automationAllowed;
    private boolean paused;
    private long voidedCount;
    private String customName;
    private int activeTab = TAB_VOID;

    private final DataSlot securitySlot = DataSlot.standalone();
    private final DataSlot canManageSlot = DataSlot.standalone();
    private MatterVoidPayload.@Nullable State sent;

    public MatterVoidMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, null, buf.readBlockPos(), buf.readBoolean(), readFilterList(buf),
                buf.readVarInt(), buf.readVarInt(), RedstoneMode.byIndex(buf.readVarInt()), buf.readBoolean(),
                buf.readBoolean(), buf.readVarLong(), buf.readUtf(CustomNames.MAX_LENGTH));
    }

    public MatterVoidMenu(int id, Inventory inventory, MatterVoidBlockEntity mv) {
        this(id, inventory, mv, mv.getBlockPos(), mv.filterWhitelist(), mv.filterIds(),
                mv.filterRevision(), mv.packedPortModes(), mv.redstoneMode(), mv.automationAllowed(),
                mv.paused(), mv.voidedCount(), mv.customName());
    }

    private static List<Identifier> readFilterList(RegistryFriendlyByteBuf buf) {
        int n = Math.clamp(buf.readVarInt(), 0, MatterVoidBlockEntity.MAX_FILTER_ENTRIES);
        var list = new ArrayList<Identifier>(n);
        for (int i = 0; i < n; i++) {
            Identifier id = Identifier.tryParse(buf.readUtf(CellPartitionData.MAX_ID_LENGTH));
            if (id != null && !id.getPath().isEmpty()) list.add(id);
        }
        return List.copyOf(list);
    }

    private MatterVoidMenu(int id, Inventory inventory, @Nullable MatterVoidBlockEntity mv, BlockPos pos,
                           boolean filterWhitelist, List<Identifier> filterIds, int filterRevision, int portModes,
                           RedstoneMode redstoneMode, boolean automationAllowed, boolean paused, long voidedCount, String customName) {
        super(ModContent.MATTER_VOID_MENU.get(), id);
        this.matterVoid = mv;
        this.player = inventory.player;
        this.position = pos;
        this.filterWhitelist = filterWhitelist;
        this.filterIds = List.copyOf(filterIds);
        this.filterRevision = filterRevision;
        this.portModes = portModes;
        this.redstoneMode = redstoneMode;
        this.automationAllowed = automationAllowed;
        this.paused = paused;
        this.voidedCount = voidedCount;
        this.customName = CustomNames.sanitize(customName);

        addDataSlot(securitySlot);
        addDataSlot(canManageSlot);

        // Slot 0: Manual Trash / Void Slot on Tab 0 (destroys accepted items immediately on drop)
        addSlot(new TrashSlot(new SimpleContainer(1), 0, 22, 82));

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

    private final class TrashSlot extends Slot {
        TrashSlot(SimpleContainer c, int idx, int x, int y) { super(c, idx, x, y); }
        @Override public boolean isActive() { return activeTab == TAB_VOID; }
        @Override public void set(ItemStack stack) {
            if (matterVoid != null && activeTab == TAB_VOID && !stack.isEmpty() && matterVoid.voidManualStack(stack)) {
                super.set(ItemStack.EMPTY);
                broadcastChanges();
                return;
            }
            super.set(stack.isEmpty() ? ItemStack.EMPTY : stack);
        }
        @Override public boolean mayPlace(ItemStack stack) {
            if (activeTab != TAB_VOID || stack.isEmpty()) return false;
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (matterVoid != null) return matterVoid.allowsResource(PipeMedium.ITEM, id, null);
            boolean listed = id != null && filterIds.contains(id);
            return filterIds.isEmpty() ? !filterWhitelist : (filterWhitelist ? listed : !listed);
        }
    }

    private final class ToggleableSlot extends Slot {
        ToggleableSlot(Inventory inv, int idx, int x, int y) { super(inv, idx, x, y); }
        @Override public boolean isActive() { return activeTab != TAB_SETTINGS; }
    }

    public void setActiveTab(int tab) { this.activeTab = tab; }
    public int activeTab() { return activeTab; }
    public BlockPos position() { return position; }
    public boolean filterWhitelist() { return filterWhitelist; }
    public List<Identifier> filterIds() { return filterIds; }
    public int filterRevision() { return filterRevision; }
    public int appliedSeq() { return appliedSeq; }
    public int clientSyncVersion() { return clientSyncVersion; }
    public MachinePortMode portMode(MachinePortMode.Side side) { return PortSides.unpack(portModes, side); }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean paused() { return paused; }
    public long voidedCount() { return voidedCount; }
    public String customName() { return customName; }
    public SecurityMode securityMode() { return SecurityMode.byIndex(securitySlot.get()); }
    public boolean canManageSecurity() { return canManageSlot.get() != 0; }

    public void acceptState(MatterVoidPayload.State s) {
        this.filterRevision = s.filterRevision();
        this.appliedSeq = s.appliedSeq();
        this.filterWhitelist = s.filterWhitelist();
        this.filterIds = s.filterIds();
        this.portModes = s.portModes();
        this.redstoneMode = RedstoneMode.byIndex(s.redstoneMode());
        this.automationAllowed = s.automationAllowed();
        this.paused = s.paused();
        this.voidedCount = s.voidedCount();
        this.customName = s.customName();
        this.clientSyncVersion++;
    }

    public void configureFromClient(ServerPlayer sp, MatterVoidPayload.Configure cfg) {
        if (matterVoid == null || sp.isSpectator() || !stillValid(sp)) return;
        this.appliedSeq = Math.max(this.appliedSeq, cfg.clientSeq());
        int liveRev = matterVoid.filterRevision();
        int expected = cfg.expectedRevision();
        boolean matchesLive = expected == liveRev;
        boolean matchesOwnChain = ownChainHead == liveRev && expected == ownChainBase;
        if (matchesLive || matchesOwnChain) {
            if (matterVoid.configureFilterIfRevision(liveRev, cfg.filterWhitelist(), cfg.filterIds())) {
                if (matchesLive) ownChainBase = liveRev;
                ownChainHead = matterVoid.filterRevision();
            }
        } else {
            ownChainBase = -1;
            ownChainHead = -1;
        }
        // Always echo authoritative state so rejected stale revisions or normalized lists immediately resync.
        sent = null;
        broadcastChanges();
    }

    public void renameFromClient(ServerPlayer sp, String nextName) {
        if (matterVoid == null || sp.isSpectator() || !stillValid(sp)) return;
        if (matterVoid.canManageSecurity(sp)) {
            matterVoid.setCustomName(nextName);
        }
        sent = null;
        broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player actor, int id) {
        if (matterVoid == null || actor.isSpectator() || !stillValid(actor)) return false;
        if (id >= 0 && id < 6) return matterVoid.stepPortMode(MachinePortMode.Side.values()[id], true);
        if (id >= 6 && id < 12) return matterVoid.stepPortMode(MachinePortMode.Side.values()[id - 6], false);
        return switch (id) {
            case CYCLE_SECURITY -> matterVoid.cycleSecurityMode(actor, true);
            case CYCLE_SECURITY_BACK -> matterVoid.cycleSecurityMode(actor, false);
            case CYCLE_REDSTONE -> matterVoid.cycleRedstoneMode(true);
            case CYCLE_REDSTONE_BACK -> matterVoid.cycleRedstoneMode(false);
            case TOGGLE_AUTOMATION -> matterVoid.toggleAutomation();
            case TOGGLE_PAUSED -> matterVoid.togglePaused();
            case SELECT_TAB_VOID -> { activeTab = TAB_VOID; yield true; }
            case SELECT_TAB_FILTER -> { activeTab = TAB_FILTER; yield true; }
            case SELECT_TAB_SETTINGS -> { activeTab = TAB_SETTINGS; yield true; }
            default -> false;
        };
    }

    @Override public ItemStack quickMoveStack(Player actor, int index) {
        // Deliberately do NOT shift-click destroy items from player inventory by accident!
        return ItemStack.EMPTY;
    }

    @Override public void broadcastChanges() {
        if (matterVoid != null && player instanceof ServerPlayer sp) {
            if (!stillValid(sp)) {
                sp.closeContainer();
                return;
            }
            securitySlot.set(matterVoid.securityMode().ordinal());
            canManageSlot.set(matterVoid.canManageSecurity(sp) ? 1 : 0);
        }
        super.broadcastChanges();
        if (matterVoid == null || !(player instanceof ServerPlayer sp) || !stillValid(sp)) return;
        var payload = new MatterVoidPayload.State(
                containerId, matterVoid.filterRevision(), appliedSeq,
                matterVoid.filterWhitelist(), matterVoid.filterIds(),
                matterVoid.packedPortModes(), matterVoid.redstoneMode().ordinal(),
                matterVoid.automationAllowed(), matterVoid.paused(), matterVoid.voidedCount(), matterVoid.customName());
        if (!payload.equals(sent)) {
            sent = payload;
            PacketDistributor.sendToPlayer(sp, payload);
        }
    }

    @Override public boolean stillValid(Player actor) { return matterVoid != null && matterVoid.stillValid(actor); }

    /**
     * Client-side filter draft state shared across {@code init()} (including window resize rebuilds) and {@code refresh()}.
     * Keeps unconfirmed local edits and their base revision intact until {@code appliedSeq >= pendingFilterSeq}, then
     * applies authoritative server snapshots cleanly.
     */
    public static final class DraftState {
        private boolean initialized;
        private boolean whitelist;
        private List<Identifier> filterIds = List.of();
        private int baseRevision;
        private int nextClientSeq;
        private int pendingSeq;
        private int lastSeenSyncVersion = -1;

        public boolean whitelist() { return whitelist; }
        public List<Identifier> filterIds() { return filterIds; }
        public int baseRevision() { return baseRevision; }
        public int pendingSeq() { return pendingSeq; }

        /** Called from {@code Screen.init()} on initial open AND every window resize rebuild. */
        public void onInit(MatterVoidMenu menu) {
            onInit(menu.filterWhitelist(), menu.filterIds(), menu.filterRevision(), menu.clientSyncVersion(), menu.appliedSeq());
        }

        public void onInit(boolean srvWhitelist, List<Identifier> srvFilterIds, int srvRevision, int syncVer, int appliedSeq) {
            if (!initialized) {
                initialized = true;
                whitelist = srvWhitelist;
                filterIds = List.copyOf(srvFilterIds);
                baseRevision = srvRevision;
                lastSeenSyncVersion = syncVer;
                return;
            }
            syncFromServer(srvWhitelist, srvFilterIds, srvRevision, syncVer, appliedSeq);
        }

        /** Applies server state iff a new sync arrived AND all local in-flight edits have been acknowledged; returns true if filter list changed. */
        public boolean syncFromMenu(MatterVoidMenu menu) {
            return syncFromServer(menu.filterWhitelist(), menu.filterIds(), menu.filterRevision(), menu.clientSyncVersion(), menu.appliedSeq());
        }

        public boolean syncFromServer(boolean srvWhitelist, List<Identifier> srvFilterIds, int srvRevision, int syncVer, int appliedSeq) {
            if (syncVer == lastSeenSyncVersion) return false;
            lastSeenSyncVersion = syncVer;
            if (appliedSeq < pendingSeq) return false;
            List<Identifier> cleanSrv = List.copyOf(srvFilterIds);
            boolean changed = !cleanSrv.equals(filterIds);
            whitelist = srvWhitelist;
            filterIds = cleanSrv;
            baseRevision = srvRevision;
            return changed;
        }

        /** Records a local filter/mode edit and builds the next sequenced Configure packet carrying the last confirmed base revision. */
        public MatterVoidPayload.Configure recordLocalEdit(int containerId, boolean nextWhitelist, List<Identifier> nextFilterIds) {
            this.whitelist = nextWhitelist;
            this.filterIds = List.copyOf(nextFilterIds);
            int seq = ++nextClientSeq;
            this.pendingSeq = seq;
            return new MatterVoidPayload.Configure(containerId, baseRevision, seq, this.whitelist, this.filterIds);
        }
    }
}
