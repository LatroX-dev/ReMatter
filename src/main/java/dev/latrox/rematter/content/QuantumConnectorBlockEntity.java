package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.model.data.ModelProperty;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import org.jspecify.annotations.Nullable;

public final class QuantumConnectorBlockEntity extends QuantumDeviceBlockEntity {
    public static final ModelProperty<Integer> NETWORK_COLOR = new ModelProperty<>();

    // A remote editor is valid only for this exact loaded configuration. Never save or broadcast this key to the world.
    private UUID remoteKey = UUID.randomUUID();
    private int limit;
    private int priority;
    // Derived only from an accessible network. Never restore an old color from a saved item or chunk.
    private int frameColor = -1;
    final QuantumFlow flow = new QuantumFlow();
    private long boundTick = Long.MIN_VALUE;
    private int spentBeforeBinding;

    public QuantumConnectorBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.QUANTUM_CONNECTOR_ENTITY.get(), pos, state);
    }

    public UUID remoteKey() { return remoteKey; }
    @Override void configurationChanged() { remoteKey = UUID.randomUUID(); }

    void bindingChanged() {
        if (level instanceof ServerLevel server) {
            boundTick = server.getServer().getTickCount();
            spentBeforeBinding = flow.rate(boundTick);
        }
    }

    public int networkColor() { return frameColor; }

    @Override public ModelData getModelData() { return ModelData.of(NETWORK_COLOR, frameColor); }

    void refreshNetworkColor() { updateBinding(network(), true); }

    void syncFrame(@Nullable QuantumNetwork hub) { updateBinding(hub, false); }

    private void updateBinding(@Nullable QuantumNetwork hub, boolean refresh) {
        int next = hub == null ? -1 : hub.networkColor();
        // Attachment can precede full chunk visibility. Record the first resolved binding too.
        if (refresh || frameColor != next && hub != null) QuantumOfflineIndex.refresh(this, hub, null);
        if (frameColor != next) {
            frameColor = next;
            if (level instanceof ServerLevel server && live()) {
                server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            }
        }
    }

    @Override public ClientboundBlockEntityDataPacket getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("frame_color", frameColor);
        return tag;
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int previous = frameColor;
        int value = input.getIntOr("frame_color", -1);
        frameColor = QuantumColor.valid(value) ? value : -1;
        if (previous != frameColor && level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    public Mode mode() { return getBlockState().getValue(QuantumConnectorBlock.MODE); }
    public int limit() { return limit; }
    public int priority() { return priority; }
    public void setMode(Mode next) {
        if (next != mode() && live() && level instanceof ServerLevel server) {
            if (server.setBlock(worldPosition, getBlockState().setValue(QuantumConnectorBlock.MODE, next), Block.UPDATE_ALL)) {
                configurationChanged();
                QuantumOfflineIndex.refresh(this, network(), null);
                refresh();
            }
        }
    }
    public void setPriority(int value) {
        int next = Math.clamp(value, -1000, 1000);
        if (next == priority) return;
        priority = next;
        if (level instanceof ServerLevel server) QuantumNetworks.get(server).priorityChanged(networkId());
        configurationChanged();
        setChanged();
    }
    public void setLimit(int value) {
        if (value < 0 || value == limit) return;
        limit = value;
        configurationChanged();
        setChanged();
    }
    public boolean selectNetwork(Player actor, @Nullable UUID id) {
        if (!canManageSecurity(actor) || !(level instanceof ServerLevel server)) return false;
        if (id != null) {
            var target = QuantumNetworks.get(server).network(id);
            if (target == null || !target.permits(actor.getUUID()) || !target.permits(owner())) return false;
        }
        bind(id);
        return true;
    }

    public @Nullable QuantumNetwork network() {
        if (!live() || !(level instanceof ServerLevel server)) return null;
        var net = QuantumNetworks.get(server).network(networkId());
        return net != null && net.permits(owner()) ? net : null;
    }
    @Override public boolean online() {
        var net = network();
        return net != null && !redstonePaused() && net.online();
    }

    Direction face() { return getBlockState().getValue(QuantumConnectorBlock.FACING); }
    BlockPos target() { return worldPosition.relative(face().getOpposite()); }

    /** Only the mounted face participates. Re-resolve permissions, capabilities and chunks every tick. */
    @Nullable EnergyHandler endpoint() {
        return redstonePaused() ? null : attachedHandler();
    }

    @Nullable EnergyHandler attachedHandler() {
        if (!(level instanceof ServerLevel server) || !live()) return null;
        var target = target();
        var chunk = CablePowerAccess.loaded(server, target);
        if (chunk == null) return null;
        var block = chunk.getBlockState(target).getBlock();
        if (block instanceof QuantumDeviceBlock) return null;
        if (!permitsTarget(server, target, block, owner(), securityMode())) return null;
        var device = chunk.getBlockEntity(target);
        if (device instanceof ChargingPadBlockEntity pad) return pad.energyHandlerForCable(face(), owner(), securityMode());
        if (device instanceof FluidPumpBlockEntity pump) return pump.energyHandlerForCable(face(), owner(), securityMode());
        return server.getCapability(Capabilities.Energy.BLOCK, target, face());
    }

    static boolean permitsTarget(ServerLevel server, BlockPos target, Block block, @Nullable UUID actor, SecurityMode policy) {
        if (CablePowerAccess.isReMatterEnergyEndpoint(block)) {
            return MachineAccess.canLinkCable(server, actor, policy,
                    CablePowerAccess.owner(server, target), CablePowerAccess.endpointMode(server, target));
        }
        if (CablePowerAccess.isReMatterConduitOrAuxiliary(block)) {
            var node = CablePowerAccess.readNodeSecurity(server, target);
            return node != null && MachineAccess.canLinkCable(server, actor, policy, node.owner(), node.mode());
        }
        return true;
    }

    // Only the new network's transfers are visible. Rebinding never resets the physical tick quota.
    int rate(long now) {
        if (now < boundTick) return 0;
        return flow.rate(now) - (now == boundTick ? spentBeforeBinding : 0);
    }
    int allowance(long now, boolean supply) { return flow.allowance(now, limit, supply); }

    @Override void saveDevice(ValueOutput output) {
        output.putInt("limit", limit);
        output.putInt("priority", priority);
    }
    @Override boolean loadDevice(CompoundTag raw) {
        limit = raw.getIntOr("limit", raw.contains("limit") ? -1 : 0);
        priority = raw.getIntOr("priority", 0);
        return limit >= 0 && priority >= -1000 && priority <= 1000;
    }
}
