package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.QuantumMenu;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jspecify.annotations.Nullable;

/** Shared device permissions are independent of permission to join a wireless network. */
public abstract class QuantumDeviceBlockEntity extends BlockEntity implements MenuProvider {
    private static final int SCHEMA = 1;
    private @Nullable UUID owner;
    private @Nullable UUID networkId;
    private String customName = "";
    private SecurityMode security = SecurityMode.PUBLIC;
    private RedstoneMode redstone = RedstoneMode.IGNORED;
    private @Nullable CompoundTag unsupported;
    private boolean registered;
    private @Nullable QuantumAnchor anchor;
    private boolean unloading;

    QuantumDeviceBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    public final @Nullable UUID owner() { return owner; }
    public final @Nullable UUID networkId() { return networkId; }
    public final String customName() { return customName; }
    public final SecurityMode securityMode() { return security; }
    public final RedstoneMode redstoneMode() { return redstone; }
    public final boolean locked() { return unsupported != null; }
    public final boolean live() {
        if (locked() || isRemoved() || !(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return false;
        var chunk = CablePowerAccess.loaded(server, worldPosition);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    public final boolean canUse(Player player) {
        return live() && player.level() == level && !player.isSpectator() && MachineAccess.allows(level, owner, security, player);
    }

    public final boolean canManageSecurity(Player player) { return canUse(player) && MachineAccess.canManage(owner, player); }
    public final boolean canRemove(Player player) { return canManageSecurity(player); }

    final void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (placer instanceof Player player && !(player instanceof FakePlayer)) {
            owner = player.getUUID();
            security = MachineAccess.placementDefault(level, player);
        }
        customName = CustomNames.fromStack(stack);
        refresh();
    }

    public final boolean interact(Player player) {
        if (!canUse(player) || player instanceof FakePlayer) return false;
        if (owner == null) {
            owner = player.getUUID();
            if (this instanceof QuantumConnectorBlockEntity link) {
                link.configurationChanged();
                link.refreshNetworkColor();
            }
            else if (this instanceof QuantumControllerBlockEntity hub) hub.claimLegacy(owner);
            if (hasAnchorUpgrade()) syncChunkAnchor();
            refresh();
        }
        return true;
    }

    void configurationChanged() {}

    public final void setCustomName(String value) {
        String next = CustomNames.sanitize(value);
        if (!customName.equals(next)) configurationChanged();
        customName = next;
        if (this instanceof QuantumConnectorBlockEntity link && registered) QuantumOfflineIndex.refresh(link, link.network(), null);
        setChanged();
    }

    public final void setSecurityMode(SecurityMode mode) {
        if (owner == null && mode != SecurityMode.PUBLIC) return;
        if (security != mode) configurationChanged();
        security = mode;
        refresh();
    }

    public final boolean setSecurityMode(Player player, SecurityMode mode) {
        if (!canManageSecurity(player) || !interact(player)) return false;
        setSecurityMode(mode);
        return true;
    }

    public final void setRedstoneMode(RedstoneMode mode) {
        if (mode == RedstoneMode.PULSE) return;
        if (redstone != mode) configurationChanged();
        redstone = mode;
        refresh();
    }

    boolean powered() { return level != null && level.hasNeighborSignal(worldPosition); }
    public final boolean redstonePaused() { return redstone != RedstoneMode.IGNORED && (level == null || !RedstoneBoundary.signalAreaLoaded(level, worldPosition) || !redstone.permits(powered(), false)); }

    final void refresh() {
        setChanged();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            ChunkRevisions.touchLoaded(server, worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 2);
        }
    }

    public final boolean canCreateNetwork(Player actor) {
        return level instanceof ServerLevel server && canManageSecurity(actor) && actor.getUUID().equals(owner)
                && QuantumNetworks.get(server).canCreate(actor.getUUID());
    }

    public final @Nullable QuantumNetwork createNetwork(Player actor, String label, int color, SecurityMode policy) {
        if (!(level instanceof ServerLevel server) || !canCreateNetwork(actor)
                || net.neoforged.neoforge.transfer.transaction.Transaction.getLifecycle()
                != net.neoforged.neoforge.transfer.transaction.Transaction.Lifecycle.NONE) return null;
        var registry = QuantumNetworks.get(server);
        var net = registry.create(actor.getUUID(), label, color, policy);
        if (net != null && (this instanceof QuantumConnectorBlockEntity || registry.network(networkId) == null)) bind(net.id());
        return net;
    }

    public abstract boolean online();

    final void bind(@Nullable UUID id) {
        detach();
        if (!java.util.Objects.equals(networkId, id)) {
            configurationChanged();
            if (this instanceof QuantumConnectorBlockEntity link) link.bindingChanged();
        }
        networkId = id;
        attach();
        refresh();
    }

    private void attach() {
        if (registered || locked() || isRemoved() || !(level instanceof ServerLevel server)) return;
        if (this instanceof QuantumControllerBlockEntity hub) {
            networkId = hub.attachNetworks(QuantumNetworks.get(server), networkId);
        }
        if (networkId != null) {
            QuantumNetworks.get(server).add(networkId, this);
            registered = true;
        }
        if (this instanceof QuantumConnectorBlockEntity link) link.refreshNetworkColor();
    }

    private void detach() {
        if (registered && level instanceof ServerLevel server && networkId != null) {
            QuantumNetworks.get(server).remove(networkId, this);
        }
        registered = false;
    }

    /** The upgrade is a menu-only inventory. It must not be exposed as an automation port. */
    public final Container anchorInventory() {
        if (anchor == null) anchor = new QuantumAnchor(this);
        return anchor;
    }

    public final boolean hasAnchorUpgrade() { return !locked() && anchor != null && anchor.installed(); }
    public final ChunkAnchorManager.Status anchorStatus() {
        return anchor == null ? ChunkAnchorManager.Status.IDLE : anchor.status();
    }

    public final Set<ChunkPos> anchorChunks() {
        var here = ChunkPos.containing(worldPosition);
        if (this instanceof QuantumConnectorBlockEntity link) {
            var target = ChunkPos.containing(link.target());
            if (!here.equals(target)) return Set.of(here, target);
        }
        return Set.of(here);
    }

    public final void syncChunkAnchor() {
        if (anchor != null && !unloading && live() && level instanceof ServerLevel server) anchor.sync(server);
    }

    final void inheritAnchor(ValueInput input) {
        if (!locked()) input.read("anchor", ItemStack.CODEC).filter(QuantumAnchor::valid)
                .ifPresent(stack -> anchorInventory().setItem(0, stack));
    }

    @Override public final void onLoad() {
        super.onLoad();
        unloading = false;
        attach();
        if (hasAnchorUpgrade() && level instanceof ServerLevel server) {
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }
    @Override public final void setRemoved() {
        // NeoForge calls onChunkUnloaded first on a chunk unload, but not on block removal.
        if (registered && this instanceof QuantumConnectorBlockEntity link) QuantumOfflineIndex.removed(link);
        if (!unloading && hasAnchorUpgrade() && level instanceof ServerLevel server) {
            ChunkAnchorManager.release(server, worldPosition);
        }
        detach();
        super.setRemoved();
    }
    @Override public final void onChunkUnloaded() {
        unloading = true;
        if (hasAnchorUpgrade() && level instanceof ServerLevel server) {
            ChunkAnchorManager.releaseOnUnload(server, worldPosition);
        }
        detach();
        super.onChunkUnloaded();
    }
    @Override public final Component getDisplayName() {
        return CustomNames.displayName(customName, this instanceof QuantumControllerBlockEntity ? "block.rematter.quantum_energy_controller" : "block.rematter.quantum_energy_connector");
    }
    @Override public final @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canUse(player) ? new QuantumMenu(id, inventory, this) : null;
    }

    abstract void saveDevice(ValueOutput output);
    abstract boolean loadDevice(CompoundTag raw);

    @Override protected final void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (unsupported != null) { output.store(unsupported.copy()); return; }
        if (this instanceof QuantumControllerBlockEntity hub && hub.savePending(output)) return;
        output.putInt("schema", this instanceof QuantumControllerBlockEntity ? QuantumControllerBlockEntity.SCHEMA : SCHEMA);
        if (owner != null) output.putString("owner", owner.toString());
        if (networkId != null) output.store("network_id", UUIDUtil.CODEC, networkId);
        output.putString("custom_name", customName);
        output.putString("security", security.getSerializedName());
        output.putString("redstone_mode", redstone.getSerializedName());
        if (anchor != null && anchor.installed()) output.store("anchor", ItemStack.CODEC, anchor.getItem(0));
        saveDevice(output);
    }

    @Override protected final void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        boolean wasLive = level instanceof ServerLevel && !isRemoved();
        if (wasLive && hasAnchorUpgrade()) ChunkAnchorManager.release((ServerLevel) level, worldPosition);
        if (anchor != null) anchor.restore(ItemStack.EMPTY);
        if (wasLive && this instanceof QuantumConnectorBlockEntity link) {
            link.syncFrame(null);
            link.bindingChanged();
            QuantumOfflineIndex.removed(link);
        }
        detach();
        var raw = BlockEntityRawData.read(input).tag();
        unsupported = raw;
        configurationChanged();
        int schema = raw.getIntOr("schema", raw.contains("schema") ? -1 : SCHEMA);
        if (schema != SCHEMA && !(this instanceof QuantumControllerBlockEntity && (schema == 2 || schema == QuantumControllerBlockEntity.SCHEMA))) return;
        try {
            owner = raw.contains("owner") ? UUID.fromString(raw.getStringOr("owner", "")) : null;
        } catch (IllegalArgumentException invalid) { return; }
        networkId = input.read("network_id", UUIDUtil.CODEC).orElse(null);
        if (raw.contains("network_id") && networkId == null) return;
        String policy = raw.getStringOr("security", raw.contains("security") ? "" : "public");
        String gate = raw.getStringOr("redstone_mode", raw.contains("redstone_mode") ? "" : "ignored");
        if (!SecurityMode.validName(policy) || !RedstoneMode.validSimpleName(gate)) return;
        security = SecurityMode.load(policy);
        if (owner == null && security != SecurityMode.PUBLIC) return;
        redstone = RedstoneMode.loadSimple(gate);
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        if (!loadDevice(raw)) return;
        if (raw.contains("anchor")) {
            var stack = input.read("anchor", ItemStack.CODEC).orElse(ItemStack.EMPTY);
            if (!QuantumAnchor.valid(stack)) return;
            if (anchor == null) anchor = new QuantumAnchor(this);
            anchor.restore(stack);
        }
        unsupported = null;
        if (wasLive) {
            attach();
            if (hasAnchorUpgrade()) syncChunkAnchor();
        }
    }
}
