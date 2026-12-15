package dev.latrox.rematter.content;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.WorldlyContainer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * 1x1 FE-powered hydraulic Fluid Pump with reciprocating piston animation and synced hydraulic sound (workshop-v17).
 * Automatically extends a vertical intake shaft up to 64 blocks down through air and flowing fluid in its loaded chunk:
 * infinite 2x2 water sources (verified as 4 loaded LiquidBlock water sources) stay intact without removing blocks,
 * while finite pools (lava, oil, modded fluids, single water) are scanned incrementally in bounded chunk-safe waves
 * (radius 32, depth 64 below anchor, strictly <= 512 fluid node expansions per server tick) using a two-phase
 * bore-preserving BFS spanning tree (preserving any connected sub-basins before sealing bridges and draining farthest
 * BFS hop / highest-Y / outer-rim first) with explicit owner BreakBlockEvent/EntityPlaceEvent/mayInteract authorization,
 * deferred neighbor physics until commit, and toggleable Cobblestone/Air drain replacement (keeping the 1x1 vertical
 * bore open while matching fluid remains below).
 * Supports Speed & Efficiency upgrades (GUI-only, blocked from hoppers), 3 connectable sides (left, right and back),
 * Redstone gating across both pumping and fluid extraction, ReMatter Security, and unknown-schema raw preservation.
 */
public final class FluidPumpBlockEntity extends BlockEntity implements MenuProvider, WorldlyContainer {
    public static final int SCHEMA = 1;
    public static final int ENERGY_CAPACITY = 64_000;
    public static final int MAX_ENERGY_INPUT = 4_000;
    public static final int TANK_CAPACITY = 16_000;
    public static final int BUCKET_AMOUNT = 1_000;
    public static final int PUSH_RATE_PER_TICK = 4_000;
    public static final int BASE_INTERVAL_TICKS = 20;
    public static final int BASE_ENERGY_PER_BUCKET = 400;
    public static final int MAX_INTAKE_DEPTH = 64;
    public static final int MAX_SCAN_RADIUS = 32;
    public static final int MAX_SCAN_DEPTH = 64;
    public static final int SCAN_BUDGET_PER_TICK = 512;
    static final int TARGET_BUDGET_PER_TICK = 16;
    static final int PATH_SEGMENT_LENGTH = 512;
    public static final int SLOT_SPEED = 0;
    public static final int SLOT_EFFICIENCY = 1;
    public static final int SLOT_COUNT = 2;
    private static final int[] NO_AUTOMATION_SLOTS = new int[0];

    public static final List<MachinePortMode> ALLOWED_PORT_MODES = PortSides.FLUID_PUMP_PORT_MODES;

    private static final int DEFAULT_PORT_MODES = PortSides.pack(
            side -> (side == MachinePortMode.Side.BOTTOM || side == MachinePortMode.Side.FRONT || side == MachinePortMode.Side.TOP)
                    ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);

    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "port_modes",
            "redstone_mode", "automation", "replace_drained", "paused", "energy", "tank", "Items");

    public static int sanitizePortModes(int raw) {
        return PortSides.sanitizeFluidPumpPorts(raw);
    }

    private final SimpleEnergyHandler energy = new SimpleEnergyHandler(ENERGY_CAPACITY, MAX_ENERGY_INPUT, ENERGY_CAPACITY) {
        @Override protected void onEnergyChanged(int previous) { markChunkDirtyOnly(); }
    };

    private final FluidStacksResourceHandler tank = new FluidStacksResourceHandler(1, TANK_CAPACITY) {
        @Override protected void onContentsChanged(int index, net.neoforged.neoforge.fluids.FluidStack previous) {
            markChunkDirtyOnly();
            updateComparator();
        }
    };

    private final NonNullList<ItemStack> upgrades = NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private int portModes = DEFAULT_PORT_MODES;
    private RedstoneMode redstoneMode = RedstoneMode.IGNORED;
    private boolean automationAllowed = true;
    private boolean replaceDrainedWithCobble = true;
    private boolean paused;
    private int intakeDepth;
    private String statusKey = "idle";
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;

    private boolean ticking;
    private boolean pushing;
    private final PumpPoolScan scan;
    private final PumpDrainCycle drain;

    public FluidPumpBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.FLUID_PUMP_ENTITY.get(), pos, state);
        scan = new PumpPoolScan(pos);
        drain = new PumpDrainCycle(this, energy, tank, scan);
    }

    int lastTickPathSteps() { return scan.pathSteps(); }
    int lastTickTargetPolls() { return scan.polls(); }
    int lastTickScanExpansions() { return scan.expansions(); }

    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public int packedPortModes() { return portModes; }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean replaceDrainedWithCobble() { return replaceDrainedWithCobble; }
    public boolean paused() { return paused; }
    public int intakeDepth() { return intakeDepth; }
    public long energyStored() { return energy.getAmountAsLong(); }
    public FluidResource storedFluid() { return tank.getResource(0); }
    public long storedFluidAmount() { return tank.getAmountAsLong(0); }
    public String statusKey() { return statusKey; }

    public int speedUpgrades() {
        ItemStack st = upgrades.get(SLOT_SPEED);
        return st.is(ModContent.SPEED_UPGRADE.get()) ? Math.min(MachineEnergyPolicy.MAX_UPGRADES, st.getCount()) : 0;
    }

    public int efficiencyUpgrades() {
        ItemStack st = upgrades.get(SLOT_EFFICIENCY);
        return st.is(ModContent.EFFICIENCY_UPGRADE.get()) ? Math.min(MachineEnergyPolicy.MAX_UPGRADES, st.getCount()) : 0;
    }

    public int cycleTicks() {
        int s = speedUpgrades();
        return switch (s) {
            case 0 -> 20;
            case 1 -> 14;
            case 2 -> 10;
            case 3 -> 6;
            default -> 4;
        };
    }

    public int energyPerBucket() {
        int e = efficiencyUpgrades();
        int s = speedUpgrades();
        double mult = (1.0 + s * 0.15) * Math.max(0.40, 1.0 - e * 0.15);
        return Math.max(80, (int) Math.round(BASE_ENERGY_PER_BUCKET * mult));
    }

    @Nullable BlockState installedState() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return null;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(worldPosition) != this) return null;
        BlockState state = chunk.getBlockState(worldPosition);
        return state.getBlock() instanceof FluidPumpBlock ? state : null;
    }

    public boolean networkLive() {
        return installedState() != null;
    }

    boolean hasConsistentOwnership() {
        return owner != null || securityMode == SecurityMode.PUBLIC;
    }

    public boolean canAccess(Player player) {
        if (locked()) return false;
        if (!hasConsistentOwnership()) return false;
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean canManageSecurity(Player player) {
        if (locked()) return false;
        if (!hasConsistentOwnership()) return false;
        return MachineAccess.canManage(owner, player);
    }

    public boolean canRemove(Player player) {
        return !locked() && !player.isSpectator() && canAccess(player) && storedFluidAmount() <= 0L;
    }

    public void explainRemovalBlock(Player player) {
        if (player.level().isClientSide()) return;
        if (locked()) {
            player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
        } else if (!canAccess(player)) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        } else if (storedFluidAmount() > 0L) {
            player.sendOverlayMessage(Component.translatable("message.rematter.fluid_pump_not_empty"));
        }
    }

    public boolean stillValid(Player player) {
        return networkLive() && canAccess(player) && Container.stillValidBlockEntity(this, player);
    }

    public MachinePortMode portMode(MachinePortMode.Side side) {
        return PortSides.unpack(portModes, side);
    }

    public MachinePortMode worldPortMode(Direction worldDir) {
        BlockState state = getBlockState();
        Direction front = state.hasProperty(FluidPumpBlock.FACING)
                ? state.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
        return portMode(MachinePortMode.Side.local(front, worldDir));
    }

    public boolean allowsFluidPipeOutput(Direction worldSide, PipeNetwork.AccessContext ctx) {
        if (!networkLive() || !automationAllowed || !hasConsistentOwnership()) return false;
        if (!(level instanceof ServerLevel server) || !redstoneAllows(server)) return false;
        if (!worldPortMode(worldSide).allows(MachinePortMode.FLUID_OUTPUT)) return false;
        return ctx.allowsEndpoint(server, owner, securityMode);
    }

    public boolean allowsPower(Direction side) {
        return side != Direction.DOWN && side != Direction.UP && worldPortMode(side).allows(MachinePortMode.POWER);
    }

    public @Nullable EnergyHandler energyHandler(@Nullable Direction side) {
        if (side == null || !networkLive() || securityMode != SecurityMode.PUBLIC || !allowsPower(side)) return null;
        return new SidedEnergyInput(side, null, null);
    }

    public @Nullable EnergyHandler energyHandlerForCable(Direction side, @Nullable UUID cableOwner, SecurityMode cableMode) {
        if (side == null || !networkLive() || !hasConsistentOwnership() || !allowsPower(side)) return null;
        if (!(level instanceof ServerLevel server)
                || !MachineAccess.canConnectCableToDevice(server, cableOwner, cableMode, owner, securityMode)) {
            return null;
        }
        return new SidedEnergyInput(side, cableOwner, cableMode);
    }

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (side == null || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return null;
        if (!worldPortMode(side).allows(MachinePortMode.FLUID_OUTPUT)) return null;
        return new SidedFluidOutput(side, null);
    }

    public @Nullable ResourceHandler<FluidResource> pipeFluidBridge(Direction side) {
        return pipeFluidBridge(side, new PipeNetwork.AccessContext(owner, securityMode));
    }

    public @Nullable ResourceHandler<FluidResource> pipeFluidBridge(Direction side, PipeNetwork.AccessContext ctx) {
        if (!networkLive() || !automationAllowed || !hasConsistentOwnership()) return null;
        if (!worldPortMode(side).allows(MachinePortMode.FLUID_OUTPUT)) return null;
        if (!(level instanceof ServerLevel server) || !ctx.allowsEndpoint(server, owner, securityMode)) return null;
        return new SidedFluidOutput(side, ctx);
    }

    private final class SidedEnergyInput implements EnergyHandler {
        private final Direction side;
        private final @Nullable UUID cableOwner;
        private final @Nullable SecurityMode cableMode;

        SidedEnergyInput(Direction side, @Nullable UUID cableOwner, @Nullable SecurityMode cableMode) {
            this.side = side;
            this.cableOwner = cableOwner;
            this.cableMode = cableMode;
        }

        private boolean live() {
            BlockState st = installedState();
            if (st == null || !hasConsistentOwnership()) return false;
            Direction front = st.hasProperty(FluidPumpBlock.FACING) ? st.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
            if (side == Direction.DOWN || side == Direction.UP
                    || !portMode(MachinePortMode.Side.local(front, side)).allows(MachinePortMode.POWER)) {
                return false;
            }
            if (cableMode == null) {
                return securityMode == SecurityMode.PUBLIC;
            }
            return level instanceof ServerLevel server
                    && MachineAccess.canConnectCableToDevice(server, cableOwner, cableMode, owner, securityMode);
        }

        @Override public long getAmountAsLong() { return live() ? energy.getAmountAsLong() : 0L; }
        @Override public long getCapacityAsLong() { return live() ? ENERGY_CAPACITY : 0L; }
        @Override public int insert(int amount, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(amount);
            if (amount <= 0 || !live()) return 0;
            return energy.insert(amount, tx);
        }
        @Override public int extract(int amount, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(amount);
            return 0;
        }
    }

    private final class SidedFluidOutput implements ResourceHandler<FluidResource> {
        private final Direction side;
        private final PipeNetwork.@Nullable AccessContext pipeCtx;

        SidedFluidOutput(Direction side, PipeNetwork.@Nullable AccessContext pipeCtx) {
            this.side = side;
            this.pipeCtx = pipeCtx;
        }

        private boolean liveReadable() {
            BlockState st = installedState();
            if (st == null || !automationAllowed || !hasConsistentOwnership()) return false;
            Direction front = st.hasProperty(FluidPumpBlock.FACING) ? st.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
            if (side == Direction.DOWN || side == Direction.UP
                    || !portMode(MachinePortMode.Side.local(front, side)).allows(MachinePortMode.FLUID_OUTPUT)) return false;
            if (pipeCtx == null) return securityMode == SecurityMode.PUBLIC;
            return level instanceof ServerLevel server && pipeCtx.allowsEndpoint(server, owner, securityMode);
        }

        private boolean liveExtractable() {
            return liveReadable() && level instanceof ServerLevel server && redstoneAllows(server);
        }

        @Override public int size() { return 1; }
        @Override public FluidResource getResource(int index) { return index == 0 && liveReadable() ? tank.getResource(0) : FluidResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return index == 0 && liveReadable() ? tank.getAmountAsLong(0) : 0L; }
        @Override public long getCapacityAsLong(int index, FluidResource resource) { return index == 0 && liveReadable() ? TANK_CAPACITY : 0L; }
        @Override public boolean isValid(int index, FluidResource resource) { return false; }
        @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            return 0;
        }
        @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || !liveExtractable()) return 0;
            return tank.extract(0, resource, amount, tx);
        }
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        markChunkDirtyOnly();
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (locked()) return;
        UUID next = placer instanceof Player p && !(p instanceof FakePlayer) ? p.getUUID() : null;
        if (!Objects.equals(owner, next)) { owner = next; markChunkDirtyOnly(); }
        if (securityMode == SecurityMode.PUBLIC && owner != null) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) { customName = fromItem; markChunkDirtyOnly(); }
    }

    public boolean interact(Player player) {
        if (locked()) {
            if (!player.level().isClientSide()) {
                player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
            }
            return false;
        }
        if (!hasConsistentOwnership()) {
            if (!player.level().isClientSide()) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
            }
            return false;
        }
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            owner = player.getUUID();
            markChunkDirtyOnly();
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (next != SecurityMode.PUBLIC && owner == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        markChunkDirtyOnly();
        updateComparator();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
            MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    public boolean stepPortMode(MachinePortMode.Side side, boolean forward) {
        if (!networkLive() || side == null || side == MachinePortMode.Side.BOTTOM
                || side == MachinePortMode.Side.FRONT || side == MachinePortMode.Side.TOP) return false;
        MachinePortMode cur = portMode(side);
        int idx = ALLOWED_PORT_MODES.indexOf(cur);
        if (idx < 0) idx = 0;
        MachinePortMode next = ALLOWED_PORT_MODES.get(Math.floorMod(idx + (forward ? 1 : -1), ALLOWED_PORT_MODES.size()));
        return setPortMode(side, next);
    }

    public boolean setPortMode(MachinePortMode.Side side, MachinePortMode next) {
        if (!networkLive() || side == null || next == null
                || side == MachinePortMode.Side.BOTTOM || side == MachinePortMode.Side.FRONT || side == MachinePortMode.Side.TOP) return false;
        if (!ALLOWED_PORT_MODES.contains(next)) return false;
        int packed = PortSides.with(portModes, side, next);
        if (packed == portModes) return false;
        portModes = packed;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setAllPortModes(int raw) {
        if (!networkLive()) return false;
        if (!PortSides.validPackedFluidPumpPorts(raw)) return false;
        if (raw == portModes) return false;
        portModes = raw;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setRedstoneMode(RedstoneMode next) {
        if (!networkLive() || next == null || next == RedstoneMode.PULSE || redstoneMode == next) return false;
        redstoneMode = next;
        markChunkDirtyOnly();
        return true;
    }

    public boolean cycleRedstoneMode(boolean forward) {
        return setRedstoneMode(redstoneMode.stepSimple(forward));
    }

    public boolean toggleAutomation() {
        return setAutomationAllowed(!automationAllowed);
    }

    public boolean setAutomationAllowed(boolean next) {
        if (!networkLive() || automationAllowed == next) return false;
        automationAllowed = next;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean toggleReplaceDrainedWithCobble() {
        return setReplaceDrainedWithCobble(!replaceDrainedWithCobble);
    }

    public boolean setReplaceDrainedWithCobble(boolean next) {
        if (!networkLive() || replaceDrainedWithCobble == next) return false;
        replaceDrainedWithCobble = next;
        markChunkDirtyOnly();
        return true;
    }

    public boolean togglePaused() {
        return setPaused(!paused);
    }

    public boolean setPaused(boolean next) {
        if (!networkLive() || paused == next) return false;
        paused = next;
        markChunkDirtyOnly();
        if (paused && level instanceof ServerLevel server) {
            drain.resetCooldown();
            setStatusAndActive(server, "paused", false);
        }
        return true;
    }

    public boolean clearTank() {
        if (!networkLive() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return false;
        FluidResource res = tank.getResource(0);
        long amt = tank.getAmountAsLong(0);
        if (res.isEmpty() || amt <= 0L) return false;
        try (var tx = Transaction.openRoot()) {
            int taken = tank.extract(0, res, (int) Math.min(Integer.MAX_VALUE, amt), tx);
            if (taken > 0) {
                tx.commit();
                scan.invalidate();
                return true;
            }
        }
        return false;
    }

    void setIntakeDepth(ServerLevel server, int nextDepth) {
        int clamped = Math.clamp(nextDepth, 0, MAX_INTAKE_DEPTH);
        if (intakeDepth == clamped) return;
        intakeDepth = clamped;
        BlockState st = installedState();
        if (st != null) {
            server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
        }
    }

    boolean redstoneAllows(ServerLevel server) {
        if (redstoneMode == RedstoneMode.IGNORED) return true;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return redstoneMode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    /** Full 3x3 chunk halo check so neighbor and 2-block comparator updates never synchronously load adjacent chunks. */
    public static boolean isUpdateRegionLoaded(ServerLevel server, BlockPos center) {
        int baseCx = center.getX() >> 4;
        int baseCz = center.getZ() >> 4;
        for (int ox = -1; ox <= 1; ox++) {
            for (int oz = -1; oz <= 1; oz++) {
                if (server.getChunkSource().getChunkNow(baseCx + ox, baseCz + oz) == null) return false;
            }
        }
        return true;
    }

    public void serverTick() {
        if (ticking) return;
        if (!(level instanceof ServerLevel server) || installedState() == null) return;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;
        ticking = true;
        scan.beginTick();
        try {
            if (comparatorDirty) updateComparator();

            // Push buffered fluid into adjacent pipes/valves/tanks when allowed.
            if (tank.getAmountAsLong(0) > 0 && automationAllowed && hasConsistentOwnership() && redstoneAllows(server)) {
                pushFluidOutputs(server);
            }
            if (installedState() != null) drain.tick(server);
        } finally {
            scan.endTick();
            ticking = false;
        }
    }

    private void pushFluidOutputs(ServerLevel server) {
        if (pushing || tank.getAmountAsLong(0) <= 0L) return;
        pushing = true;
        try {
            for (var localSide : MachinePortMode.Side.values()) {
                BlockState st = installedState();
                if (st == null || !automationAllowed || !hasConsistentOwnership() || !redstoneAllows(server)) return;
                if (localSide == MachinePortMode.Side.BOTTOM || localSide == MachinePortMode.Side.FRONT
                        || localSide == MachinePortMode.Side.TOP) continue;
                if (tank.getAmountAsLong(0) <= 0L) break;
                if (!portMode(localSide).allows(MachinePortMode.FLUID_OUTPUT)) continue;
                Direction front = st.hasProperty(FluidPumpBlock.FACING) ? st.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
                Direction worldDir = localSide.world(front);
                UUID snapOwner = owner;
                SecurityMode snapMode = securityMode;
                var ctx = new PipeNetwork.AccessContext(snapOwner, snapMode);
                FluidResource res = tank.getResource(0);
                int avail = (int) Math.min(PUSH_RATE_PER_TICK, tank.getAmountAsLong(0));
                if (res.isEmpty() || avail <= 0) break;
                PipeNetwork.pushFluidAutoEject(server, worldPosition, worldDir, ctx, tank, 0, res, avail, () -> {
                    BlockState liveSt = installedState();
                    if (liveSt == null || !automationAllowed || !hasConsistentOwnership() || !redstoneAllows(server)) return false;
                    if (!Objects.equals(owner, snapOwner) || securityMode != snapMode) return false;
                    Direction liveFront = liveSt.hasProperty(FluidPumpBlock.FACING) ? liveSt.getValue(FluidPumpBlock.FACING) : Direction.NORTH;
                    return portMode(MachinePortMode.Side.local(liveFront, worldDir)).allows(MachinePortMode.FLUID_OUTPUT);
                });
            }
        } finally {
            pushing = false;
        }
    }

    void setStatusAndActive(ServerLevel server, String key, boolean active) {
        statusKey = key;
        BlockState state = installedState();
        if (state != null && state.hasProperty(FluidPumpBlock.ACTIVE) && state.getValue(FluidPumpBlock.ACTIVE) != active) {
            server.setBlock(worldPosition, state.setValue(FluidPumpBlock.ACTIVE, active), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    public int comparatorSignal() {
        if (locked() || securityMode != SecurityMode.PUBLIC) return 0;
        return MachineComparators.scale(tank.getAmountAsLong(0), TANK_CAPACITY);
    }

    @Override public void setChanged() {
        if (level instanceof ServerLevel) {
            markChunkDirtyOnly();
            updateComparator();
        } else if (level != null) {
            super.setChanged();
        }
    }

    private void markChunkDirtyOnly() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            super.setChanged();
        }
    }

    private void updateComparator() {
        if (!(level instanceof ServerLevel server) || isRemoved()) return;
        int signal = comparatorSignal();
        if (signal == lastComparatorSignal && !comparatorDirty) return;
        if (!isUpdateRegionLoaded(server, worldPosition)) {
            comparatorDirty = true;
            return;
        }
        comparatorDirty = false;
        lastComparatorSignal = signal;
        BlockState st = installedState();
        if (st != null) {
            server.updateNeighbourForOutputSignal(worldPosition, st.getBlock());
        }
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!locked()) {
            super.preRemoveSideEffects(pos, state);
        }
    }

    // --- WorldlyContainer (GUI-only Upgrade Slots 0=Speed, 1=Efficiency; strictly blocked from hoppers) ---
    @Override public int[] getSlotsForFace(Direction side) { return NO_AUTOMATION_SLOTS; }
    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) { return false; }
    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) { return false; }

    @Override public int getContainerSize() { return SLOT_COUNT; }
    @Override public boolean isEmpty() { return upgrades.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return slot >= 0 && slot < SLOT_COUNT ? upgrades.get(slot) : ItemStack.EMPTY; }
    @Override public ItemStack removeItem(int slot, int amount) {
        if (locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return ItemStack.EMPTY;
        var r = ContainerHelper.removeItem(upgrades, slot, amount);
        if (!r.isEmpty()) markChunkDirtyOnly();
        return r;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) {
        return locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE
                ? ItemStack.EMPTY : ContainerHelper.takeItem(upgrades, slot);
    }
    @Override public void setItem(int slot, ItemStack stack) {
        if (locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;
        if (slot < 0 || slot >= SLOT_COUNT) return;
        if (!stack.isEmpty() && !canPlaceItem(slot, stack)) return;
        upgrades.set(slot, stack);
        if (stack.getCount() > getMaxStackSize()) stack.setCount(getMaxStackSize());
        markChunkDirtyOnly();
    }
    @Override public void setItem(int slot, ItemStack stack, boolean insideTransaction) {
        if (insideTransaction && !locked() && slot >= 0 && slot < SLOT_COUNT) {
            upgrades.set(slot, stack);
        } else {
            setItem(slot, stack);
        }
    }
    @Override public int getMaxStackSize() { return MachineEnergyPolicy.MAX_UPGRADES; }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        if (locked()) return false;
        if (slot == SLOT_SPEED) return stack.is(ModContent.SPEED_UPGRADE.get());
        if (slot == SLOT_EFFICIENCY) return stack.is(ModContent.EFFICIENCY_UPGRADE.get());
        return false;
    }
    @Override public void clearContent() {
        if (!locked() && Transaction.getLifecycle() == Transaction.Lifecycle.NONE) {
            upgrades.clear();
            markChunkDirtyOnly();
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (locked()) { output.store(unsupportedData.copy()); return; }
        output.putInt("schema", SCHEMA);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (portModes != DEFAULT_PORT_MODES) output.putInt("port_modes", portModes);
        if (redstoneMode != RedstoneMode.IGNORED) output.putString("redstone_mode", redstoneMode.getSerializedName());
        if (!automationAllowed) output.putBoolean("automation", false);
        if (!replaceDrainedWithCobble) output.putBoolean("replace_drained", false);
        if (paused) output.putBoolean("paused", true);
        output.putInt("energy", (int) Math.clamp(energy.getAmountAsLong(), 0L, ENERGY_CAPACITY));
        tank.serialize(output.child("tank"));
        ContainerHelper.saveAllItems(output, upgrades);
    }

    private static final Set<String> FLUID_ENTRY_KEYS = Set.of("id", "amount", "components");

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var storedData = BlockEntityRawData.read(input);
        var raw = storedData.tag();
        unsupportedData = raw;
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        portModes = DEFAULT_PORT_MODES;
        redstoneMode = RedstoneMode.IGNORED;
        automationAllowed = true;
        replaceDrainedWithCobble = true;
        paused = false;
        intakeDepth = 0;
        scan.invalidate();
        energy.set(0);
        tank.set(0, FluidResource.EMPTY, 0);
        upgrades.clear();

        if (raw.isEmpty()) {
            unsupportedData = null;
            return;
        }
        if (raw.contains("schema")) {
            if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA) return;
        }
        for (String key : raw.keySet()) {
            if (!FIELDS_V1.contains(key)) return;
        }

        UUID loadedOwner = null;
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof StringTag s)) return;
            try { loadedOwner = UUID.fromString(s.value()); } catch (IllegalArgumentException e) { return; }
        }
        SecurityMode loadedSec = SecurityMode.PUBLIC;
        if (raw.contains("security")) {
            if (!(raw.get("security") instanceof StringTag s) || !SecurityMode.validName(s.value())) return;
            loadedSec = SecurityMode.load(s.value());
        }
        // Reject inconsistent ownerless non-PUBLIC states by locking raw data.
        if (loadedSec != SecurityMode.PUBLIC && loadedOwner == null) return;

        int loadedPorts = DEFAULT_PORT_MODES;
        if (raw.contains("port_modes")) {
            if (!(raw.get("port_modes") instanceof IntTag)) return;
            loadedPorts = raw.getIntOr("port_modes", -1);
            if (!PortSides.validPackedFluidPumpPorts(loadedPorts)) return;
        }
        RedstoneMode loadedRs = RedstoneMode.IGNORED;
        if (raw.contains("redstone_mode")) {
            if (!(raw.get("redstone_mode") instanceof StringTag s) || !RedstoneMode.validSimpleName(s.value())) return;
            loadedRs = RedstoneMode.loadSimple(s.value());
        }
        boolean loadedAuto = true;
        if (raw.contains("automation")) {
            if (!(raw.get("automation") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedAuto = b.value() == 1;
        }
        boolean loadedReplace = true;
        if (raw.contains("replace_drained")) {
            if (!(raw.get("replace_drained") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedReplace = b.value() == 1;
        }
        boolean loadedPaused = false;
        if (raw.contains("paused")) {
            if (!(raw.get("paused") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedPaused = b.value() == 1;
        }
        int loadedEnergy = 0;
        if (raw.contains("energy")) {
            if (!(raw.get("energy") instanceof IntTag)) return;
            loadedEnergy = raw.getIntOr("energy", -1);
            if (loadedEnergy < 0 || loadedEnergy > ENERGY_CAPACITY) return;
        }
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return;

        // Strictly validate tank compound BEFORE clearing unsupportedData (guarantees size == 1, valid registered fluid, amount <= TANK_CAPACITY).
        FluidResource loadedFluid = FluidResource.EMPTY;
        int loadedFluidAmount = 0;
        if (raw.contains("tank")) {
            if (!(raw.get("tank") instanceof CompoundTag tankTag)) return;
            String stacksKey = net.neoforged.neoforge.transfer.StacksResourceHandler.VALUE_IO_KEY;
            if (!tankTag.keySet().equals(Set.of(stacksKey))) return;
            if (!(tankTag.get(stacksKey) instanceof ListTag stacksList) || stacksList.size() != 1) return;
            if (!(stacksList.getFirst() instanceof CompoundTag entry)) return;
            if (!entry.isEmpty()) {
                for (String key : entry.keySet()) {
                    if (!FLUID_ENTRY_KEYS.contains(key)) return;
                }
                if (!StoredItemStacks.isStrictIntTag(entry.get("amount"))) return;
                if (!(entry.get("id") instanceof StringTag idTag)) return;
                Identifier fid = Identifier.tryParse(idTag.value());
                if (fid == null || !BuiltInRegistries.FLUID.containsKey(fid)
                        || BuiltInRegistries.FLUID.getValue(fid) == Fluids.EMPTY) {
                    return;
                }
                var ops = storedData.ops();
                var parsed = net.neoforged.neoforge.fluids.FluidStack.OPTIONAL_CODEC.parse(ops, entry);
                if (parsed.isError()) return;
                var fs = parsed.getOrThrow();
                if (fs.isEmpty() || fs.getAmount() <= 0 || fs.getAmount() > TANK_CAPACITY) return;
                loadedFluid = FluidResource.of(fs);
                loadedFluidAmount = fs.getAmount();
            }
        }

        // Strictly validate upgrade slots BEFORE clearing unsupportedData (never silently drops unknown/corrupt/duplicate entries).
        NonNullList<ItemStack> loadedUpgrades = StoredItemStacks.parseStrictContainerItems(
                raw, storedData.ops(), SLOT_COUNT, MachineEnergyPolicy.MAX_UPGRADES,
                (slot, stack) -> (slot == SLOT_SPEED && stack.is(ModContent.SPEED_UPGRADE.get()))
                        || (slot == SLOT_EFFICIENCY && stack.is(ModContent.EFFICIENCY_UPGRADE.get())));
        if (loadedUpgrades == null) return;

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        portModes = loadedPorts;
        redstoneMode = loadedRs;
        automationAllowed = loadedAuto;
        replaceDrainedWithCobble = loadedReplace;
        paused = loadedPaused;
        energy.set(loadedEnergy);
        tank.set(0, loadedFluid, loadedFluidAmount);
        for (int i = 0; i < SLOT_COUNT; i++) upgrades.set(i, loadedUpgrades.get(i));
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("port_modes", portModes);
        tag.putInt("intake_depth", intakeDepth);
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int prevPorts = portModes;
        portModes = sanitizePortModes(input.getIntOr("port_modes", prevPorts));
        intakeDepth = Math.clamp(input.getIntOr("intake_depth", intakeDepth), 0, MAX_INTAKE_DEPTH);
        if (portModes != prevPorts && level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    @Override public ModelData getModelData() {
        return ModelData.of(PortSides.PLATES, PortSides.packAppearances(side -> PortAppearance.of(portMode(side))));
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeVarInt((int) energy.getAmountAsLong());
        buf.writeVarInt((int) tank.getAmountAsLong(0));
        Identifier fid = tank.getResource(0).isEmpty() ? null : BuiltInRegistries.FLUID.getKey(tank.getResource(0).getFluid());
        buf.writeUtf(fid == null ? "" : fid.toString(), 256);
        buf.writeVarInt(portModes);
        buf.writeVarInt(redstoneMode.ordinal());
        buf.writeBoolean(automationAllowed);
        buf.writeBoolean(replaceDrainedWithCobble);
        buf.writeBoolean(paused);
        buf.writeVarInt(intakeDepth);
        buf.writeUtf(statusKey, 64);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, "block.rematter.fluid_pump");
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return !locked() && canAccess(player) ? new FluidPumpMenu(id, inventory, this) : null;
    }
}
