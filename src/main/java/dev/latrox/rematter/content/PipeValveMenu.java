package dev.latrox.rematter.content;

import dev.latrox.rematter.content.PipeValveBlockEntity.DirectionMode;
import dev.latrox.rematter.content.PipeValveBlockEntity.GateMode;
import dev.latrox.rematter.network.PipeValvePayload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.anti_ad.mc.ipn.api.IPNIgnore;
import org.anti_ad.mc.ipn.api.IPNPlayerSideOnly;
import org.jspecify.annotations.Nullable;

/** Configuration menu for the inline Fluid & Gas Pipe Valve with live S2C telemetry sync. */
@IPNIgnore
@IPNPlayerSideOnly
public final class PipeValveMenu extends AbstractContainerMenu {
    public static final int CYCLE_SECURITY = 0;
    public static final int CYCLE_SECURITY_BACK = 1;
    public static final int REVERSE_DIRECTION = 2;

    private final Player viewer;
    private final @Nullable PipeValveBlockEntity valve;
    private final BlockPos position;
    private final DataSlot securityMode = DataSlot.standalone();
    private final DataSlot canManageSecurity = DataSlot.standalone();

    private GateMode gateMode;
    private DirectionMode directionMode;
    private Direction facing;
    private int rateLimit;
    private boolean filterWhitelist;
    private List<Identifier> filterIds;
    private boolean open;
    private boolean powered;
    private String customName = "";
    private boolean initialSent;

    public PipeValveMenu(int id, Inventory playerInventory, RegistryFriendlyByteBuf buf) {
        super(ModContent.PIPE_VALVE_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.valve = null;
        this.position = buf.readBlockPos();
        this.gateMode = GateMode.byIndex(buf.readVarInt());
        this.directionMode = DirectionMode.byIndex(buf.readVarInt());
        int fOrd = buf.readVarInt();
        Direction[] dirs = Direction.values();
        this.facing = fOrd >= 0 && fOrd < dirs.length ? dirs[fOrd] : Direction.NORTH;
        this.rateLimit = Math.clamp(buf.readVarInt(), 0, PipeValveBlockEntity.MAX_RATE_LIMIT);
        this.filterWhitelist = buf.readBoolean();
        int count = Math.clamp(buf.readVarInt(), 0, PipeValveBlockEntity.MAX_FILTER_ENTRIES);
        var loaded = new ArrayList<Identifier>(count);
        for (int i = 0; i < count; i++) {
            String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
            Identifier parsed = Identifier.tryParse(raw);
            if (parsed != null) loaded.add(parsed);
        }
        this.filterIds = PipeValveBlockEntity.sanitizeFilter(loaded);
        this.open = buf.readBoolean();
        this.powered = buf.readBoolean();
        if (buf.readableBytes() > 0) this.customName = CustomNames.sanitize(buf.readUtf(CustomNames.MAX_LENGTH));
        addDataSlot(securityMode);
        addDataSlot(canManageSecurity);
    }

    public PipeValveMenu(int id, Inventory playerInventory, PipeValveBlockEntity valve) {
        super(ModContent.PIPE_VALVE_MENU.get(), id);
        this.viewer = playerInventory.player;
        this.valve = valve;
        this.position = valve.getBlockPos();
        this.gateMode = valve.gateMode();
        this.directionMode = valve.directionMode();
        this.facing = valve.outputSide();
        this.rateLimit = valve.rateLimit();
        this.filterWhitelist = valve.filterWhitelist();
        this.filterIds = valve.filterIds();
        this.open = valve.isOpen();
        this.powered = valve.redstonePowered();
        this.customName = valve.customName();
        securityMode.set(valve.securityMode().ordinal());
        addDataSlot(securityMode);
        canManageSecurity.set(valve.canManageSecurity(viewer) ? 1 : 0);
        addDataSlot(canManageSecurity);
    }

    public BlockPos position() { return position; }
    public GateMode gateMode() { return gateMode; }
    public DirectionMode directionMode() { return directionMode; }
    public Direction facing() { return valve != null ? valve.outputSide() : facing; }
    public int rateLimit() { return rateLimit; }
    public boolean filterWhitelist() { return filterWhitelist; }
    public List<Identifier> filterIds() { return filterIds; }
    public boolean isOpen() { return open; }
    public boolean redstonePowered() { return powered; }
    public String customName() { return valve != null ? valve.customName() : customName; }
    public SecurityMode securityMode() { return valve != null ? valve.securityMode() : SecurityMode.byIndex(securityMode.get()); }
    public boolean canManageSecurity() { return valve != null ? valve.canManageSecurity(viewer) : canManageSecurity.get() != 0; }

    @Override
    public boolean clickMenuButton(Player player, int action) {
        if (valve == null || player.containerMenu != this || player.isSpectator() || !stillValid(player)) return false;
        boolean changed;
        if (action == CYCLE_SECURITY || action == CYCLE_SECURITY_BACK) {
            changed = valve.cycleSecurityMode(player, action == CYCLE_SECURITY);
        } else if (action == REVERSE_DIRECTION) {
            changed = valve.reverseDirection(player);
        } else {
            return false;
        }
        if (changed) broadcastChanges();
        return changed;
    }

    public void acceptState(PipeValvePayload.State state) {
        this.gateMode = state.gateMode();
        this.directionMode = state.directionMode();
        this.facing = state.facing();
        this.rateLimit = state.rateLimit();
        this.filterWhitelist = state.filterWhitelist();
        this.filterIds = state.filterIds();
        this.open = state.open();
        this.powered = state.powered();
        this.customName = state.customName();
    }

    public void configureFromClient(Player player, PipeValvePayload.Configure payload) {
        if (valve == null || player.containerMenu != this || player.isSpectator() || !stillValid(player) || valve.locked()) return;
        valve.configure(payload.gateMode(), payload.directionMode(), payload.rateLimit(),
                payload.filterWhitelist(), payload.filterIds(), payload.customName());
        broadcastChanges();
    }

    @Override
    public void broadcastChanges() {
        if (valve != null && !stillValid(viewer)) return;
        if (valve != null) {
            securityMode.set(valve.securityMode().ordinal());
            canManageSecurity.set(valve.canManageSecurity(viewer) ? 1 : 0);
        }
        super.broadcastChanges();
        if (valve == null || !(viewer instanceof ServerPlayer serverPlayer)) return;
        var g = valve.gateMode();
        var d = valve.directionMode();
        var f = valve.outputSide();
        int r = valve.rateLimit();
        boolean wl = valve.filterWhitelist();
        var ids = valve.filterIds();
        boolean o = valve.isOpen();
        boolean p = valve.redstonePowered();
        String n = valve.customName();
        if (!initialSent || gateMode != g || directionMode != d || facing != f || rateLimit != r
                || filterWhitelist != wl || !filterIds.equals(ids) || open != o || powered != p
                || !customName.equals(n)) {
            initialSent = true;
            gateMode = g;
            directionMode = d;
            facing = f;
            rateLimit = r;
            filterWhitelist = wl;
            filterIds = ids;
            open = o;
            powered = p;
            customName = n;
            PacketDistributor.sendToPlayer(serverPlayer,
                    new PipeValvePayload.State(containerId, g, d, f, r, wl, ids, o, p, n));
        }
    }

    @Override public boolean stillValid(Player player) { return valve == null || valve.stillValid(player); }
    @Override public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
}
