package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.network.ChargingPadPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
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

/** Menu for the Charging Pad (4 charging slots, FE readout, 6-side port configuration, Security/Redstone). */
@IPNIgnore
@IPNPlayerSideOnly
public final class ChargingPadMenu extends AbstractContainerMenu {
    // 0..5 side forward, 6..11 side backward
    public static final int CYCLE_SECURITY = 12;
    public static final int CYCLE_SECURITY_BACK = 13;
    public static final int CYCLE_REDSTONE = 14;
    public static final int CYCLE_REDSTONE_BACK = 15;
    public static final int TOGGLE_AUTOMATION = 16;

    private final @Nullable ChargingPadBlockEntity pad;
    private final Player player;
    private final BlockPos position;
    private int energy;
    private boolean chargingActive;
    private int portModes;
    private RedstoneMode redstoneMode;
    private boolean automationAllowed;
    private String customName;
    private boolean settingsOpen;

    private final DataSlot securitySlot = DataSlot.standalone();
    private final DataSlot canManageSlot = DataSlot.standalone();
    private @Nullable ChargingPadPayload sent;
    private int clientSyncVersion;

    public ChargingPadMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, null, new SimpleContainer(ChargingPadBlockEntity.SLOT_COUNT),
                buf.readBlockPos(), buf.readVarInt(), buf.readBoolean(),
                buf.readVarInt(), RedstoneMode.byIndex(buf.readVarInt()), buf.readBoolean(),
                buf.readUtf(CustomNames.MAX_LENGTH));
    }

    public ChargingPadMenu(int id, Inventory inventory, ChargingPadBlockEntity pad) {
        this(id, inventory, pad, pad, pad.getBlockPos(),
                (int) pad.energyStored(), pad.chargingActive(), pad.packedPortModes(),
                pad.redstoneMode(), pad.automationAllowed(), pad.customName());
    }

    private ChargingPadMenu(int id, Inventory inventory, @Nullable ChargingPadBlockEntity pad, Container container,
                            BlockPos pos, int energy, boolean chargingActive, int portModes,
                            RedstoneMode redstoneMode, boolean automationAllowed, String customName) {
        super(ModContent.CHARGING_PAD_MENU.get(), id);
        this.pad = pad;
        this.player = inventory.player;
        this.position = pos;
        this.energy = energy;
        this.chargingActive = chargingActive;
        this.portModes = portModes;
        this.redstoneMode = redstoneMode;
        this.automationAllowed = automationAllowed;
        this.customName = CustomNames.sanitize(customName);

        addDataSlot(securitySlot);
        addDataSlot(canManageSlot);

        for (int i = 0; i < ChargingPadBlockEntity.SLOT_COUNT; i++) {
            addSlot(new ChargeSlot(container, i, 64 + i * 24, 84));
        }
        int invX = 28, invY = 132;
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new ToggleableSlot(inventory, col + row * 9 + 9, invX + col * 18, invY + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new ToggleableSlot(inventory, col, invX + col * 18, invY + 58));
        }
    }

    private final class ChargeSlot extends Slot {
        ChargeSlot(Container c, int i, int x, int y) { super(c, i, x, y); }
        @Override public boolean isActive() { return !settingsOpen; }
        @Override public boolean mayPlace(ItemStack stack) { return ChargingPadBlockEntity.needsCharging(stack); }
        @Override public int getMaxStackSize() { return 1; }
    }

    private final class ToggleableSlot extends Slot {
        ToggleableSlot(Inventory inv, int idx, int x, int y) { super(inv, idx, x, y); }
        @Override public boolean isActive() { return !settingsOpen; }
    }

    public void setSettings(boolean open) { this.settingsOpen = open; }
    public BlockPos position() { return position; }
    public int energy() { return energy; }
    public boolean chargingActive() { return chargingActive; }
    public MachinePortMode portMode(MachinePortMode.Side side) { return PortSides.unpack(portModes, side); }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public String customName() { return customName; }
    public int clientSyncVersion() { return clientSyncVersion; }
    public void setClientCustomName(String clean) { this.customName = CustomNames.sanitize(clean); }
    public SecurityMode securityMode() { return SecurityMode.byIndex(securitySlot.get()); }
    public boolean canManageSecurity() { return canManageSlot.get() != 0; }

    public void accept(ChargingPadPayload p) {
        this.energy = p.energy();
        this.chargingActive = p.chargingActive();
        this.portModes = p.portModes();
        this.redstoneMode = RedstoneMode.byIndex(p.redstoneMode());
        this.automationAllowed = p.automationAllowed();
        this.customName = p.customName();
        this.clientSyncVersion++;
    }

    public void renameFromClient(ServerPlayer sp, String nextName) {
        if (pad == null || sp.isSpectator() || !stillValid(sp)) return;
        if (pad.canManageSecurity(sp)) {
            pad.setCustomName(nextName);
        }
        sent = null;
        broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player actor, int id) {
        if (pad == null || actor.isSpectator() || !stillValid(actor)) return false;
        if (id >= 0 && id < 6) return pad.stepPortMode(MachinePortMode.Side.values()[id], true);
        if (id >= 6 && id < 12) return pad.stepPortMode(MachinePortMode.Side.values()[id - 6], false);
        return switch (id) {
            case CYCLE_SECURITY -> pad.cycleSecurityMode(actor, true);
            case CYCLE_SECURITY_BACK -> pad.cycleSecurityMode(actor, false);
            case CYCLE_REDSTONE -> pad.cycleRedstoneMode(true);
            case CYCLE_REDSTONE_BACK -> pad.cycleRedstoneMode(false);
            case TOGGLE_AUTOMATION -> pad.toggleAutomation();
            default -> false;
        };
    }

    @Override public ItemStack quickMoveStack(Player actor, int index) {
        if (pad == null || actor.isSpectator() || !stillValid(actor) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < ChargingPadBlockEntity.SLOT_COUNT) {
            if (!moveItemStackTo(stack, ChargingPadBlockEntity.SLOT_COUNT, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!ChargingPadBlockEntity.needsCharging(stack)) return ItemStack.EMPTY;
            if (!moveItemStackTo(stack, 0, ChargingPadBlockEntity.SLOT_COUNT, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    @Override public void broadcastChanges() {
        if (pad != null && player instanceof ServerPlayer sp) {
            if (!stillValid(sp)) {
                sp.closeContainer();
                return;
            }
            securitySlot.set(pad.securityMode().ordinal());
            canManageSlot.set(pad.canManageSecurity(sp) ? 1 : 0);
        }
        super.broadcastChanges();
        if (pad == null || !(player instanceof ServerPlayer sp) || !stillValid(sp)) return;
        var payload = new ChargingPadPayload(containerId, (int) pad.energyStored(), pad.chargingActive(),
                pad.packedPortModes(), pad.redstoneMode().ordinal(), pad.automationAllowed(), pad.customName());
        if (!payload.equals(sent)) {
            sent = payload;
            PacketDistributor.sendToPlayer(sp, payload);
        }
    }

    @Override public boolean stillValid(Player actor) { return pad != null && pad.stillValid(actor); }
}
