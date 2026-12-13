package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.CellTransferPayload;
import dev.latrox.rematter.network.MatterLevelEmitterPayload;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Configuration menu for Matter Level Emitter with live S2C stock/signal sync. */
@IPNIgnore
@IPNPlayerSideOnly
public final class MatterLevelEmitterMenu extends AbstractContainerMenu {
    public static final int CYCLE_SECURITY = 0;
    public static final int CYCLE_SECURITY_BACK = 1;
    private final Player viewer;
    private final @Nullable MatterLevelEmitterBlockEntity emitter;
    private final BlockPos position;
    private final net.minecraft.world.inventory.DataSlot securityMode = net.minecraft.world.inventory.DataSlot.standalone();
    private final net.minecraft.world.inventory.DataSlot canManageSecurity = net.minecraft.world.inventory.DataSlot.standalone();
    private MatterLevelEmitterBlockEntity.SensorMode sensorMode = MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE;
    private @Nullable SubstanceKey target;
    private @Nullable Identifier resourceFilter;
    private long threshold;
    private boolean emitWhenBelow;
    private boolean hysteresisEnabled;
    private long resetThreshold;
    private long observedStock;
    private boolean networkReady;
    private boolean emitting;
    private String customName = "";
    private boolean initialSent;

    public MatterLevelEmitterMenu(int id, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.MATTER_LEVEL_EMITTER_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.emitter = null;
        this.position = buf.readBlockPos();
        this.sensorMode = buf.readEnum(MatterLevelEmitterBlockEntity.SensorMode.class);
        this.target = buf.readBoolean() ? CellTransferPayload.readKey(buf) : null;
        long max = sensorMode.maxThreshold();
        this.threshold = Math.clamp(buf.readVarLong(), 0L, max);
        this.emitWhenBelow = buf.readBoolean();
        this.hysteresisEnabled = buf.readBoolean();
        this.resetThreshold = Math.clamp(buf.readVarLong(), 0L, max);
        this.observedStock = Math.max(0L, buf.readVarLong());
        this.networkReady = buf.readBoolean();
        this.emitting = buf.readBoolean();
        if (buf.readableBytes() > 0) this.customName = CustomNames.sanitize(buf.readUtf(CustomNames.MAX_LENGTH));
        if (buf.readableBytes() > 0 && buf.readBoolean()) {
            this.resourceFilter = Identifier.tryParse(buf.readUtf(CellPartitionData.MAX_ID_LENGTH));
        }
        addDataSlot(securityMode);
        addDataSlot(canManageSecurity);
    }

    public MatterLevelEmitterMenu(int id, Inventory playerInventory, MatterLevelEmitterBlockEntity emitter) {
        super(ModContent.MATTER_LEVEL_EMITTER_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.emitter = emitter;
        this.position = emitter.getBlockPos();
        this.sensorMode = emitter.sensorMode();
        this.target = emitter.target();
        this.resourceFilter = emitter.resourceFilter();
        this.threshold = emitter.threshold();
        this.emitWhenBelow = emitter.emitWhenBelow();
        this.hysteresisEnabled = emitter.hysteresisEnabled();
        this.resetThreshold = emitter.resetThreshold();
        this.observedStock = emitter.observedStock();
        this.networkReady = emitter.networkReady();
        this.emitting = emitter.emitting();
        this.customName = emitter.customName();
        securityMode.set(emitter.securityMode().ordinal());
        addDataSlot(securityMode);
        canManageSecurity.set(emitter.canManageSecurity(viewer) ? 1 : 0);
        addDataSlot(canManageSecurity);
    }

    public BlockPos position() { return position; }
    public String customName() { return emitter != null ? emitter.customName() : customName; }
    public void setClientCustomName(String value) { customName = CustomNames.sanitize(value); }
    public void renameFromClient(ServerPlayer player, String nextName) {
        if (emitter == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        emitter.setCustomName(nextName);
        broadcastChanges();
    }
    public MatterLevelEmitterBlockEntity.SensorMode sensorMode() { return sensorMode; }
    public @Nullable SubstanceKey target() { return target; }
    public @Nullable Identifier resourceFilter() { return resourceFilter; }
    public long threshold() { return threshold; }
    public boolean emitWhenBelow() { return emitWhenBelow; }
    public boolean hysteresisEnabled() { return hysteresisEnabled; }
    public long resetThreshold() { return resetThreshold; }
    public long observedStock() { return observedStock; }
    public boolean networkReady() { return networkReady; }
    public boolean emitting() { return emitting; }
    public SecurityMode securityMode() { return emitter != null ? emitter.securityMode() : SecurityMode.byIndex(securityMode.get()); }
    public boolean canManageSecurity() { return emitter != null ? emitter.canManageSecurity(viewer) : canManageSecurity.get() != 0; }

    @Override
    public boolean clickMenuButton(Player player, int action) {
        if (emitter == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return false;
        if (action != CYCLE_SECURITY && action != CYCLE_SECURITY_BACK) return false;
        boolean changed = emitter.cycleSecurityMode(player, action == CYCLE_SECURITY);
        if (changed) broadcastChanges();
        return changed;
    }

    public void acceptState(MatterLevelEmitterPayload.State state) {
        this.sensorMode = state.sensorMode();
        this.target = state.target();
        this.resourceFilter = state.resourceFilter();
        this.threshold = state.threshold();
        this.emitWhenBelow = state.emitWhenBelow();
        this.hysteresisEnabled = state.hysteresisEnabled();
        this.resetThreshold = state.resetThreshold();
        this.observedStock = state.observedStock();
        this.networkReady = state.networkReady();
        this.emitting = state.emitting();
        this.customName = state.customName();
    }

    public void configureFromClient(ServerPlayer player, MatterLevelEmitterPayload.Configure payload) {
        if (emitter == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return;
        emitter.configure(payload.sensorMode(), payload.target(), payload.threshold(),
                payload.emitWhenBelow(), payload.hysteresisEnabled(), payload.resetThreshold(),
                payload.resourceFilter());
        broadcastChanges();
    }

    @Override
    public void broadcastChanges() {
        if (emitter != null && !stillValid(viewer)) return;
        if (emitter != null) {
            securityMode.set(emitter.securityMode().ordinal());
            canManageSecurity.set(emitter.canManageSecurity(viewer) ? 1 : 0);
        }
        super.broadcastChanges();
        if (emitter == null || !(viewer instanceof ServerPlayer serverPlayer)) return;
        var curMode = emitter.sensorMode();
        var curTarget = emitter.target();
        var curFilter = emitter.resourceFilter();
        long curThreshold = emitter.threshold();
        boolean curBelow = emitter.emitWhenBelow();
        boolean curHyst = emitter.hysteresisEnabled();
        long curReset = emitter.resetThreshold();
        long curStock = emitter.observedStock();
        boolean curReady = emitter.networkReady();
        boolean curEmitting = emitter.emitting();
        String curName = emitter.customName();
        if (!initialSent || sensorMode != curMode || !Objects.equals(target, curTarget) || !Objects.equals(resourceFilter, curFilter)
                || threshold != curThreshold || emitWhenBelow != curBelow || hysteresisEnabled != curHyst || resetThreshold != curReset
                || observedStock != curStock || networkReady != curReady || emitting != curEmitting
                || !customName.equals(curName)) {
            initialSent = true;
            sensorMode = curMode;
            target = curTarget;
            resourceFilter = curFilter;
            threshold = curThreshold;
            emitWhenBelow = curBelow;
            hysteresisEnabled = curHyst;
            resetThreshold = curReset;
            observedStock = curStock;
            networkReady = curReady;
            emitting = curEmitting;
            customName = curName;
            PacketDistributor.sendToPlayer(serverPlayer, new MatterLevelEmitterPayload.State(
                    containerId, curMode, curTarget, curThreshold, curBelow, curHyst, curReset,
                    curStock, curReady, curEmitting, curName, curFilter));
        }
    }

    @Override
    public boolean stillValid(Player player) {
        return emitter == null || emitter.stillValid(player);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
