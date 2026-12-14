package dev.latrox.rematter.content;

import dev.latrox.rematter.network.StorageBinPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Menu for ReMatter Storage Bins (Storage controls + 6-side port configuration + Security/Redstone/Automation). */
@IPNIgnore
@IPNPlayerSideOnly
public final class StorageBinMenu extends AbstractContainerMenu {
    // 0..5 = side forward, 6..11 = side backward
    public static final int TOGGLE_LOCK = 12;
    public static final int TOGGLE_VOID = 13;
    public static final int EXTRACT_ONE = 14;
    public static final int EXTRACT_STACK = 15;
    public static final int DEPOSIT_ALL = 16;
    public static final int CYCLE_SECURITY = 17;
    public static final int CYCLE_SECURITY_BACK = 18;
    public static final int CYCLE_REDSTONE = 19;
    public static final int CYCLE_REDSTONE_BACK = 20;
    public static final int TOGGLE_AUTOMATION = 21;

    private final @Nullable StorageBinBlockEntity bin;
    private final Player player;
    private final BlockPos position;
    private StorageBinTier tier;
    private boolean locked;
    private int count;
    private boolean lockedFilter;
    private boolean voidOverflow;
    private int sideModes;
    private RedstoneMode redstoneMode;
    private boolean automationAllowed;
    private String customName;
    private ItemStack previewItem;
    private boolean settingsOpen;

    private final DataSlot securitySlot = DataSlot.standalone();
    private final DataSlot canManageSlot = DataSlot.standalone();
    private @Nullable StorageBinPayload sent;
    private int clientSyncVersion;

    public StorageBinMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, null, buf.readBlockPos(), StorageBinTier.byIndex(buf.readVarInt()),
                buf.readBoolean(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean(),
                buf.readVarInt(), RedstoneMode.byIndex(buf.readVarInt()), buf.readBoolean(),
                buf.readUtf(CustomNames.MAX_LENGTH), ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
    }

    public StorageBinMenu(int id, Inventory inventory, StorageBinBlockEntity bin) {
        this(id, inventory, bin, bin.getBlockPos(), bin.tier(), bin.locked(),
                bin.storedCount(), bin.lockedFilter(), bin.voidOverflow(), bin.packedSideModes(),
                bin.redstoneMode(), bin.automationAllowed(), bin.customName(),
                bin.storedItem().isEmpty() ? ItemStack.EMPTY : bin.storedItem().toStack(1));
    }

    private StorageBinMenu(int id, Inventory inventory, @Nullable StorageBinBlockEntity bin, BlockPos pos,
                           StorageBinTier tier, boolean locked, int count, boolean lockedFilter, boolean voidOverflow,
                           int sideModes, RedstoneMode redstoneMode, boolean automationAllowed, String customName,
                           ItemStack previewItem) {
        super(ModContent.STORAGE_BIN_MENU.get(), id);
        this.bin = bin;
        this.player = inventory.player;
        this.position = pos;
        this.tier = tier;
        this.locked = locked;
        this.count = count;
        this.lockedFilter = lockedFilter;
        this.voidOverflow = voidOverflow;
        this.sideModes = sideModes;
        this.redstoneMode = redstoneMode;
        this.automationAllowed = automationAllowed;
        this.customName = CustomNames.sanitize(customName);
        this.previewItem = previewItem.copy();

        addDataSlot(securitySlot);
        addDataSlot(canManageSlot);

        int invX = 28;
        int invY = 132;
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
        ToggleableSlot(Inventory inv, int index, int x, int y) { super(inv, index, x, y); }
        @Override public boolean isActive() { return !settingsOpen; }
    }

    public void setSettings(boolean open) { this.settingsOpen = open; }
    public BlockPos position() { return position; }
    public StorageBinTier tier() { return tier; }
    public int capacity() { return tier.capacity(); }
    public boolean locked() { return locked; }
    public int count() { return count; }
    public boolean lockedFilter() { return lockedFilter; }
    public boolean voidOverflow() { return voidOverflow; }
    public StorageBinSideMode sideMode(MachinePortMode.Side side) { return StorageBinSideMode.unpack(sideModes, side); }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public String customName() { return customName; }
    public int clientSyncVersion() { return clientSyncVersion; }
    public void setClientCustomName(String clean) { this.customName = CustomNames.sanitize(clean); }
    public ItemStack previewItem() { return previewItem; }
    public SecurityMode securityMode() { return SecurityMode.byIndex(securitySlot.get()); }
    public boolean canManageSecurity() { return canManageSlot.get() != 0; }

    public void accept(StorageBinPayload payload) {
        this.tier = StorageBinTier.byIndex(payload.tier());
        this.locked = payload.locked();
        this.count = payload.count();
        this.lockedFilter = payload.lockedFilter();
        this.voidOverflow = payload.voidOverflow();
        this.sideModes = payload.sideModes();
        this.redstoneMode = RedstoneMode.byIndex(payload.redstoneMode());
        this.automationAllowed = payload.automationAllowed();
        this.customName = payload.customName();
        this.previewItem = payload.previewItem().copy();
        this.clientSyncVersion++;
    }

    public void renameFromClient(ServerPlayer sp, String nextName) {
        if (bin == null || sp.isSpectator() || !stillValid(sp)) return;
        if (bin.canManageSecurity(sp)) {
            bin.setCustomName(nextName);
        }
        sent = null;
        broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player actor, int id) {
        if (bin == null || actor.isSpectator() || !stillValid(actor)) return false;
        if (id >= 0 && id < 6) {
            return bin.stepSideMode(MachinePortMode.Side.values()[id], true);
        }
        if (id >= 6 && id < 12) {
            return bin.stepSideMode(MachinePortMode.Side.values()[id - 6], false);
        }
        return switch (id) {
            case TOGGLE_LOCK -> bin.toggleLockedFilter();
            case TOGGLE_VOID -> bin.toggleVoidOverflow();
            case EXTRACT_ONE -> !bin.extractToPlayer(actor, 1).isEmpty();
            case EXTRACT_STACK -> !bin.extractToPlayer(actor, 64).isEmpty();
            case DEPOSIT_ALL -> bin.depositAllMatching(actor) > 0;
            case CYCLE_SECURITY -> bin.cycleSecurityMode(actor, true);
            case CYCLE_SECURITY_BACK -> bin.cycleSecurityMode(actor, false);
            case CYCLE_REDSTONE -> bin.cycleRedstoneMode(true);
            case CYCLE_REDSTONE_BACK -> bin.cycleRedstoneMode(false);
            case TOGGLE_AUTOMATION -> bin.toggleAutomation();
            default -> false;
        };
    }

    @Override public ItemStack quickMoveStack(Player actor, int index) {
        if (bin == null || actor.isSpectator() || !stillValid(actor) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem() || slot.container != actor.getInventory()) return ItemStack.EMPTY;
        ItemStack copy = slot.getItem().copy();
        int moved = bin.depositFromPlayerSlot(actor, slot.getContainerSlot());
        if (moved <= 0) return ItemStack.EMPTY;
        slot.setChanged();
        broadcastChanges();
        return copy;
    }

    @Override public void broadcastChanges() {
        if (bin != null && player instanceof ServerPlayer sp) {
            if (!stillValid(sp)) {
                sp.closeContainer();
                return;
            }
            securitySlot.set(bin.securityMode().ordinal());
            canManageSlot.set(bin.canManageSecurity(sp) ? 1 : 0);
        }
        super.broadcastChanges();
        if (bin == null || !(player instanceof ServerPlayer sp) || !stillValid(sp)) return;
        ItemStack preview = bin.storedItem().isEmpty() ? ItemStack.EMPTY : bin.storedItem().toStack(1);
        var payload = new StorageBinPayload(
                containerId, bin.tier().ordinal(), bin.locked(), bin.storedCount(),
                bin.lockedFilter(), bin.voidOverflow(), bin.packedSideModes(),
                bin.redstoneMode().ordinal(), bin.automationAllowed(), bin.customName(), preview);
        if (!payloadEquals(sent, payload)) {
            sent = payload;
            PacketDistributor.sendToPlayer(sp, payload);
        }
    }

    private static boolean payloadEquals(@Nullable StorageBinPayload a, StorageBinPayload b) {
        if (a == null) return false;
        return a.containerId() == b.containerId()
                && a.tier() == b.tier()
                && a.locked() == b.locked()
                && a.count() == b.count()
                && a.lockedFilter() == b.lockedFilter()
                && a.voidOverflow() == b.voidOverflow()
                && a.sideModes() == b.sideModes()
                && a.redstoneMode() == b.redstoneMode()
                && a.automationAllowed() == b.automationAllowed()
                && a.customName().equals(b.customName())
                && ItemStack.isSameItemSameComponents(a.previewItem(), b.previewItem());
    }

    @Override public boolean stillValid(Player actor) {
        return bin != null && bin.stillValid(actor);
    }
}
