package dev.latrox.rematter.energy;

import dev.latrox.rematter.content.*;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumDevices;
import dev.latrox.rematter.network.QuantumEdit;
import dev.latrox.rematter.network.QuantumFeedback;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Action;
import dev.latrox.rematter.network.QuantumPayload.Options;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Console with an optional anchor upgrade, bound to one live device and one viewer for the entire menu lifetime. */
@IPNIgnore
@IPNPlayerSideOnly
public final class QuantumMenu extends AbstractContainerMenu {
    private final Player viewer;
    private final QuantumAnchorSlots anchor;
    private final BlockPos position;
    private final boolean controller;
    private final @Nullable QuantumDeviceBlockEntity device;
    private final @Nullable QuantumConsole console;
    private @Nullable QuantumPayload state;
    private @Nullable Options choices;
    private QuantumDevices.@Nullable Page devices;
    private @Nullable QuantumFeedback feedback;
    private int syncVersion;
    private long nextUpdate;
    private boolean browsing;
    private int networkOffset;

    public QuantumMenu(int id, Inventory inventory, RegistryFriendlyByteBuf data) {
        this(id, inventory, data.readBlockPos(), data.readBoolean(), null);
    }

    public QuantumMenu(int id, Inventory inventory, QuantumDeviceBlockEntity device) {
        this(id, inventory, device.getBlockPos(), device instanceof QuantumControllerBlockEntity, device);
    }

    private QuantumMenu(int id, Inventory inventory, BlockPos position, boolean controller,
                        @Nullable QuantumDeviceBlockEntity device) {
        super(ModContent.QUANTUM_MENU.get(), id);
        viewer = inventory.player;
        this.position = position.immutable();
        this.controller = controller;
        this.device = device;
        this.console = device instanceof QuantumControllerBlockEntity hub ? new QuantumConsole(hub) : null;
        anchor = new QuantumAnchorSlots(this, device, inventory, this::addSlot, this::addDataSlot);
    }

    public BlockPos position() { return position; }
    public boolean controller() { return controller; }
    public @Nullable QuantumPayload state() { return state; }
    public QuantumDevices.@Nullable Page devices() { return devices; }
    public int syncVersion() { return syncVersion; }
    public boolean manager() { return state != null && state.manager(); }
    public String customName() { return state == null ? "" : state.customName(); }
    public SecurityMode securityMode() { return state == null ? SecurityMode.PRIVATE : state.security(); }
    public RedstoneMode redstoneMode() { return state == null ? RedstoneMode.IGNORED : state.redstone(); }

    public int networkOffset() { return choices == null || !manager() ? 0 : choices.offset(); }
    public int networkTotal() { return choices == null || !manager() ? 0 : choices.total(); }
    public boolean loadingNetworks() { return choices == null; }
    public List<Network> networks() { return choices == null || !manager() ? List.of() : choices.networks(); }

    public void accept(QuantumPayload update) {
        if (device != null || containerId != update.containerId() || controller != update.controller()
                || !position.equals(update.position())) return;
        if (devices != null && (manager() != update.manager() || update.network() == null
                || !devices.query().network().equals(update.network().id()))) devices = null;
        state = update;
        if (!manager()) choices = null;
        ++syncVersion;
    }

    public void accept(QuantumFeedback update) {
        if (device == null && controller && containerId == update.containerId()
                && position.equals(update.position())) feedback = update;
    }

    public @Nullable QuantumFeedback takeFeedback() {
        var current = feedback;
        feedback = null;
        return current;
    }

    public void accept(QuantumDevices.Page page) {
        var query = page.query();
        if (device == null && controller && state != null && state.network() != null
                && query.containerId() == containerId && query.position().equals(position)
                && query.network().equals(state.network().id())) {
            devices = page;
            ++syncVersion;
        }
    }

    public void accept(Options update) {
        if (device == null && !controller && manager() && containerId == update.containerId()
                && position.equals(update.position())) choices = update;
    }

    public void setAnchorTab(boolean visible) { anchor.visible = visible; }
    public boolean isControllerOwner() { return controller && anchor.ownsDevice(); }
    public boolean canManageAnchor() { return anchor.ownsDevice(); }
    public boolean anchorActive() { return anchor.active.get() != 0; }
    public int ownerTotalChunks() { return anchor.total.get(); }
    public int maxChunks() { return anchor.maximum.get(); }
    public int anchorChunks() { return anchor.required.get(); }
    public void sendChunkMap(ServerPlayer player) { anchor.sendMap(player); }

    @Override public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size() || !anchor.allowed(player)) return ItemStack.EMPTY;
        var slot = slots.get(index);
        if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var copy = stack.copy();
        if (index == 0) {
            if (!moveItemStackTo(stack, 1, slots.size(), true)) return ItemStack.EMPTY;
        } else if (slots.getFirst().hasItem() || !slots.getFirst().mayPlace(stack)
                || !moveItemStackTo(stack, 0, 1, false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        slot.onTake(player, stack);
        return copy;
    }

    @Override public boolean stillValid(Player player) {
        return player == viewer && !player.isSpectator() && (device == null || (!device.isRemoved()
                && device.getLevel() instanceof ServerLevel server && server == player.level()
                && LoadedChunks.contains(server, position) && server.mayInteract(player, position)
                && Container.stillValidBlockEntity(device, player) && device.canUse(player)));
    }

    private boolean matches(ServerPlayer player, int id, BlockPos pos) {
        return device != null && player.containerMenu == this && containerId == id
                && position.equals(pos) && stillValid(player);
    }

    public void apply(ServerPlayer player, QuantumDevices request) {
        if (matches(player, request.containerId(), request.position()) && console != null && state != null
                && console.browse(player, state, request)) {
            devices = null;
            nextUpdate = 0;
        }
    }

    public void apply(ServerPlayer player, QuantumBatch batch) {
        if (!matches(player, batch.containerId(), batch.position()) || console == null || state == null) return;
        boolean saved = console.edit(player, state, batch);
        PacketDistributor.sendToPlayer(player, new QuantumFeedback(containerId, position, !saved, batch.keys().size()));
        nextUpdate = 0;
    }

    public void apply(ServerPlayer player, QuantumEdit edit) {
        if (!matches(player, edit.containerId(), edit.position()) || console == null || state == null) return;
        boolean saved = console.edit(player, state, edit);
        PacketDistributor.sendToPlayer(player, new QuantumFeedback(containerId, position, !saved, 0));
        nextUpdate = 0;
    }

    public void apply(ServerPlayer player, Action action) {
        if (!matches(player, action.containerId(), action.position()) || device == null) return;
        int value = action.value();
        if (console != null && switch (action.operation()) {
            case SECURITY, REDSTONE, RENAME -> false;
            default -> true;
        }) {
            if (state == null || !console.apply(player, state, action)) {
                player.sendOverlayMessage(Component.translatable("screen.rematter.quantum.error_network"));
            }
            nextUpdate = 0;
            return;
        }
        if (!device.canManageSecurity(player)) return;
        switch (action.operation()) {
            case SECURITY -> device.setSecurityMode(value > 0 ? device.securityMode().next() : device.securityMode().previous());
            case REDSTONE -> device.setRedstoneMode(device.redstoneMode().stepSimple(value > 0));
            case RENAME -> device.setCustomName(action.name());
            case CREATE -> {
                if (state == null || !state.host().canCreate() || device.createNetwork(player, action.name(),
                        value, SecurityMode.values()[action.option()]) == null) {
                    player.sendOverlayMessage(Component.translatable("screen.rematter.quantum.error_network"));
                }
            }
            case BROWSE, NETWORK_WINDOW, SELECT, MODE, LIMIT, PRIORITY -> {
                if (!(device instanceof QuantumConnectorBlockEntity connector)) return;
                switch (action.operation()) {
                    case BROWSE -> {
                        browsing = value != 0;
                        networkOffset = 0;
                        if (!browsing) choices = null;
                    }
                    case NETWORK_WINDOW -> {
                        if (!browsing || value % QuantumPayload.MAX_NETWORKS != 0 || value >= networkTotal()) return;
                        networkOffset = value;
                        choices = null;
                    }
                    case SELECT -> {
                        if (!browsing || action.network() != null && networks().stream()
                                .noneMatch(n -> n.id().equals(action.network()))) return;
                        // Recheck live eligibility even if a network was visible in the last snapshot.
                        connector.selectNetwork(player, action.network());
                    }
                    case MODE -> connector.setMode(Mode.values()[value]);
                    case LIMIT -> connector.setLimit(value);
                    case PRIORITY -> connector.setPriority(Math.clamp(connector.priority() + value,
                            -QuantumPayload.MAX_PRIORITY, QuantumPayload.MAX_PRIORITY));
                    default -> throw new IllegalStateException();
                }
            }
        }
        // Coalesce rapid clicks into the next menu broadcast.
        nextUpdate = 0;
    }

    @Override public void broadcastChanges() {
        anchor.update();
        super.broadcastChanges();
        if (device == null || !(viewer instanceof ServerPlayer player) || player.containerMenu != this || !stillValid(viewer)) return;
        long time = player.level().getGameTime();
        if (time < nextUpdate) return;
        nextUpdate = time + 4;
        boolean canEdit = device.canManageSecurity(player);
        var snapshot = console != null ? console.snapshot(player, canEdit) : null;
        var status = snapshot != null ? snapshot.status() : QuantumTelemetry.read(device, player);
        var host = snapshot != null ? snapshot.host() : QuantumPayload.Host.connector(device.canCreateNetwork(player));
        var hub = device instanceof QuantumControllerBlockEntity c ? c : null;
        var connector = device instanceof QuantumConnectorBlockEntity c ? c : null;
        boolean viewingSource = isControllerOwner() && status.network() != null
                && status.network().id().equals(host.chargingSource());
        var links = status.links().stream().limit(QuantumPayload.MAX_LINKS)
                .map(QuantumPayload.Link::from).toList();
        var update = new QuantumPayload(containerId, position, controller, canEdit, device.customName(),
                device.securityMode(), device.redstoneMode(), device.redstonePaused(),
                snapshot == null ? device.online() : snapshot.online(),
                device.networkId() != null, status.network(),
                hub != null && viewingSource ? hub.chargingMask() : 0, connector == null ? Mode.INPUT : connector.mode(),
                connector == null ? 0 : connector.limit(), connector == null ? 0 : connector.priority(),
                status.connections(), status.input(), status.output(), status.charging(), status.stored(), status.capacity(),
                BuiltInRegistries.ITEM.getKey(viewingSource ? status.chargingItem().getItem() : Items.AIR),
                viewingSource ? status.itemEnergy() : 0, viewingSource ? status.itemCapacity() : 0, links, host);
        if (canEdit != manager()) devices = null;
        if (!update.equals(state)) {
            state = update;
            PacketDistributor.sendToPlayer(player, update);
        }
        if (snapshot != null && !java.util.Objects.equals(snapshot.devices(), devices)) {
            devices = snapshot.devices();
            if (devices != null) PacketDistributor.sendToPlayer(player, devices);
        }
        if (!canEdit || !browsing || controller) {
            choices = null;
            return;
        }
        var networks = QuantumTelemetry.networks(player);
        if (networkOffset >= networks.size()) networkOffset = 0;
        int end = networkOffset + Math.min(networks.size() - networkOffset, QuantumPayload.MAX_NETWORKS);
        var options = new Options(containerId, position, networks.subList(networkOffset, end), networkOffset, networks.size());
        if (!options.equals(choices)) {
            choices = options;
            PacketDistributor.sendToPlayer(player, options);
        }
    }
}
