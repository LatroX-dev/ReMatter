package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode;
import dev.latrox.rematter.network.CellTransferPayload;
import dev.latrox.rematter.network.ChemicalTankPayload;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Configuration and container-dock menu for ReMatter Pressurized Tanks (all 4 tiers). */
@IPNIgnore
@IPNPlayerSideOnly
public final class ChemicalTankMenu extends AbstractContainerMenu {
    public static final int CYCLE_PORT_BASE = 0;
    public static final int CYCLE_PORT_BACK_BASE = 6;
    public static final int CYCLE_SECURITY = 12;
    public static final int CYCLE_SECURITY_BACK = 13;
    public static final int TAB_STORAGE = 14;
    public static final int TAB_OTHER = 15;
    public static final int TOGGLE_VOID_EXCESS = 16;

    public static final int DRAIN_SLOT_X = 56;
    public static final int FILL_SLOT_X = 164;
    public static final int TANK_SLOT_Y = 85;
    public static final int INV_X = 38;
    public static final int INV_Y = 134;
    public static final int HOTBAR_Y = 192;

    private final Player viewer;
    private final Container container;
    private final @Nullable ChemicalTankBlockEntity tank;
    private final BlockPos position;
    private final DataSlot securityMode = DataSlot.standalone();
    private final DataSlot canManageSecurity = DataSlot.standalone();
    private final DataSlot voidExcess = DataSlot.standalone();
    private PressurizedTankTier tier = PressurizedTankTier.BASIC;
    private TransferMode transferMode = TransferMode.BUFFER;
    private TankFilter filter = TankFilter.NONE;
    private @Nullable SubstanceKey storedSubstance;
    private String storedContentId = "";
    private long storedAmount;
    private boolean networkReady;
    private String customName = "";
    private int packedPortModes;
    private FluidResource displayFluid = FluidResource.EMPTY;
    private boolean initialSent;
    private boolean showingStorage = true;

    public ChemicalTankMenu(int id, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.CHEMICAL_TANK_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.container = new SimpleContainer(ChemicalTankBlockEntity.SLOT_COUNT);
        this.tank = null;
        this.position = buf.readBlockPos();
        this.tier = buf.readEnum(PressurizedTankTier.class);
        this.transferMode = buf.readEnum(TransferMode.class);
        this.filter = TankFilter.readBuf(buf);
        this.storedSubstance = buf.readBoolean() ? CellTransferPayload.readKey(buf) : null;
        this.storedContentId = buf.readUtf(ChemicalTankPayload.MAX_CONTENT_ID_LENGTH);
        this.storedAmount = Math.clamp(buf.readVarLong(), 0L, this.tier.capacity());
        this.networkReady = buf.readBoolean();
        if (buf.readableBytes() > 0) this.customName = CustomNames.sanitize(buf.readUtf(CustomNames.MAX_LENGTH));
        if (buf.readableBytes() > 0) this.packedPortModes = buf.readVarInt();
        if (buf.readableBytes() > 0) this.displayFluid = buf.readBoolean() ? FluidResource.STREAM_CODEC.decode(buf) : FluidResource.EMPTY;
        initSlotsAndData(playerInventory);
    }

    public ChemicalTankMenu(int id, Inventory playerInventory, ChemicalTankBlockEntity tank) {
        super(ModContent.CHEMICAL_TANK_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.container = tank;
        this.tank = tank;
        this.position = tank.getBlockPos();
        this.tier = tank.tier();
        this.transferMode = tank.transferMode();
        this.filter = tank.filter();
        this.storedSubstance = tank.storedSubstance();
        this.storedContentId = tank.storedDisplayContentId();
        this.storedAmount = tank.storedAmount();
        this.networkReady = tank.networkReady();
        this.customName = tank.customName();
        this.packedPortModes = tank.packedPortModes();
        this.displayFluid = tank.cachedDisplayFluid(tank.getLevel() != null ? tank.getLevel().registryAccess() : null);
        securityMode.set(tank.securityMode().ordinal());
        canManageSecurity.set(tank.canManageSecurity(viewer) ? 1 : 0);
        voidExcess.set(tank.voidExcess() ? 1 : 0);
        initSlotsAndData(playerInventory);
    }

    private void initSlotsAndData(Inventory playerInventory) {
        // Slot 0: Drain Container -> Tank (buckets, filled Pressurized Canisters, Fluid/Chemical containers)
        addSlot(new Slot(container, ChemicalTankBlockEntity.SLOT_DRAIN, DRAIN_SLOT_X, TANK_SLOT_Y) {
            @Override public boolean mayPlace(ItemStack stack) {
                return showingStorage && !locked() && ChemicalTankBlockEntity.isContainerItem(stack);
            }
            @Override public boolean mayPickup(Player player) {
                return showingStorage && (tank == null || (tank.canAccess(player) && !tank.locked()));
            }
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean isActive() { return showingStorage; }
        });
        // Slot 1: Fill Container <- Tank (empty buckets, Pressurized Canisters, Fluid/Chemical containers)
        addSlot(new Slot(container, ChemicalTankBlockEntity.SLOT_FILL, FILL_SLOT_X, TANK_SLOT_Y) {
            @Override public boolean mayPlace(ItemStack stack) {
                return showingStorage && !locked() && ChemicalTankBlockEntity.isContainerItem(stack);
            }
            @Override public boolean mayPickup(Player player) {
                return showingStorage && (tank == null || (tank.canAccess(player) && !tank.locked()));
            }
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean isActive() { return showingStorage; }
        });

        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 9; col++) {
                addSlot(new Slot(playerInventory, col + row * 9 + 9, INV_X + col * 18, INV_Y + row * 18));
            }
        }
        for (int col = 0; col < 9; col++) {
            addSlot(new Slot(playerInventory, col, INV_X + col * 18, HOTBAR_Y));
        }

        addDataSlot(securityMode);
        addDataSlot(canManageSecurity);
        addDataSlot(voidExcess);
    }

    public void setShowingStorage(boolean value) { showingStorage = value; }
    public BlockPos position() { return position; }
    public PressurizedTankTier tier() { return tank != null ? tank.tier() : tier; }
    public long capacity() { return tier().capacity(); }
    public TransferMode transferMode() { return transferMode; }
    public TankFilter filter() { return filter; }
    public @Nullable SubstanceKey storedSubstance() { return storedSubstance; }
    public String storedContentId() { return storedContentId; }
    public FluidResource displayFluid() {
        if (tank != null) {
            return tank.cachedDisplayFluid(tank.getLevel() != null ? tank.getLevel().registryAccess() : null);
        }
        return displayFluid;
    }
    public long storedAmount() { return storedAmount; }
    public boolean networkReady() { return networkReady; }
    public boolean locked() { return tank != null && tank.locked(); }
    public String customName() { return tank != null ? tank.customName() : customName; }
    public void setClientCustomName(String value) { customName = CustomNames.sanitize(value); }
    public SecurityMode securityMode() { return tank != null ? tank.securityMode() : SecurityMode.byIndex(securityMode.get()); }
    public boolean canManageSecurity() { return tank != null ? tank.canManageSecurity(viewer) : canManageSecurity.get() != 0; }
    public boolean voidExcess() { return tank != null ? tank.voidExcess() : voidExcess.get() != 0; }

    public MachinePortMode portMode(MachinePortMode.Side side) {
        if (side == MachinePortMode.Side.FRONT) return MachinePortMode.DISABLED;
        if (tank != null) return tank.portMode(side);
        MachinePortMode m = PortSides.unpack(packedPortModes, side);
        return ChemicalTankBlockEntity.TANK_PORT_MODES.contains(m) ? m : MachinePortMode.AUTOMATIC;
    }

    public void renameFromClient(ServerPlayer player, String nextName) {
        if (tank == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        tank.setCustomName(nextName);
        broadcastChanges();
    }

    public void configureFromClient(ServerPlayer player, ChemicalTankPayload.Configure payload) {
        if (tank == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        tank.configure(player, payload.transferMode(), payload.filter(), payload.clearContents());
        broadcastChanges();
    }

    public void acceptState(ChemicalTankPayload.State state) {
        this.tier = state.tier();
        this.transferMode = state.transferMode();
        this.filter = state.filter();
        this.storedSubstance = state.storedSubstance();
        this.storedContentId = state.contentId();
        this.storedAmount = state.storedAmount();
        this.networkReady = state.networkReady();
        this.customName = state.customName();
        this.packedPortModes = state.packedPortModes();
        this.displayFluid = state.displayFluid();
    }

    @Override public boolean clickMenuButton(Player player, int action) {
        if (tank == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return false;
        if (action == TAB_STORAGE || action == TAB_OTHER) {
            showingStorage = (action == TAB_STORAGE);
            return true;
        }
        if (action == TOGGLE_VOID_EXCESS) {
            boolean changed = tank.setVoidExcess(player, !tank.voidExcess());
            if (changed) broadcastChanges();
            return changed;
        }
        if (action == CYCLE_SECURITY || action == CYCLE_SECURITY_BACK) {
            boolean changed = tank.cycleSecurityMode(player, action == CYCLE_SECURITY);
            if (changed) broadcastChanges();
            return changed;
        }
        int sides = MachinePortMode.Side.values().length;
        if (action >= 0 && action < 2 * sides) {
            var side = MachinePortMode.Side.values()[action % sides];
            boolean changed = tank.cyclePortMode(player, side, action < sides);
            if (changed) broadcastChanges();
            return changed;
        }
        return false;
    }

    @Override public void broadcastChanges() {
        if (tank != null && !stillValid(viewer)) return;
        if (tank != null) {
            securityMode.set(tank.securityMode().ordinal());
            canManageSecurity.set(tank.canManageSecurity(viewer) ? 1 : 0);
            voidExcess.set(tank.voidExcess() ? 1 : 0);
        }
        super.broadcastChanges();
        if (tank == null || !(viewer instanceof ServerPlayer serverPlayer)) return;
        var curTier = tank.tier();
        var curMode = tank.transferMode();
        var curFilter = tank.filter();
        var curSub = tank.storedSubstance();
        String curContentId = tank.storedDisplayContentId();
        long curAmt = tank.storedAmount();
        boolean curReady = tank.networkReady();
        String curName = tank.customName();
        int curPorts = tank.packedPortModes();
        FluidResource curFluid = tank.cachedDisplayFluid(serverPlayer.level().registryAccess());
        if (!initialSent || tier != curTier || transferMode != curMode || !Objects.equals(filter, curFilter)
                || !Objects.equals(storedSubstance, curSub) || !storedContentId.equals(curContentId)
                || storedAmount != curAmt || networkReady != curReady || !customName.equals(curName)
                || packedPortModes != curPorts || !displayFluid.equals(curFluid)) {
            initialSent = true;
            tier = curTier;
            transferMode = curMode;
            filter = curFilter;
            storedSubstance = curSub;
            storedContentId = curContentId;
            storedAmount = curAmt;
            networkReady = curReady;
            customName = curName;
            packedPortModes = curPorts;
            displayFluid = curFluid;
            PacketDistributor.sendToPlayer(serverPlayer, new ChemicalTankPayload.State(
                    containerId, curTier, curMode, curFilter, curSub, curContentId, curAmt, curReady, curName, curPorts, curFluid));
        }
    }

    @Override public boolean stillValid(Player player) { return tank == null || tank.stillValid(player); }

    @Override public boolean canTakeItemForPickAll(ItemStack stack, Slot slot) {
        return (showingStorage || slot.container != container) && super.canTakeItemForPickAll(stack, slot);
    }

    @Override public boolean canDragTo(Slot slot) {
        return (showingStorage || slot.container != container) && super.canDragTo(slot);
    }

    @Override public void clicked(int slotId, int button, ContainerInput input, Player player) {
        if (!showingStorage && slotId >= 0 && slotId < ChemicalTankBlockEntity.SLOT_COUNT) return;
        super.clicked(slotId, button, input, player);
    }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (!showingStorage || index < 0 || index >= slots.size() || locked()
                || (tank != null && (!tank.canAccess(player) || !stillValid(player)))) {
            return ItemStack.EMPTY;
        }
        Slot slot = slots.get(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack before = stack.copy();
        int tankSlots = ChemicalTankBlockEntity.SLOT_COUNT;
        if (index < tankSlots) {
            if (!moveItemStackTo(stack, tankSlots, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            if (!ChemicalTankBlockEntity.isContainerItem(stack)) return ItemStack.EMPTY;
            // Strict directional routing: filled containers only into Drain slot (0), empty containers only into Fill slot (1).
            int targetSlot = ChemicalTankBlockEntity.hasContainerContents(stack)
                    ? ChemicalTankBlockEntity.SLOT_DRAIN
                    : ChemicalTankBlockEntity.SLOT_FILL;
            if (!moveItemStackTo(stack, targetSlot, targetSlot + 1, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return before;
    }
}
