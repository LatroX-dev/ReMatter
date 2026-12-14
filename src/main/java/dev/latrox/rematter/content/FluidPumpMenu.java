package dev.latrox.rematter.content;

import dev.latrox.rematter.network.FluidPumpPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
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

/** Menu for the Fluid Pump (status readout, Speed/Efficiency upgrades, 6-side port configuration, Security/Redstone). */
@IPNIgnore
@IPNPlayerSideOnly
public final class FluidPumpMenu extends AbstractContainerMenu {
    // 0..5 side forward, 6..11 side backward
    public static final int CYCLE_SECURITY = 12;
    public static final int CYCLE_SECURITY_BACK = 13;
    public static final int CYCLE_REDSTONE = 14;
    public static final int CYCLE_REDSTONE_BACK = 15;
    public static final int TOGGLE_AUTOMATION = 16;
    public static final int TOGGLE_REPLACE_DRAINED = 17;
    public static final int CLEAR_TANK = 18;
    public static final int TOGGLE_PAUSED = 19;

    public static final int TAB_MAIN = 0;
    public static final int TAB_UPGRADES = 1;
    public static final int TAB_SETTINGS = 2;

    private final @Nullable FluidPumpBlockEntity pump;
    private final Container container;
    private final Player player;
    private final BlockPos position;
    private int energy;
    private int fluidAmount;
    private String fluidId;
    private int portModes;
    private RedstoneMode redstoneMode;
    private boolean automationAllowed;
    private boolean replaceDrainedWithCobble;
    private boolean paused;
    private int intakeDepth;
    private String statusKey;
    private String customName;
    private int activeTab = TAB_MAIN;

    private final DataSlot securitySlot = DataSlot.standalone();
    private final DataSlot canManageSlot = DataSlot.standalone();
    private @Nullable FluidPumpPayload sent;
    private int clientSyncVersion;

    public FluidPumpMenu(int id, Inventory inventory, RegistryFriendlyByteBuf buf) {
        this(id, inventory, null, new SimpleContainer(FluidPumpBlockEntity.SLOT_COUNT),
                buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(256),
                buf.readVarInt(), RedstoneMode.byIndex(buf.readVarInt()), buf.readBoolean(),
                buf.readBoolean(), buf.readBoolean(), Math.clamp(buf.readVarInt(), 0, FluidPumpBlockEntity.MAX_INTAKE_DEPTH),
                buf.readUtf(64), buf.readUtf(CustomNames.MAX_LENGTH));
    }

    public FluidPumpMenu(int id, Inventory inventory, FluidPumpBlockEntity pump) {
        this(id, inventory, pump, pump, pump.getBlockPos(),
                (int) pump.energyStored(), (int) pump.storedFluidAmount(),
                pump.storedFluid().isEmpty() ? "" : String.valueOf(BuiltInRegistries.FLUID.getKey(pump.storedFluid().getFluid())),
                pump.packedPortModes(), pump.redstoneMode(), pump.automationAllowed(),
                pump.replaceDrainedWithCobble(), pump.paused(), pump.intakeDepth(),
                pump.statusKey(), pump.customName());
    }

    private FluidPumpMenu(int id, Inventory inventory, @Nullable FluidPumpBlockEntity pump, Container container,
                          BlockPos pos, int energy, int fluidAmount, String fluidId, int portModes,
                          RedstoneMode redstoneMode, boolean automationAllowed,
                          boolean replaceDrainedWithCobble, boolean paused, int intakeDepth,
                          String statusKey, String customName) {
        super(ModContent.FLUID_PUMP_MENU.get(), id);
        this.pump = pump;
        this.container = container;
        this.player = inventory.player;
        this.position = pos;
        this.energy = energy;
        this.fluidAmount = fluidAmount;
        this.fluidId = fluidId;
        this.portModes = portModes;
        this.redstoneMode = redstoneMode;
        this.automationAllowed = automationAllowed;
        this.replaceDrainedWithCobble = replaceDrainedWithCobble;
        this.paused = paused;
        this.intakeDepth = intakeDepth;
        this.statusKey = statusKey;
        this.customName = CustomNames.sanitize(customName);

        addDataSlot(securitySlot);
        addDataSlot(canManageSlot);

        // Classic ReMatter Upgrades tab slot coordinates (matching MachineMenu: (12, 22) & (12, 43))
        addSlot(new UpgradeSlot(container, FluidPumpBlockEntity.SLOT_SPEED, 12, 22, true));
        addSlot(new UpgradeSlot(container, FluidPumpBlockEntity.SLOT_EFFICIENCY, 12, 43, false));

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

    private final class UpgradeSlot extends Slot {
        private final boolean speed;
        UpgradeSlot(Container c, int idx, int x, int y, boolean speed) { super(c, idx, x, y); this.speed = speed; }
        @Override public boolean isActive() { return activeTab == TAB_UPGRADES; }
        @Override public boolean mayPlace(ItemStack stack) {
            return stack.is(speed ? ModContent.SPEED_UPGRADE.get() : ModContent.EFFICIENCY_UPGRADE.get());
        }
        @Override public int getMaxStackSize() { return MachineEnergyPolicy.MAX_UPGRADES; }
    }

    private final class ToggleableSlot extends Slot {
        ToggleableSlot(Inventory inv, int index, int x, int y) { super(inv, index, x, y); }
        @Override public boolean isActive() { return activeTab != TAB_SETTINGS; }
    }

    public void setActiveTab(int tab) { this.activeTab = tab; }
    public BlockPos position() { return position; }
    public int energy() { return energy; }
    public int fluidAmount() { return fluidAmount; }
    public String fluidId() { return fluidId; }
    public MachinePortMode portMode(MachinePortMode.Side side) { return PortSides.unpack(portModes, side); }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean replaceDrainedWithCobble() { return replaceDrainedWithCobble; }
    public boolean paused() { return paused; }
    public int intakeDepth() { return intakeDepth; }
    public String statusKey() { return statusKey; }
    public String customName() { return customName; }
    public int clientSyncVersion() { return clientSyncVersion; }
    public void setClientCustomName(String clean) { this.customName = CustomNames.sanitize(clean); }
    public SecurityMode securityMode() { return SecurityMode.byIndex(securitySlot.get()); }
    public boolean canManageSecurity() { return canManageSlot.get() != 0; }

    public int installedSpeedUpgrades() {
        ItemStack st = getSlot(FluidPumpBlockEntity.SLOT_SPEED).getItem();
        return st.is(ModContent.SPEED_UPGRADE.get()) ? Math.min(MachineEnergyPolicy.MAX_UPGRADES, st.getCount()) : 0;
    }

    public int installedEfficiencyUpgrades() {
        ItemStack st = getSlot(FluidPumpBlockEntity.SLOT_EFFICIENCY).getItem();
        return st.is(ModContent.EFFICIENCY_UPGRADE.get()) ? Math.min(MachineEnergyPolicy.MAX_UPGRADES, st.getCount()) : 0;
    }

    public int cycleTicks() {
        return switch (installedSpeedUpgrades()) {
            case 0 -> 20;
            case 1 -> 14;
            case 2 -> 10;
            case 3 -> 6;
            default -> 4;
        };
    }

    public int energyPerBucket() {
        int e = installedEfficiencyUpgrades();
        int s = installedSpeedUpgrades();
        double mult = (1.0 + s * 0.15) * Math.max(0.40, 1.0 - e * 0.15);
        return Math.max(80, (int) Math.round(FluidPumpBlockEntity.BASE_ENERGY_PER_BUCKET * mult));
    }

    public void accept(FluidPumpPayload p) {
        this.energy = p.energy();
        this.fluidAmount = p.fluidAmount();
        this.fluidId = p.fluidId();
        this.portModes = p.portModes();
        this.redstoneMode = RedstoneMode.byIndex(p.redstoneMode());
        this.automationAllowed = p.automationAllowed();
        this.replaceDrainedWithCobble = p.replaceDrainedWithCobble();
        this.paused = p.paused();
        this.intakeDepth = p.intakeDepth();
        this.statusKey = p.statusKey();
        this.customName = p.customName();
        this.clientSyncVersion++;
    }

    public void renameFromClient(ServerPlayer sp, String nextName) {
        if (pump == null || sp.isSpectator() || !stillValid(sp)) return;
        if (pump.canManageSecurity(sp)) {
            pump.setCustomName(nextName);
        }
        sent = null;
        broadcastChanges();
    }

    @Override public boolean clickMenuButton(Player actor, int id) {
        if (pump == null || actor.isSpectator() || !stillValid(actor)) return false;
        if (id >= 0 && id < 6) return pump.stepPortMode(MachinePortMode.Side.values()[id], true);
        if (id >= 6 && id < 12) return pump.stepPortMode(MachinePortMode.Side.values()[id - 6], false);
        return switch (id) {
            case CYCLE_SECURITY -> pump.cycleSecurityMode(actor, true);
            case CYCLE_SECURITY_BACK -> pump.cycleSecurityMode(actor, false);
            case CYCLE_REDSTONE -> pump.cycleRedstoneMode(true);
            case CYCLE_REDSTONE_BACK -> pump.cycleRedstoneMode(false);
            case TOGGLE_AUTOMATION -> pump.toggleAutomation();
            case TOGGLE_REPLACE_DRAINED -> pump.toggleReplaceDrainedWithCobble();
            case CLEAR_TANK -> pump.clearTank();
            case TOGGLE_PAUSED -> pump.togglePaused();
            default -> false;
        };
    }

    @Override public ItemStack quickMoveStack(Player actor, int index) {
        if (pump == null || actor.isSpectator() || !stillValid(actor) || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack copy = stack.copy();
        if (index < FluidPumpBlockEntity.SLOT_COUNT) {
            if (!moveItemStackTo(stack, FluidPumpBlockEntity.SLOT_COUNT, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (stack.is(ModContent.SPEED_UPGRADE.get())) {
                if (!moveItemStackTo(stack, 0, 1, false)) return ItemStack.EMPTY;
            } else if (stack.is(ModContent.EFFICIENCY_UPGRADE.get())) {
                if (!moveItemStackTo(stack, 1, 2, false)) return ItemStack.EMPTY;
            } else {
                return ItemStack.EMPTY;
            }
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return copy;
    }

    @Override public void broadcastChanges() {
        if (pump != null && player instanceof ServerPlayer sp) {
            if (!stillValid(sp)) {
                sp.closeContainer();
                return;
            }
            securitySlot.set(pump.securityMode().ordinal());
            canManageSlot.set(pump.canManageSecurity(sp) ? 1 : 0);
        }
        super.broadcastChanges();
        if (pump == null || !(player instanceof ServerPlayer sp) || !stillValid(sp)) return;
        Identifier fid = pump.storedFluid().isEmpty() ? null : BuiltInRegistries.FLUID.getKey(pump.storedFluid().getFluid());
        var payload = new FluidPumpPayload(
                containerId, (int) pump.energyStored(), (int) pump.storedFluidAmount(),
                fid == null ? "" : fid.toString(), pump.packedPortModes(),
                pump.redstoneMode().ordinal(), pump.automationAllowed(),
                pump.replaceDrainedWithCobble(), pump.paused(), pump.intakeDepth(),
                pump.statusKey(), pump.customName());
        if (!payload.equals(sent)) {
            sent = payload;
            PacketDistributor.sendToPlayer(sp, payload);
        }
    }

    @Override public boolean stillValid(Player actor) { return pump != null && pump.stillValid(actor); }
}
