package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.level.BlockEvent;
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
    private static final Direction[] SCAN_DIRECTIONS = Direction.values();
    private static final int SCAN_SPAN_XZ = MAX_SCAN_RADIUS * 2 + 1; // 65 (-32..+32)
    private static final int SCAN_SPAN_Y = MAX_INTAKE_DEPTH + MAX_SCAN_DEPTH; // 128 (pumpY-1 down to anchorY-64)
    private static final int SCAN_CELL_VOLUME = SCAN_SPAN_Y * SCAN_SPAN_XZ * SCAN_SPAN_XZ; // 540,800 (~67.6 KB BitSet)
    public static final int SLOT_SPEED = 0;
    public static final int SLOT_EFFICIENCY = 1;
    public static final int SLOT_COUNT = 2;
    private static final int[] NO_AUTOMATION_SLOTS = new int[0];

    public static final List<MachinePortMode> ALLOWED_PORT_MODES = PortSides.FLUID_PUMP_PORT_MODES;

    private static final int DEFAULT_PORT_MODES = PortSides.pack(
            side -> (side == MachinePortMode.Side.BOTTOM || side == MachinePortMode.Side.FRONT || side == MachinePortMode.Side.TOP)
                    ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "port_modes",
            "redstone_mode", "automation", "replace_drained", "paused", "energy", "tank", "Items");

    private static final MapCodec<CompoundTag> RAW = new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) { return Stream.empty(); }
        @Override public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            var raw = new CompoundTag();
            input.entries().forEach(entry -> ops.getStringValue(entry.getFirst()).result()
                    .filter(key -> !METADATA.contains(key))
                    .ifPresent(key -> raw.put(key, ops.convertTo(NbtOps.INSTANCE, entry.getSecond()))));
            return DataResult.success(raw);
        }
        @Override public <T> RecordBuilder<T> encode(CompoundTag raw, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (String key : raw.keySet()) prefix.add(key, NbtOps.INSTANCE.convertTo(ops, raw.get(key)));
            return prefix;
        }
    };

    private enum InfiniteWaterCheck { CONFIRMED, NOT_INFINITE, UNLOADED_WAIT }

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
    private int intakeProbeCooldown;
    private int cooldown;
    private String statusKey = "idle";
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;
    private enum ScanPhase { IDLE, LOWER_REACHABLE, MAIN_SPANNING, COMPLETE }

    private boolean ticking;
    private boolean pushing;
    private @Nullable BlockPos cachedAnchor;
    private @Nullable Fluid cachedFluid;
    private int scanMinY;
    private int scanMaxY;
    private int scanLowerMaxY;
    private ScanPhase scanPhase = ScanPhase.IDLE;
    private java.util.@Nullable BitSet scanLowerProtected;
    private @Nullable DrainPlan drainPlan;
    private int @Nullable [] scanQueueCells;
    private int @Nullable [] scanQueueDists;
    private int scanQueueHead;
    private int scanQueueTail;
    private int lastTickPathSteps;
    private int lastTickTargetPolls;
    private int lastTickScanExpansions;

    public FluidPumpBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.FLUID_PUMP_ENTITY.get(), pos, state);
    }

    int lastTickPathSteps() { return lastTickPathSteps; }
    int lastTickTargetPolls() { return lastTickTargetPolls; }
    int lastTickScanExpansions() { return lastTickScanExpansions; }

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

    private @Nullable BlockState installedState() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return null;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(worldPosition) != this) return null;
        BlockState state = chunk.getBlockState(worldPosition);
        return state.getBlock() instanceof FluidPumpBlock ? state : null;
    }

    public boolean networkLive() {
        return installedState() != null;
    }

    private boolean hasConsistentOwnership() {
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
            cooldown = 0;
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
                invalidateScanCache();
                return true;
            }
        }
        return false;
    }

    private void invalidateScanCache() {
        cachedAnchor = null;
        cachedFluid = null;
        scanPhase = ScanPhase.IDLE;
        scanLowerProtected = null;
        drainPlan = null;
        scanQueueCells = null;
        scanQueueDists = null;
        scanQueueHead = 0;
        scanQueueTail = 0;
    }

    private void setIntakeDepth(ServerLevel server, int nextDepth) {
        int clamped = Math.clamp(nextDepth, 0, MAX_INTAKE_DEPTH);
        if (intakeDepth == clamped) return;
        intakeDepth = clamped;
        BlockState st = installedState();
        if (st != null) {
            server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
        }
    }

    private boolean redstoneAllows(ServerLevel server) {
        if (redstoneMode == RedstoneMode.IGNORED) return true;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return redstoneMode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    private @Nullable Player resolveActor(ServerLevel server) {
        if (owner == null) return null;
        ServerPlayer online = server.getServer().getPlayerList().getPlayer(owner);
        if (online != null) return online;
        return FakePlayerFactory.get(server, new GameProfile(owner, "[ReMatterPump]"));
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
        lastTickScanExpansions = 0;
        lastTickTargetPolls = 0;
        lastTickPathSteps = 0;
        try {
            if (comparatorDirty) updateComparator();

            // 1. Push buffered fluid into adjacent pipes/valves/tanks when allowed.
            if (tank.getAmountAsLong(0) > 0 && automationAllowed && hasConsistentOwnership() && redstoneAllows(server)) {
                pushFluidOutputs(server);
            }
            if (installedState() == null) return;

            // 2. Check security consistency / pause / redstone / tank space / energy before pumping.
            if (!hasConsistentOwnership()) {
                setIntakeDepth(server, 0);
                setStatusAndActive(server, "idle", false);
                return;
            }
            if (paused) {
                cooldown = 0;
                probeIntakeForVisuals(server);
                setStatusAndActive(server, "paused", false);
                return;
            }
            if (!redstoneAllows(server)) {
                probeIntakeForVisuals(server);
                setStatusAndActive(server, "redstone_off", false);
                return;
            }
            if (tank.getAmountAsLong(0) > TANK_CAPACITY - BUCKET_AMOUNT) {
                probeIntakeForVisuals(server);
                setStatusAndActive(server, "tank_full", false);
                return;
            }
            int cost = energyPerBucket();
            if (energy.getAmountAsLong() < cost) {
                probeIntakeForVisuals(server);
                setStatusAndActive(server, "low_energy", false);
                return;
            }

            // 3. Auto-extend vertical intake column up to 64 blocks down through air/flowing fluid in the same chunk.
            BlockPos intakeAnchor = resolveIntakeAnchor(server);
            if (intakeAnchor == null) {
                invalidateScanCache();
                setStatusAndActive(server, "no_fluid", false);
                return;
            }
            var anchorChunk = server.getChunkSource().getChunkNow(intakeAnchor.getX() >> 4, intakeAnchor.getZ() >> 4);
            if (anchorChunk == null) {
                setStatusAndActive(server, "no_fluid", false);
                return;
            }
            BlockState anchorState = anchorChunk.getBlockState(intakeAnchor);
            FluidState anchorFluid = anchorState.getFluidState();
            if (!(anchorState.getBlock() instanceof LiquidBlock) || anchorFluid.isEmpty() || !anchorFluid.isSource()) {
                invalidateScanCache();
                setStatusAndActive(server, "no_fluid", false);
                return;
            }
            Fluid fluidType = anchorFluid.getType();
            FluidResource res = FluidResource.of(fluidType);
            if (!tank.getResource(0).isEmpty() && !tank.getResource(0).equals(res)) {
                setStatusAndActive(server, "tank_mismatch", false);
                return;
            }
            // Require clear owner authorization for pumping fluid sources.
            Player actor = resolveActor(server);
            if (actor == null) {
                setStatusAndActive(server, "no_fluid", false);
                return;
            }

            if (++cooldown < cycleTicks()) {
                setStatusAndActive(server, "pumping", true);
                return;
            }
            cooldown = 0;

            InfiniteWaterCheck waterCheck = checkInfiniteWater(server, intakeAnchor, fluidType);
            if (waterCheck == InfiniteWaterCheck.UNLOADED_WAIT) {
                setStatusAndActive(server, "no_fluid", false);
                return;
            }

            if (waterCheck == InfiniteWaterCheck.CONFIRMED) {
                invalidateScanCache();
                if (!server.mayInteract(actor, intakeAnchor) || installedState() == null) {
                    setStatusAndActive(server, "no_fluid", false);
                    return;
                }
                try (var tx = Transaction.openRoot()) {
                    int takenFe = energy.extract(cost, tx);
                    int insertedFluid = tank.insert(0, res, BUCKET_AMOUNT, tx);
                    if (takenFe == cost && insertedFluid == BUCKET_AMOUNT) {
                        tx.commit();
                        setStatusAndActive(server, "pumping", true);
                        return;
                    }
                }
                setStatusAndActive(server, "tank_full", false);
                return;
            }

            // Finite pool (e.g. Lava Lake): incrementally discover the full bounded connected pool within <= 512 expansions/tick.
            if (!intakeAnchor.equals(cachedAnchor) || cachedFluid == null || !cachedFluid.isSame(fluidType)
                    || (scanPhase == ScanPhase.COMPLETE && (drainPlan == null || drainPlan.empty()))) {
                startIncrementalScan(server, intakeAnchor, fluidType);
            }
            if (scanPhase != ScanPhase.COMPLETE) {
                advanceIncrementalScan(server);
            }
            if (scanPhase != ScanPhase.COMPLETE) {
                continueScanNextTick(server);
                return;
            }

            DrainPlan plan = drainPlan;
            // Each attempt, even a stale entry or a veto, counts against the same per-tick limit.
            // Reserve capacity for one full path segment plus both post-hook rechecks.
            while (plan != null && plan == drainPlan && !plan.empty()
                    && lastTickTargetPolls < TARGET_BUDGET_PER_TICK && lastTickPathSteps < PATH_SEGMENT_LENGTH) {
                lastTickTargetPolls++;
                BlockPos drainPos = posFromTargetKey(plan.peek());
                BlockPos cursor = plan.cursor == null ? drainPos : plan.cursor;
                plan.cursor = null;
                BlockState drainState = liquidSource(server, drainPos, fluidType);
                if (drainState == null) {
                    plan.remove();
                    continue;
                }
                BlockPos checked = checkPathSegment(server, plan, cursor, intakeAnchor, fluidType);
                if (checked == null) {
                    // A broken branch may have a different live path. Rebuild before draining any ancestor.
                    invalidateScanCache();
                    continueScanNextTick(server);
                    return;
                }
                if (!checked.equals(intakeAnchor)) {
                    plan.cursor = checked;
                    continueScanNextTick(server);
                    return;
                }
                plan.remove();
                if (!isUpdateRegionLoaded(server, drainPos) || !server.mayInteract(actor, drainPos)) continue;
                // Consult claim/protection listeners via BreakBlockEvent BEFORE modifying the world.
                BreakBlockEvent breakEvt = new BreakBlockEvent(server, drainPos, drainState, actor);
                NeoForge.EVENT_BUS.post(breakEvt);
                if (breakEvt.isCanceled()) {
                    continue;
                }
                // Re-verify pump identity, energy/tank capacity, and exact source identity after hook callbacks!
                if (installedState() == null || energy.getAmountAsLong() < cost
                        || tank.getAmountAsLong(0) > TANK_CAPACITY - BUCKET_AMOUNT
                        || (!tank.getResource(0).isEmpty() && !tank.getResource(0).equals(res))) {
                    return;
                }
                if (!isUpdateRegionLoaded(server, drainPos)) {
                    continue;
                }
                BlockState currentDrainState = server.getBlockState(drainPos);
                if (!currentDrainState.equals(drainState) || !server.mayInteract(actor, drainPos)) {
                    continue;
                }
                if (!intakeAnchor.equals(resolveIntakeAnchor(server))
                        || !pathStillLive(server, plan, drainPos, intakeAnchor, fluidType)) {
                    invalidateScanCache();
                    continueScanNextTick(server);
                    return;
                }
                // Dry-run energy & tank capacity before modifying the world block.
                try (var sim = Transaction.openRoot()) {
                    if (energy.extract(cost, sim) != cost || tank.insert(0, res, BUCKET_AMOUNT, sim) != BUCKET_AMOUNT) {
                        setStatusAndActive(server, "tank_full", false);
                        return;
                    }
                }
                // Keep the 1x1 vertical bore open while matching fluid or a reachable vertical follow-up source remains beneath it.
                boolean keepBoreOpen = replaceDrainedWithCobble
                        && drainPos.getX() == worldPosition.getX()
                        && drainPos.getZ() == worldPosition.getZ()
                        && (isMatchingFluidBelow(server, drainPos, fluidType)
                        || resolveNextVerticalAnchor(server, drainPos, fluidType) != null);
                BlockState replacement = (replaceDrainedWithCobble && !keepBoreOpen)
                        ? Blocks.COBBLESTONE.defaultBlockState()
                        : Blocks.AIR.defaultBlockState();
                BlockSnapshot snap = replacement.is(Blocks.COBBLESTONE)
                        ? BlockSnapshot.create(server.dimension(), server, drainPos) : null;
                // Stage replacement silently (zero neighbor/shape/plant updates until BOTH EntityPlaceEvent and FE+fluid commit succeed!).
                int silentFlags = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
                boolean staged = server.setBlock(drainPos, replacement, silentFlags);
                if (!staged || !server.getFluidState(drainPos).isEmpty()) {
                    return;
                }
                if (snap != null) {
                    BlockEvent.EntityPlaceEvent placeEvt = new BlockEvent.EntityPlaceEvent(snap, drainState, actor);
                    NeoForge.EVENT_BUS.post(placeEvt);
                    if (placeEvt.isCanceled()) {
                        if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                            server.setBlock(drainPos, drainState, silentFlags);
                        }
                        continue;
                    }
                    if (!isUpdateRegionLoaded(server, drainPos) || !server.getFluidState(drainPos).isEmpty()) {
                        return;
                    }
                }
                // A placement callback can also sever the path. Only our own staged block may be restored.
                if (snap != null && !pathStillLive(server, plan, drainPos, intakeAnchor, fluidType)) {
                    if (server.getBlockState(drainPos).equals(replacement)) {
                        server.setBlock(drainPos, drainState, silentFlags);
                    }
                    invalidateScanCache();
                    if (installedState() != null) continueScanNextTick(server);
                    return;
                }
                boolean booked = false;
                if (installedState() != null) {
                    try (var tx = Transaction.openRoot()) {
                        int takenFe = energy.extract(cost, tx);
                        int insertedFluid = tank.insert(0, res, BUCKET_AMOUNT, tx);
                        if (takenFe == cost && insertedFluid == BUCKET_AMOUNT) {
                            tx.commit();
                            booked = true;
                        }
                    }
                }
                if (booked) {
                    // Emit the single vanilla notification & physics wave ONLY after commit (respecting any listener block swap).
                    if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                        var commitChunk = server.getChunkSource().getChunkNow(drainPos.getX() >> 4, drainPos.getZ() >> 4);
                        if (commitChunk != null) {
                            drainState.affectNeighborsAfterRemoval(server, drainPos, false);
                            replacement.onPlace(server, drainPos, drainState, false);
                            server.markAndNotifyBlock(drainPos, commitChunk, drainState, replacement,
                                    Block.UPDATE_ALL, Block.UPDATE_LIMIT);
                        }
                    }
                    if (installedState() != null) {
                        setStatusAndActive(server, "pumping", true);
                    }
                    return;
                }
                // Explicit side-effect-free compensation: restore source ONLY if drainPos still equals our staged replacement.
                if (isUpdateRegionLoaded(server, drainPos) && server.getBlockState(drainPos).equals(replacement)) {
                    server.setBlock(drainPos, drainState, silentFlags);
                }
                if (installedState() != null) {
                    setStatusAndActive(server, "tank_full", false);
                }
                return;
            }
            if (plan != null && plan == drainPlan && !plan.empty()) {
                continueScanNextTick(server);
            } else {
                setStatusAndActive(server, "no_fluid", false);
            }
        } finally {
            // A partial proof is only useful on consecutive pump ticks. Start it again after a
            // pause, a full tank, a loss of power or a Redstone stop, retaining the ordered targets.
            if (lastTickTargetPolls == 0 && drainPlan != null) drainPlan.cursor = null;
            ticking = false;
        }
    }

    private static boolean isMatchingFluidBelow(ServerLevel server, BlockPos pos, Fluid fluidType) {
        if (pos.getY() <= server.getMinY()) return false;
        BlockPos under = pos.below();
        var underChunk = server.getChunkSource().getChunkNow(under.getX() >> 4, under.getZ() >> 4);
        if (underChunk == null) return false;
        BlockState underSt = underChunk.getBlockState(under);
        FluidState underFs = underSt.getFluidState();
        return underSt.getBlock() instanceof LiquidBlock && !underFs.isEmpty() && underFs.getType().isSame(fluidType);
    }

    private void probeIntakeForVisuals(ServerLevel server) {
        if (++intakeProbeCooldown < 10) return;
        intakeProbeCooldown = 0;
        resolveIntakeAnchor(server);
    }

    /**
     * Scans straight down from directly below the pump up to {@link #MAX_INTAKE_DEPTH} blocks inside the pump's own
     * loaded chunk, passing through air and flowing fluid until it reaches the first genuine {@link LiquidBlock} source.
     */
    private @Nullable BlockPos resolveIntakeAnchor(ServerLevel server) {
        int x = worldPosition.getX();
        int z = worldPosition.getZ();
        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            setIntakeDepth(server, 0);
            return null;
        }
        int minY = server.getMinY();
        for (int depth = 1; depth <= MAX_INTAKE_DEPTH; depth++) {
            int y = worldPosition.getY() - depth;
            if (y < minY) break;
            BlockPos pos = new BlockPos(x, y, z);
            if (!server.getWorldBorder().isWithinBounds(pos)) break;
            BlockState st = chunk.getBlockState(pos);
            FluidState fs = st.getFluidState();
            if (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && fs.isSource()) {
                setIntakeDepth(server, depth - 1);
                return pos;
            }
            if (st.isAir() || (st.getBlock() instanceof LiquidBlock && !fs.isSource())) {
                continue;
            }
            break;
        }
        setIntakeDepth(server, 0);
        return null;
    }

    private int cellIndex(int x, int y, int z) {
        int ix = x - worldPosition.getX() + MAX_SCAN_RADIUS;
        int iz = z - worldPosition.getZ() + MAX_SCAN_RADIUS;
        int iy = (worldPosition.getY() - 1) - y;
        if (ix < 0 || ix >= SCAN_SPAN_XZ || iz < 0 || iz >= SCAN_SPAN_XZ || iy < 0 || iy >= SCAN_SPAN_Y) {
            return -1;
        }
        return (iy * SCAN_SPAN_XZ + ix) * SCAN_SPAN_XZ + iz;
    }

    private BlockPos posFromCell(int cell) {
        int iz = cell % SCAN_SPAN_XZ;
        int rem = cell / SCAN_SPAN_XZ;
        int ix = rem % SCAN_SPAN_XZ;
        int iy = rem / SCAN_SPAN_XZ;
        return new BlockPos(
                worldPosition.getX() + ix - MAX_SCAN_RADIUS,
                (worldPosition.getY() - 1) - iy,
                worldPosition.getZ() + iz - MAX_SCAN_RADIUS);
    }

    private long packTargetKey(int dist, int cell) {
        int iz = cell % SCAN_SPAN_XZ;
        int rem = cell / SCAN_SPAN_XZ;
        int ix = rem % SCAN_SPAN_XZ;
        int iy = rem / SCAN_SPAN_XZ;
        int dx = ix - MAX_SCAN_RADIUS;
        int dz = iz - MAX_SCAN_RADIUS;
        int distSq = dx * dx + dz * dz;
        int yRank = (SCAN_SPAN_Y - 1) - iy; // higher Y sorts first on equal BFS distance
        return (((long) dist) << 42)
                | (((long) yRank) << 35)
                | (((long) distSq) << 24)
                | (((long) ix) << 17)
                | (((long) iz) << 10);
    }

    private BlockPos posFromTargetKey(long key) {
        int yRank = (int) ((key >>> 35) & 0x7FL);
        int iy = (SCAN_SPAN_Y - 1) - yRank;
        int ix = (int) ((key >>> 17) & 0x7FL);
        int iz = (int) ((key >>> 10) & 0x7FL);
        return new BlockPos(
                worldPosition.getX() + ix - MAX_SCAN_RADIUS,
                (worldPosition.getY() - 1) - iy,
                worldPosition.getZ() + iz - MAX_SCAN_RADIUS);
    }

    private void enqueueScanNode(int cell, int dist) {
        if (scanQueueCells == null || scanQueueDists == null) {
            scanQueueCells = new int[256];
            scanQueueDists = new int[256];
            scanQueueHead = 0;
            scanQueueTail = 0;
        }
        int size = scanQueueTail - scanQueueHead;
        if (scanQueueTail >= scanQueueCells.length) {
            if (scanQueueHead > 0 && size <= scanQueueCells.length / 2) {
                System.arraycopy(scanQueueCells, scanQueueHead, scanQueueCells, 0, size);
                System.arraycopy(scanQueueDists, scanQueueHead, scanQueueDists, 0, size);
                scanQueueHead = 0;
                scanQueueTail = size;
            } else {
                int newCap = Math.max(256, scanQueueCells.length * 2);
                int[] nextC = new int[newCap];
                int[] nextD = new int[newCap];
                System.arraycopy(scanQueueCells, scanQueueHead, nextC, 0, size);
                System.arraycopy(scanQueueDists, scanQueueHead, nextD, 0, size);
                scanQueueCells = nextC;
                scanQueueDists = nextD;
                scanQueueHead = 0;
                scanQueueTail = size;
            }
        }
        scanQueueCells[scanQueueTail] = cell;
        scanQueueDists[scanQueueTail] = dist;
        scanQueueTail++;
    }

    private void continueScanNextTick(ServerLevel server) {
        cooldown = cycleTicks() - 1;
        setStatusAndActive(server, "pumping", true);
    }

    private static @Nullable BlockState liquidSource(ServerLevel server, BlockPos pos, Fluid fluid) {
        if (!server.getWorldBorder().isWithinBounds(pos)) return null;
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return null;
        BlockState state = chunk.getBlockState(pos);
        FluidState fs = state.getFluidState();
        return state.getBlock() instanceof LiquidBlock && fs.isSource() && fs.getType().isSame(fluid) ? state : null;
    }

    /**
     * Walk backwards along the actual discovery tree, checking flowing bridges as well as sources.
     * The caller checks the target itself, which may already be staged for replacement after a place hook.
     * A winding channel longer than a segment retains its cursor for the next tick.
     */
    private @Nullable BlockPos checkPathSegment(ServerLevel server, DrainPlan plan, BlockPos from,
                                                BlockPos anchor, Fluid fluid) {
        var pos = from.mutable();
        for (int step = 0; step < PATH_SEGMENT_LENGTH && !pos.equals(anchor); step++) {
            lastTickPathSteps++;
            int cell = cellIndex(pos.getX(), pos.getY(), pos.getZ());
            Direction parent = plan.parent(cell);
            if (parent == null) return null;
            pos.move(parent);
            if (!server.getWorldBorder().isWithinBounds(pos)) return null;
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return null;
            BlockState state = chunk.getBlockState(pos);
            if (!(state.getBlock() instanceof LiquidBlock) || !state.getFluidState().getType().isSame(fluid)) {
                return null;
            }
        }
        return pos.immutable();
    }

    /** Recheck both ends after event callbacks, including the whole route for normal lake geometries. */
    private boolean pathStillLive(ServerLevel server, DrainPlan plan, BlockPos target, BlockPos anchor, Fluid fluid) {
        return plan == drainPlan && (target.equals(anchor)
                || (liquidSource(server, anchor, fluid) != null && checkPathSegment(server, plan, target, anchor, fluid) != null));
    }

    /**
     * A paged max-heap orders sources as the bounded BFS finds them. No whole-lake sort, array growth
     * or copy is needed at scan completion. One byte per visited cell records the direction back to
     * the intake, with zero meaning unseen and -1 marking the root. Both stores allocate pages lazily.
     */
    private static final class DrainPlan {
        private static final int PAGE_SIZE = 1024;
        private static final int PAGE_COUNT = (SCAN_CELL_VOLUME + PAGE_SIZE - 1) / PAGE_SIZE;
        private final long[][] keys = new long[PAGE_COUNT][];
        private final byte[][] back = new byte[PAGE_COUNT][];
        private int size;
        private @Nullable BlockPos cursor;

        boolean visited(int cell) {
            byte[] page = back[cell / PAGE_SIZE];
            return page != null && page[cell % PAGE_SIZE] != 0;
        }

        void visit(int cell, @Nullable Direction parent) {
            int page = cell / PAGE_SIZE;
            if (back[page] == null) back[page] = new byte[PAGE_SIZE];
            back[page][cell % PAGE_SIZE] = (byte) (parent == null ? -1 : parent.ordinal() + 1);
        }

        @Nullable Direction parent(int cell) {
            if (cell < 0 || !visited(cell)) return null;
            int value = back[cell / PAGE_SIZE][cell % PAGE_SIZE];
            return value > 0 ? SCAN_DIRECTIONS[value - 1] : null;
        }

        boolean empty() { return size == 0; }
        long peek() { return get(0); }
        private long get(int i) { return keys[i / PAGE_SIZE][i % PAGE_SIZE]; }
        private void set(int i, long key) { keys[i / PAGE_SIZE][i % PAGE_SIZE] = key; }

        void add(long key) {
            int i = size++;
            if (i % PAGE_SIZE == 0) keys[i / PAGE_SIZE] = new long[PAGE_SIZE];
            while (i > 0) {
                int parent = (i - 1) / 2;
                if (get(parent) >= key) break;
                set(i, get(parent));
                i = parent;
            }
            set(i, key);
        }

        void remove() {
            long last = get(--size);
            int i = 0;
            while (i < size / 2) {
                int child = 2 * i + 1;
                if (child + 1 < size && get(child + 1) > get(child)) child++;
                if (get(child) <= last) break;
                set(i, get(child));
                i = child;
            }
            if (size > 0) set(i, last);
            if (size % PAGE_SIZE == 0) keys[size / PAGE_SIZE] = null;
        }
    }

    /**
     * Finds the next genuine matching {@link LiquidBlock} source strictly beneath {@code currentAnchor} along the
     * pump's vertical intake shaft within {@link #MAX_INTAKE_DEPTH}, passing only through air and non-source flowing
     * fluid (matching {@link #resolveIntakeAnchor}). Returns {@code null} when no valid follow-up vertical anchor
     * exists (e.g. flowing fluid over stone or at depth 64/65).
     */
    private @Nullable BlockPos resolveNextVerticalAnchor(ServerLevel server, BlockPos currentAnchor, Fluid fluidType) {
        int x = worldPosition.getX();
        int z = worldPosition.getZ();
        if (currentAnchor.getX() != x || currentAnchor.getZ() != z) return null;
        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return null;
        int minIntakeY = Math.max(server.getMinY(), worldPosition.getY() - MAX_INTAKE_DEPTH);
        for (int y = currentAnchor.getY() - 1; y >= minIntakeY; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!server.getWorldBorder().isWithinBounds(pos)) break;
            BlockState st = chunk.getBlockState(pos);
            FluidState fs = st.getFluidState();
            if (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && fs.isSource()) {
                return fs.getType().isSame(fluidType) ? pos : null;
            }
            if (st.isAir() || (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && !fs.isSource())) {
                continue;
            }
            break;
        }
        return null;
    }

    private void startIncrementalScan(ServerLevel server, BlockPos start, Fluid fluidType) {
        invalidateScanCache();
        cachedAnchor = start.immutable();
        cachedFluid = fluidType;
        scanMinY = Math.max(server.getMinY(), start.getY() - MAX_SCAN_DEPTH);
        scanMaxY = worldPosition.getY() - 1;
        var startChunk = server.getChunkSource().getChunkNow(start.getX() >> 4, start.getZ() >> 4);
        if (startChunk == null) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        BlockState startState = startChunk.getBlockState(start);
        FluidState startFs = startState.getFluidState();
        if (!(startState.getBlock() instanceof LiquidBlock)
                || startFs.isEmpty()
                || !startFs.getType().isSame(fluidType)
                || !startFs.isSource()) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        // Phase 1 (ONLY when a genuine matching follow-up source exists along the vertical intake line within MAX_INTAKE_DEPTH):
        // mark the lower region at y <= nextAnchor.y reachable from nextAnchor so upper layers drain top-down without
        // ever deferring pools that lack a valid future vertical anchor (e.g. flowing fluid over stone or depth 64/65).
        BlockPos nextAnchor = resolveNextVerticalAnchor(server, start, fluidType);
        if (nextAnchor != null) {
            int nextCell = cellIndex(nextAnchor.getX(), nextAnchor.getY(), nextAnchor.getZ());
            if (nextCell >= 0) {
                scanLowerMaxY = nextAnchor.getY();
                scanLowerProtected = new java.util.BitSet(SCAN_CELL_VOLUME);
                scanLowerProtected.set(nextCell);
                enqueueScanNode(nextCell, 0);
                scanPhase = ScanPhase.LOWER_REACHABLE;
                return;
            }
        }
        beginMainSpanningPhase(start);
    }

    private void beginMainSpanningPhase(BlockPos start) {
        scanQueueHead = 0;
        scanQueueTail = 0;
        int startCell = cellIndex(start.getX(), start.getY(), start.getZ());
        if (startCell < 0) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        drainPlan = new DrainPlan();
        drainPlan.visit(startCell, null);
        enqueueScanNode(startCell, 0);
        drainPlan.add(packTargetKey(0, startCell));
        scanPhase = ScanPhase.MAIN_SPANNING;
    }

    private void advanceIncrementalScan(ServerLevel server) {
        if (scanPhase == ScanPhase.COMPLETE || scanPhase == ScanPhase.IDLE
                || cachedAnchor == null || cachedFluid == null) {
            return;
        }
        BlockPos start = cachedAnchor;
        Fluid fluidType = cachedFluid;
        int maxRadiusSq = MAX_SCAN_RADIUS * MAX_SCAN_RADIUS;
        int px = worldPosition.getX();
        int pz = worldPosition.getZ();

        // Phase 1: discover fluid at y <= scanLowerMaxY reachable from nextAnchor (counted against the single tick budget).
        if (scanPhase == ScanPhase.LOWER_REACHABLE) {
            int lowerMaxY = scanLowerMaxY;
            while (lastTickScanExpansions < SCAN_BUDGET_PER_TICK && scanQueueCells != null && scanQueueHead < scanQueueTail) {
                int curCell = scanQueueCells[scanQueueHead++];
                lastTickScanExpansions++;
                BlockPos cur = posFromCell(curCell);
                for (Direction d : SCAN_DIRECTIONS) {
                    int nx = cur.getX() + d.getStepX();
                    int ny = cur.getY() + d.getStepY();
                    int nz = cur.getZ() + d.getStepZ();
                    if (ny < scanMinY || ny > lowerMaxY) continue;
                    int dx = nx - px;
                    int dz = nz - pz;
                    if (dx * dx + dz * dz > maxRadiusSq) continue;
                    int nxtCell = cellIndex(nx, ny, nz);
                    if (nxtCell < 0 || scanLowerProtected == null || scanLowerProtected.get(nxtCell)) continue;
                    var nxtChunk = server.getChunkSource().getChunkNow(nx >> 4, nz >> 4);
                    if (nxtChunk == null) continue;
                    BlockState ns = nxtChunk.getBlockState(new BlockPos(nx, ny, nz));
                    FluidState nfs = ns.getFluidState();
                    if (ns.getBlock() instanceof LiquidBlock && !nfs.isEmpty() && nfs.getType().isSame(fluidType)) {
                        scanLowerProtected.set(nxtCell);
                        enqueueScanNode(nxtCell, 0);
                    }
                }
            }
            if (scanQueueCells == null || scanQueueHead >= scanQueueTail) {
                beginMainSpanningPhase(start);
            } else {
                return;
            }
        }

        // Phase 2: BFS spanning tree from anchor avoiding lowerProtected (all remaining budget this tick).
        if (scanPhase == ScanPhase.MAIN_SPANNING) {
            while (lastTickScanExpansions < SCAN_BUDGET_PER_TICK && scanQueueCells != null && scanQueueDists != null && scanQueueHead < scanQueueTail) {
                int curCell = scanQueueCells[scanQueueHead];
                int curDist = scanQueueDists[scanQueueHead];
                scanQueueHead++;
                lastTickScanExpansions++;
                BlockPos cur = posFromCell(curCell);
                int nextDist = curDist + 1;
                for (Direction d : SCAN_DIRECTIONS) {
                    int nx = cur.getX() + d.getStepX();
                    int ny = cur.getY() + d.getStepY();
                    int nz = cur.getZ() + d.getStepZ();
                    if (ny < scanMinY || ny > scanMaxY) continue;
                    int dx = nx - px;
                    int dz = nz - pz;
                    if (dx * dx + dz * dz > maxRadiusSq) continue;
                    int nxtCell = cellIndex(nx, ny, nz);
                    if (nxtCell < 0 || drainPlan == null || drainPlan.visited(nxtCell)) continue;
                    if (scanLowerProtected != null && scanLowerProtected.get(nxtCell)) continue;
                    var nxtChunk = server.getChunkSource().getChunkNow(nx >> 4, nz >> 4);
                    if (nxtChunk == null) continue;
                    BlockState ns = nxtChunk.getBlockState(new BlockPos(nx, ny, nz));
                    FluidState nfs = ns.getFluidState();
                    if (ns.getBlock() instanceof LiquidBlock && !nfs.isEmpty() && nfs.getType().isSame(fluidType)) {
                        drainPlan.visit(nxtCell, d.getOpposite());
                        enqueueScanNode(nxtCell, nextDist);
                        if (nfs.isSource()) {
                            drainPlan.add(packTargetKey(nextDist, nxtCell));
                        }
                    }
                }
            }
            if (scanQueueCells == null || scanQueueHead >= scanQueueTail) {
                // Retain only the ordered targets and the parent directions for live path checks.
                scanLowerProtected = null;
                scanQueueCells = null;
                scanQueueDists = null;
                scanQueueHead = 0;
                scanQueueTail = 0;
                scanPhase = ScanPhase.COMPLETE;
            }
        }
    }

    /**
     * Strictly verifies whether {@code below} belongs to a full 2x2 square of genuine water {@link LiquidBlock} sources.
     * Returns {@link InfiniteWaterCheck#UNLOADED_WAIT} if no complete loaded 2x2 is found but at least one candidate
     * square crosses into an unloaded chunk (so edge water pools are never wrongly drained).
     */
    private static InfiniteWaterCheck checkInfiniteWater(ServerLevel server, BlockPos below, Fluid fluidType) {
        if (fluidType != Fluids.WATER) return InfiniteWaterCheck.NOT_INFINITE;
        boolean sawUnloaded = false;
        int bx = below.getX(), by = below.getY(), bz = below.getZ();
        for (int ox = -1; ox <= 0; ox++) {
            for (int oz = -1; oz <= 0; oz++) {
                boolean squareComplete = true;
                boolean squareUnloaded = false;
                for (int dx = 0; dx <= 1 && squareComplete; dx++) {
                    for (int dz = 0; dz <= 1; dz++) {
                        int x = bx + ox + dx;
                        int z = bz + oz + dz;
                        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
                        if (chunk == null) {
                            squareUnloaded = true;
                            squareComplete = false;
                            break;
                        }
                        BlockState st = chunk.getBlockState(new BlockPos(x, by, z));
                        FluidState fs = st.getFluidState();
                        if (!(st.getBlock() instanceof LiquidBlock) || fs.getType() != Fluids.WATER || !fs.isSource()) {
                            squareComplete = false;
                            break;
                        }
                    }
                }
                if (squareComplete) return InfiniteWaterCheck.CONFIRMED;
                if (squareUnloaded) sawUnloaded = true;
            }
        }
        return sawUnloaded ? InfiniteWaterCheck.UNLOADED_WAIT : InfiniteWaterCheck.NOT_INFINITE;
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

    private void setStatusAndActive(ServerLevel server, String key, boolean active) {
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
        if (locked()) { output.store(RAW, unsupportedData); return; }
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

    private static final Set<String> ITEM_ENTRY_KEYS = Set.of("Slot", "id", "count", "components");
    private static final Set<String> STANDALONE_ITEM_KEYS = Set.of("id", "count", "components");
    private static final Set<String> FLUID_ENTRY_KEYS = Set.of("id", "amount", "components");

    private static boolean isStrictIntTag(net.minecraft.nbt.@Nullable Tag tag) {
        return tag instanceof ByteTag || tag instanceof net.minecraft.nbt.ShortTag || tag instanceof IntTag;
    }

    /**
     * Strictly decodes a standalone serialized {@link ItemStack} compound without letting {@code ItemStack.CODEC}'s
     * {@code intRange(1,99).orElse(1)} silently turn invalid raw counts ({@code -1}, {@code 0}, {@code 100}) into {@code 1},
     * and without dropping unknown fields or accepting unregistered/air IDs.
     */
    static @Nullable ItemStack parseStrictItemStack(CompoundTag itemTag, HolderLookup.Provider registries, int maxPerSlot) {
        if (itemTag.isEmpty()) return null;
        for (String key : itemTag.keySet()) {
            if (!STANDALONE_ITEM_KEYS.contains(key)) return null;
        }
        int expectedCount = 1;
        if (itemTag.contains("count")) {
            if (!isStrictIntTag(itemTag.get("count"))) return null;
            expectedCount = ((net.minecraft.nbt.NumericTag) itemTag.get("count")).intValue();
            if (expectedCount < 1 || expectedCount > Math.min(99, maxPerSlot)) return null;
        }
        if (!(itemTag.get("id") instanceof StringTag idTag)) return null;
        Identifier itemId = Identifier.tryParse(idTag.value());
        if (itemId == null || !BuiltInRegistries.ITEM.containsKey(itemId)
                || BuiltInRegistries.ITEM.getValue(itemId) == net.minecraft.world.item.Items.AIR) {
            return null;
        }
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var parsed = ItemStack.CODEC.parse(ops, itemTag);
        if (parsed.isError()) return null;
        ItemStack stack = parsed.getOrThrow();
        if (stack.isEmpty() || stack.getCount() != expectedCount
                || stack.getCount() > Math.min(maxPerSlot, stack.getMaxStackSize())) {
            return null;
        }
        return stack;
    }

    /**
     * Strictly decodes a ContainerHelper {@code "Items"} list into a fresh slot list without silently dropping
     * unknown items, unknown entry fields, ignoring out-of-range slots, or overwriting duplicate slot numbers.
     * Returns {@code null} on any malformed, duplicate, unregistered, oversized, or disallowed entry so the caller keeps raw NBT locked.
     */
    static @Nullable NonNullList<ItemStack> parseStrictContainerItems(
            CompoundTag raw, HolderLookup.Provider registries, int slotCount, int maxPerSlot,
            java.util.function.BiPredicate<Integer, ItemStack> validator) {
        NonNullList<ItemStack> out = NonNullList.withSize(slotCount, ItemStack.EMPTY);
        if (!raw.contains("Items")) return out;
        if (!(raw.get("Items") instanceof ListTag listTag)) return null;
        boolean[] seen = new boolean[slotCount];
        for (var tag : listTag) {
            if (!(tag instanceof CompoundTag entry)) return null;
            for (String key : entry.keySet()) {
                if (!ITEM_ENTRY_KEYS.contains(key)) return null;
            }
            if (!isStrictIntTag(entry.get("Slot"))) return null;
            int slot = ((net.minecraft.nbt.NumericTag) entry.get("Slot")).intValue();
            if (slot < 0 || slot >= slotCount || seen[slot]) return null;
            seen[slot] = true;
            CompoundTag itemTag = entry.copy();
            itemTag.remove("Slot");
            ItemStack stack = parseStrictItemStack(itemTag, registries, maxPerSlot);
            if (stack == null || !validator.test(slot, stack)) {
                return null;
            }
            out.set(slot, stack);
        }
        return out;
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        CompoundTag raw = input.read(RAW).orElseGet(CompoundTag::new);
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
        invalidateScanCache();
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
                if (!isStrictIntTag(entry.get("amount"))) return;
                if (!(entry.get("id") instanceof StringTag idTag)) return;
                Identifier fid = Identifier.tryParse(idTag.value());
                if (fid == null || !BuiltInRegistries.FLUID.containsKey(fid)
                        || BuiltInRegistries.FLUID.getValue(fid) == Fluids.EMPTY) {
                    return;
                }
                var ops = input.lookup().createSerializationContext(NbtOps.INSTANCE);
                var parsed = net.neoforged.neoforge.fluids.FluidStack.OPTIONAL_CODEC.parse(ops, entry);
                if (parsed.isError()) return;
                var fs = parsed.getOrThrow();
                if (fs.isEmpty() || fs.getAmount() <= 0 || fs.getAmount() > TANK_CAPACITY) return;
                loadedFluid = FluidResource.of(fs);
                loadedFluidAmount = fs.getAmount();
            }
        }

        // Strictly validate upgrade slots BEFORE clearing unsupportedData (never silently drops unknown/corrupt/duplicate entries).
        NonNullList<ItemStack> loadedUpgrades = parseStrictContainerItems(
                raw, input.lookup(), SLOT_COUNT, MachineEnergyPolicy.MAX_UPGRADES,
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
