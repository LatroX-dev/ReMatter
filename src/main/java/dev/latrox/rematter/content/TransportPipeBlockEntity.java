package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.EnumMap;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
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
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.model.data.ModelProperty;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Block entity for ReMatter Fluid Pipes & Gas Pipes.
 * Stores per-side Wrench overrides (AUTO / EXTRACT / INSERT / DISABLED), packed visual arm modes for ModelData,
 * transactional per-tick throughput budgets, transactional round-robin cursor, active extraction tick,
 * and security-aware synced live fluid display for clear-glass Fluid Pipes.
 */
public final class TransportPipeBlockEntity extends BlockEntity {
    public static final int SCHEMA = 1;
    public static final ModelProperty<Integer> SIDES_DATA = new ModelProperty<>();
    private static final int DISPLAY_HOLD_TICKS = 40;
    private static final int ARM_REFRESH_PERIOD_TICKS = 10;

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of("schema", "owner", "security", "side_overrides", "connectors");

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

    private record BudgetSnapshot(long tick, long spent) {}

    private static final int PRIORITY_BUCKETS = PipeConnectorConfig.MAX_PRIORITY - PipeConnectorConfig.MIN_PRIORITY + 1;

    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private final EnumMap<Direction, PipeSideOverride> overrides = defaultOverrides();
    private final EnumMap<Direction, PipeConnectorConfig> connectors = defaultConnectors();
    private final EnumMap<Direction, PipeConnectionMode> computedModes = defaultComputedModes();
    private int packedModes;
    private final int[] roundRobinCursors = new int[Direction.values().length * PRIORITY_BUCKETS];
    private int extractSideCursor;
    private final int[] extractCandidateOffsets = new int[Direction.values().length];
    private long budgetTick = Long.MIN_VALUE;
    private long budgetSpent;
    private long nextArmRefreshTick = Long.MIN_VALUE;
    private long nextExtractTick = Long.MIN_VALUE;
    private int emptyExtractStreak;

    private FluidResource displayFluid = FluidResource.EMPTY;
    private int displayFluidAge;
    private FluidResource lastSyncedDisplayFluid = FluidResource.EMPTY;

    private ItemResource displayItem = ItemResource.EMPTY;
    private int displayItemAge;
    private @Nullable Direction displayFlowFrom;
    private @Nullable Direction displayFlowTo;
    private int displayFlowHop;
    private ItemResource lastSyncedDisplayItem = ItemResource.EMPTY;
    private int lastSyncedFlowKey = Integer.MIN_VALUE;

    private final SnapshotJournal<BudgetSnapshot> budgetJournal = new SnapshotJournal<>() {
        @Override protected BudgetSnapshot createSnapshot() { return new BudgetSnapshot(budgetTick, budgetSpent); }
        @Override protected void revertToSnapshot(BudgetSnapshot snapshot) {
            budgetTick = snapshot.tick();
            budgetSpent = snapshot.spent();
        }
    };

    private final SnapshotJournal<int[]> cursorJournal = new SnapshotJournal<>() {
        @Override protected int[] createSnapshot() { return roundRobinCursors.clone(); }
        @Override protected void revertToSnapshot(int[] snapshot) {
            System.arraycopy(snapshot, 0, roundRobinCursors, 0, roundRobinCursors.length);
        }
    };

    private final SnapshotJournal<Integer> extractSideCursorJournal = new SnapshotJournal<>() {
        @Override protected Integer createSnapshot() { return extractSideCursor; }
        @Override protected void revertToSnapshot(Integer snapshot) { extractSideCursor = snapshot; }
    };

    private static EnumMap<Direction, PipeSideOverride> defaultOverrides() {
        var map = new EnumMap<Direction, PipeSideOverride>(Direction.class);
        for (Direction d : Direction.values()) map.put(d, PipeSideOverride.AUTO);
        return map;
    }

    private static EnumMap<Direction, PipeConnectorConfig> defaultConnectors() {
        var map = new EnumMap<Direction, PipeConnectorConfig>(Direction.class);
        for (Direction d : Direction.values()) map.put(d, PipeConnectorConfig.DEFAULT);
        return map;
    }

    private static EnumMap<Direction, PipeConnectionMode> defaultComputedModes() {
        var map = new EnumMap<Direction, PipeConnectionMode>(Direction.class);
        for (Direction d : Direction.values()) map.put(d, PipeConnectionMode.NONE);
        return map;
    }

    public TransportPipeBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.TRANSPORT_PIPE_ENTITY.get(), pos, state);
        syncModesFromState(state);
    }

    private void syncModesFromState(BlockState state) {
        if (!(state.getBlock() instanceof TransportPipeBlock)) return;
        int packed = 0;
        for (Direction d : Direction.values()) {
            PipeConnectionMode m = TransportPipeBlock.isConnected(state, d) ? PipeConnectionMode.PIPE : PipeConnectionMode.NONE;
            computedModes.put(d, m);
            packed |= (m.ordinal() & 7) << (d.ordinal() * 3);
        }
        packedModes = packed;
    }

    public static PipeConnectionMode unpackMode(int packed, Direction dir) {
        int ord = (packed >>> (dir.ordinal() * 3)) & 7;
        PipeConnectionMode[] vals = PipeConnectionMode.values();
        return ord >= 0 && ord < vals.length ? vals[ord] : PipeConnectionMode.NONE;
    }

    public static int packModes(EnumMap<Direction, PipeConnectionMode> modes) {
        int packed = 0;
        for (Direction d : Direction.values()) {
            PipeConnectionMode m = modes.getOrDefault(d, PipeConnectionMode.NONE);
            packed |= (m.ordinal() & 7) << (d.ordinal() * 3);
        }
        return packed;
    }

    public PipeMedium medium() {
        return getBlockState().getBlock() instanceof TransportPipeBlock b ? b.medium() : PipeMedium.FLUID;
    }

    public PipeTier tier() {
        return getBlockState().getBlock() instanceof TransportPipeBlock b ? b.tier() : PipeTier.BASIC;
    }

    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public FluidResource displayFluid() { return displayFluid; }
    public ItemResource displayItem() { return displayItem; }
    public int packedModes() { return packedModes; }

    public PipeConnectionMode modeOn(Direction dir) {
        return computedModes.getOrDefault(dir, PipeConnectionMode.NONE);
    }

    public PipeSideOverride sideOverride(Direction dir) {
        return overrides.getOrDefault(dir, PipeSideOverride.AUTO);
    }

    boolean updateComputedModes(EnumMap<Direction, PipeConnectionMode> next) {
        int nextPacked = packModes(next);
        if (nextPacked == packedModes) return false;
        computedModes.clear();
        computedModes.putAll(next);
        packedModes = nextPacked;
        wakeExtract();
        return true;
    }

    void wakeExtract() {
        emptyExtractStreak = 0;
        nextExtractTick = Long.MIN_VALUE;
    }

    public boolean networkLive() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return false;
        if (owner == null && securityMode != SecurityMode.PUBLIC) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    private long maxBudgetPerTick() {
        return medium() == PipeMedium.ITEM ? tier().itemBatchSize() : tier().ratePerTick();
    }

    private long budgetWindowTicks() {
        return medium() == PipeMedium.ITEM ? Math.max(1L, tier().itemIntervalTicks()) : 1L;
    }

    /**
     * Live remaining throughput budget for this physical pipe node (in mB, internal u, or items per cycle).
     * For Item Pipes, enforces the exact tier interval window across pull, push, and transit hops independently
     * of idle extract backoff.
     */
    public long remainingBudget(long gameTick) {
        if (!networkLive()) return 0L;
        long rate = maxBudgetPerTick();
        long window = budgetWindowTicks();
        boolean inWindow = budgetTick != Long.MIN_VALUE && gameTick >= budgetTick && (gameTick - budgetTick) < window;
        long spent = inWindow ? budgetSpent : 0L;
        return Math.max(0L, rate - spent);
    }

    /** Reserves {@code amount} from this pipe's shared cycle budget inside {@code tx} (rolls back cycle start & spent on abort). */
    public void reserveBudget(long gameTick, long amount, TransactionContext tx) {
        if (amount <= 0L) return;
        budgetJournal.updateSnapshots(tx);
        long window = budgetWindowTicks();
        boolean inWindow = budgetTick != Long.MIN_VALUE && gameTick >= budgetTick && (gameTick - budgetTick) < window;
        if (!inWindow) {
            budgetTick = gameTick;
            budgetSpent = 0L;
        }
        budgetSpent = Math.min(maxBudgetPerTick(), budgetSpent + amount);
    }

    private static int cursorSlot(@Nullable Direction side, int priority) {
        int d = side == null ? 0 : side.ordinal();
        int p = Math.clamp(priority, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY)
                - PipeConnectorConfig.MIN_PRIORITY;
        return d * PRIORITY_BUCKETS + p;
    }

    public int peekRoundRobinIndex(int size) {
        return peekRoundRobinIndex(Direction.NORTH, 0, size);
    }

    public int peekRoundRobinIndex(@Nullable Direction side, int priority, int size) {
        return size <= 0 ? 0 : Math.floorMod(roundRobinCursors[cursorSlot(side, priority)], size);
    }

    /** Advances round-robin cursor transactionally so aborted simulations never shift target order. */
    public void advanceRoundRobin(int size, TransactionContext tx) {
        if (size <= 0) return;
        setRoundRobinNextIndex(Direction.NORTH, 0, (peekRoundRobinIndex(Direction.NORTH, 0, size) + 1) % size, size, tx);
    }

    /** Sets the next round-robin index transactionally (successor of the actually served sink). */
    public void setRoundRobinNextIndex(int nextIndex, int size, TransactionContext tx) {
        setRoundRobinNextIndex(Direction.NORTH, 0, nextIndex, size, tx);
    }

    /** Sets the next round-robin index for a specific entry side and destination priority tier transactionally. */
    public void setRoundRobinNextIndex(@Nullable Direction side, int priority, int nextIndex, int size, TransactionContext tx) {
        if (size <= 0) return;
        cursorJournal.updateSnapshots(tx);
        roundRobinCursors[cursorSlot(side, priority)] = Math.floorMod(nextIndex, size);
    }

    /** Transport Pipes have no comparator output signal; mark the loaded chunk dirty without triggering comparator neighbor walks. */
    @Override public void setChanged() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            super.setChanged();
        }
    }

    public int peekExtractSideIndex() {
        return Math.floorMod(extractSideCursor, Direction.values().length);
    }

    public void setExtractSideNextIndex(int nextSideIndex, TransactionContext tx) {
        extractSideCursorJournal.updateSnapshots(tx);
        extractSideCursor = Math.floorMod(nextSideIndex, Direction.values().length);
    }

    public int extractCandidateOffset(Direction side) {
        return extractCandidateOffsets[side.ordinal()];
    }

    public void advanceExtractCandidateOffset(Direction side, int delta) {
        if (delta <= 0) return;
        int idx = side.ordinal();
        long next = (long) extractCandidateOffsets[idx] + delta;
        extractCandidateOffsets[idx] = next > Integer.MAX_VALUE ? 0 : (int) next;
    }

    public boolean canAccess(Player player) {
        if (locked()) return false;
        if (owner == null && securityMode != SecurityMode.PUBLIC) return false;
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean canRemove(Player player) {
        return !locked() && !player.isSpectator() && canAccess(player);
    }

    public boolean canManageSecurity(Player player) {
        if (locked()) return false;
        if (owner == null && securityMode != SecurityMode.PUBLIC) return false;
        return MachineAccess.canManage(owner, player);
    }

    public void placedBy(@Nullable LivingEntity placer) {
        if (locked()) return;
        UUID next = placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null;
        if (!Objects.equals(owner, next)) {
            owner = next;
            setChanged();
        }
        if (securityMode == SecurityMode.PUBLIC && owner != null) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!(level instanceof ServerLevel server) || locked() || player.isSpectator()
                || !canManageSecurity(player) || !server.mayInteract(player, worldPosition) || next == null) return false;
        if (next != SecurityMode.PUBLIC && owner == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        setChanged();
        if (securityMode != SecurityMode.PUBLIC) {
            if (!displayFluid.isEmpty()) {
                displayFluid = FluidResource.EMPTY;
                displayFluidAge = 0;
            }
            if (!displayItem.isEmpty()) {
                displayItem = ItemResource.EMPTY;
                displayItemAge = 0;
            }
        }
        lastSyncedDisplayFluid = FluidResource.EMPTY;
        lastSyncedDisplayItem = ItemResource.EMPTY;
        TransportPipeBlock.refreshPipe(server, worldPosition);
        TransportPipeBlock.refreshAround(server, worldPosition);
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        server.invalidateCapabilities(worldPosition);
        return true;
    }

    public boolean stillValid(Player player) {
        return !locked() && networkLive() && canAccess(player) && Container.stillValidBlockEntity(this, player);
    }

    public boolean interact(Player player) {
        if (locked()) {
            if (!player.level().isClientSide()) {
                player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
            }
            return false;
        }
        if (owner == null && securityMode != SecurityMode.PUBLIC) {
            if (!player.level().isClientSide()) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
            }
            return false;
        }
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            owner = player.getUUID();
            setChanged();
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    public PipeConnectorConfig connectorConfig(Direction dir) {
        if (locked() || dir == null) return PipeConnectorConfig.DEFAULT;
        return connectors.getOrDefault(dir, PipeConnectorConfig.DEFAULT);
    }

    public boolean connectorRedstoneAllows(ServerLevel server, Direction dir) {
        if (locked() || dir == null) return false;
        RedstoneMode mode = connectorConfig(dir).redstoneMode();
        if (mode == RedstoneMode.IGNORED) return true;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return mode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    public boolean isRedstoneRegionLoaded(ServerLevel server) {
        return PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition);
    }

    public boolean hasLiveRedstoneSignal(ServerLevel server) {
        return isRedstoneRegionLoaded(server) && server.hasNeighborSignal(worldPosition);
    }

    /** 6-bit mask (Direction ordinal) of loaded neighbors that are same-medium Pipes or Pipe Valves (conduit links). */
    public int conduitNeighborMask(ServerLevel server) {
        int mask = 0;
        for (Direction d : Direction.values()) {
            BlockPos adjPos = worldPosition.relative(d);
            if (!TransportPipeBlock.isChunkLoaded(server, adjPos)) continue;
            BlockState adjState = server.getBlockState(adjPos);
            if ((adjState.getBlock() instanceof TransportPipeBlock adjPipe && adjPipe.medium() == medium())
                    || adjState.getBlock() instanceof PipeValveBlock) {
                mask |= (1 << d.ordinal());
            }
        }
        return mask;
    }

    /**
     * Re-evaluates live, chunk-safe whether {@code dir} currently faces a real loaded transfer endpoint
     * matching this pipe's medium and security context — strictly excluding unloaded chunks, air,
     * all TransportPipes (of any medium), PipeValves, and MatterLevelEmitters.
     * When {@code ignoreLocalDisable} is true, a locally DISABLED side still returns true iff the live
     * neighbor is a valid re-enableable transfer endpoint.
     */
    public boolean isLiveDeviceEndpoint(ServerLevel server, Direction dir, boolean ignoreLocalDisable) {
        if (locked() || dir == null || !networkLive()) return false;
        if (!ignoreLocalDisable && sideOverride(dir) == PipeSideOverride.DISABLED) return false;
        BlockPos adjPos = worldPosition.relative(dir);
        if (!TransportPipeBlock.isChunkLoaded(server, adjPos)) return false;
        BlockState adjState = server.getBlockState(adjPos);
        if (adjState.isAir()) return false;
        Block adjBlock = adjState.getBlock();
        if (adjBlock instanceof TransportPipeBlock || adjBlock instanceof PipeValveBlock
                || adjBlock instanceof MatterLevelEmitterBlock) {
            return false;
        }
        if (!(getBlockState().getBlock() instanceof TransportPipeBlock pipeBlock)) return false;
        return pipeBlock.isValidEndpoint(server, adjPos, adjState, dir.getOpposite(), owner, securityMode);
    }

    /** 6-bit mask (Direction ordinal) of sides facing a live loaded transfer endpoint (including locally DISABLED re-enableable devices). */
    public int deviceEndpointMask(ServerLevel server) {
        int mask = 0;
        for (Direction d : Direction.values()) {
            if (isLiveDeviceEndpoint(server, d, true)) {
                mask |= (1 << d.ordinal());
            }
        }
        return mask;
    }

    public boolean connectorAllowsResource(Direction dir, @Nullable Identifier primaryId, @Nullable Identifier secondaryId) {
        if (locked() || dir == null) return false;
        return connectorConfig(dir).allowsResource(primaryId, secondaryId);
    }

    public boolean setConnectorConfig(Player actor, Direction dir, PipeSideOverride nextOverride, PipeConnectorConfig nextConfig) {
        if (!(level instanceof ServerLevel server) || locked() || dir == null || nextOverride == null || nextConfig == null
                || actor.isSpectator() || !canAccess(actor) || !server.mayInteract(actor, worldPosition)) {
            return false;
        }
        PipeSideOverride effectiveOverride = nextOverride;
        BlockPos adjPos = worldPosition.relative(dir);
        boolean pipeNeighbor = false;
        boolean conduitNeighbor = false;
        TransportPipeBlockEntity adjPipeBe = null;
        if (TransportPipeBlock.isChunkLoaded(server, adjPos)) {
            BlockState adjState = server.getBlockState(adjPos);
            if (adjState.getBlock() instanceof TransportPipeBlock adjPipe && adjPipe.medium() == medium()) {
                pipeNeighbor = true;
                conduitNeighbor = true;
                adjPipeBe = server.getBlockEntity(adjPos) instanceof TransportPipeBlockEntity p ? p : null;
                if (effectiveOverride == PipeSideOverride.EXTRACT || effectiveOverride == PipeSideOverride.INSERT) {
                    effectiveOverride = PipeSideOverride.AUTO;
                }
            } else if (adjState.getBlock() instanceof PipeValveBlock) {
                conduitNeighbor = true;
                if (effectiveOverride == PipeSideOverride.EXTRACT || effectiveOverride == PipeSideOverride.INSERT) {
                    effectiveOverride = PipeSideOverride.AUTO;
                }
            }
        }
        boolean changed = false;
        if (overrides.get(dir) != effectiveOverride) {
            overrides.put(dir, effectiveOverride);
            changed = true;
            if (pipeNeighbor && adjPipeBe != null && adjPipeBe.canAccess(actor) && server.mayInteract(actor, adjPos)) {
                adjPipeBe.setSideOverride(dir.getOpposite(), effectiveOverride == PipeSideOverride.DISABLED
                        ? PipeSideOverride.DISABLED : PipeSideOverride.AUTO);
            }
        }
        PipeConnectorConfig cleanCfg = conduitNeighbor ? PipeConnectorConfig.DEFAULT : nextConfig;
        if (!connectorConfig(dir).equals(cleanCfg)) {
            connectors.put(dir, cleanCfg);
            changed = true;
        }
        if (changed) {
            emptyExtractStreak = 0;
            nextExtractTick = Long.MIN_VALUE;
            setChanged();
            TransportPipeBlock.refreshPipe(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
            server.invalidateCapabilities(worldPosition);
        }
        return true;
    }

    public MenuProvider connectorMenuProvider(Direction initialSide) {
        Direction side = initialSide == null ? Direction.NORTH : initialSide;
        return new MenuProvider() {
            @Override public Component getDisplayName() {
                return Component.translatable("screen.rematter.pipe_connector.title",
                        getBlockState().getBlock().getName());
            }
            @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inv, Player player) {
                return !locked() && canAccess(player) ? new PipeConnectorMenu(id, inv, TransportPipeBlockEntity.this, side) : null;
            }
        };
    }

    public void writeConnectorMenuInit(RegistryFriendlyByteBuf buf, Direction initialSide) {
        buf.writeBlockPos(worldPosition);
        buf.writeVarInt(medium().ordinal());
        buf.writeVarInt(tier().ordinal());
        buf.writeVarInt((initialSide == null ? Direction.NORTH : initialSide).ordinal());
        buf.writeBoolean(level instanceof ServerLevel sl && isRedstoneRegionLoaded(sl));
        buf.writeBoolean(level instanceof ServerLevel sl && hasLiveRedstoneSignal(sl));
        buf.writeVarInt(level instanceof ServerLevel sl ? conduitNeighborMask(sl) : 0);
        buf.writeVarInt(level instanceof ServerLevel sl ? deviceEndpointMask(sl) : 0);
        for (Direction d : Direction.values()) {
            buf.writeVarInt(sideOverride(d).ordinal());
            buf.writeVarInt(modeOn(d).ordinal());
            connectorConfig(d).encode(buf);
        }
    }

    public boolean cycleSideOverride(Player player, Direction dir, boolean forward) {
        if (!(level instanceof ServerLevel server) || player.isSpectator() || !canAccess(player)
                || !server.mayInteract(player, worldPosition)) return false;
        PipeSideOverride cur = sideOverride(dir);
        PipeSideOverride next = cur.step(forward);
        BlockPos adjPos = worldPosition.relative(dir);
        if (TransportPipeBlock.isChunkLoaded(server, adjPos)) {
            BlockState adjState = server.getBlockState(adjPos);
            if (adjState.getBlock() instanceof TransportPipeBlock adjPipe && adjPipe.medium() == medium()) {
                TransportPipeBlockEntity adjBe = server.getBlockEntity(adjPos) instanceof TransportPipeBlockEntity p ? p : null;
                boolean canTouchAdj = adjBe != null && adjBe.canAccess(player) && server.mayInteract(player, adjPos);
                boolean selfDisabled = cur == PipeSideOverride.DISABLED;
                boolean adjDisabled = canTouchAdj && adjBe.sideOverride(dir.getOpposite()) == PipeSideOverride.DISABLED;
                boolean nowDisabled = !(selfDisabled || adjDisabled);
                next = nowDisabled ? PipeSideOverride.DISABLED : PipeSideOverride.AUTO;
                boolean changed = setSideOverride(dir, next);
                if (canTouchAdj) {
                    changed |= adjBe.setSideOverride(dir.getOpposite(), next);
                }
                return changed;
            }
            if (adjState.getBlock() instanceof PipeValveBlock) {
                next = cur == PipeSideOverride.DISABLED ? PipeSideOverride.AUTO : PipeSideOverride.DISABLED;
            }
        }
        return setSideOverride(dir, next);
    }

    public boolean setSideOverride(Direction dir, PipeSideOverride next) {
        if (locked() || dir == null || next == null) return false;
        if (overrides.get(dir) == next) return false;
        overrides.put(dir, next);
        emptyExtractStreak = 0;
        nextExtractTick = Long.MIN_VALUE;
        setChanged();
        if (level instanceof ServerLevel server) {
            TransportPipeBlock.refreshPipe(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
            server.invalidateCapabilities(worldPosition);
        }
        return true;
    }

    public void markFluidFlow(FluidResource resource) {
        if (medium() != PipeMedium.FLUID || resource.isEmpty()) return;
        if (securityMode != SecurityMode.PUBLIC) {
            if (!displayFluid.isEmpty()) {
                displayFluid = FluidResource.EMPTY;
                syncDisplayFluid();
            }
            return;
        }
        displayFluidAge = DISPLAY_HOLD_TICKS;
        if (!displayFluid.equals(resource)) {
            displayFluid = resource;
            syncDisplayFluid();
        }
    }

    private void syncDisplayFluid() {
        if (!(level instanceof ServerLevel server)) return;
        FluidResource visible = securityMode == SecurityMode.PUBLIC ? displayFluid : FluidResource.EMPTY;
        if (!Objects.equals(visible, lastSyncedDisplayFluid)) {
            lastSyncedDisplayFluid = visible;
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public @Nullable Direction displayFlowFrom() { return displayFlowFrom; }
    public @Nullable Direction displayFlowTo() { return displayFlowTo; }
    public int displayFlowHop() { return displayFlowHop; }

    public static int packFlow(@Nullable Direction from, @Nullable Direction to, int hop) {
        int f = from == null ? 7 : from.ordinal();
        int t = to == null ? 7 : to.ordinal();
        return (f & 7) | ((t & 7) << 3) | ((hop & 0xFF) << 6);
    }

    private static @Nullable Direction unpackFlowDir(int packed, int shift) {
        int ord = (packed >>> shift) & 7;
        Direction[] dirs = Direction.values();
        return ord < dirs.length ? dirs[ord] : null;
    }

    public void markItemFlow(ItemResource resource) {
        markItemFlow(resource, null, null, 0);
    }

    public void markItemFlow(ItemResource resource, @Nullable Direction fromDir, @Nullable Direction toDir, int hopIndex) {
        if (medium() != PipeMedium.ITEM || resource.isEmpty()) return;
        if (securityMode != SecurityMode.PUBLIC) {
            if (!displayItem.isEmpty()) {
                displayItem = ItemResource.EMPTY;
                displayFlowFrom = null;
                displayFlowTo = null;
                displayFlowHop = 0;
                syncDisplayItem();
            }
            return;
        }
        ItemResource plain = ItemResource.of(resource.getItem());
        int clampedHop = hopIndex & 0xFF;
        displayItemAge = DISPLAY_HOLD_TICKS;
        boolean changed = !displayItem.equals(plain)
                || displayFlowFrom != fromDir
                || displayFlowTo != toDir
                || displayFlowHop != clampedHop;
        if (changed) {
            displayItem = plain;
            displayFlowFrom = fromDir;
            displayFlowTo = toDir;
            displayFlowHop = clampedHop;
            syncDisplayItem();
        }
    }

    private void syncDisplayItem() {
        if (!(level instanceof ServerLevel server)) return;
        ItemResource visible = securityMode == SecurityMode.PUBLIC ? displayItem : ItemResource.EMPTY;
        int flowKey = visible.isEmpty() ? -1 : packFlow(displayFlowFrom, displayFlowTo, displayFlowHop);
        if (!Objects.equals(visible, lastSyncedDisplayItem) || flowKey != lastSyncedFlowKey) {
            lastSyncedDisplayItem = visible;
            lastSyncedFlowKey = flowKey;
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (medium() != PipeMedium.FLUID || side == null || !networkLive()) return null;
        if (securityMode != SecurityMode.PUBLIC || sideOverride(side) == PipeSideOverride.DISABLED) return null;
        return PipeNetwork.pipeFluidPushHandler(this, side);
    }

    public @Nullable ResourceHandler<ItemResource> itemHandler(@Nullable Direction side) {
        if (medium() != PipeMedium.ITEM || side == null || !networkLive()) return null;
        if (securityMode != SecurityMode.PUBLIC || sideOverride(side) == PipeSideOverride.DISABLED) return null;
        return PipeNetwork.pipeItemPushHandler(this, side);
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }

    @Override public void setRemoved() {
        super.setRemoved();
    }

    public void serverTick() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;

        long now = server.getGameTime();
        if (nextArmRefreshTick == Long.MIN_VALUE) {
            nextArmRefreshTick = now + Math.floorMod(Long.hashCode(worldPosition.asLong()), ARM_REFRESH_PERIOD_TICKS);
        }
        if (now >= nextArmRefreshTick) {
            nextArmRefreshTick = now + ARM_REFRESH_PERIOD_TICKS;
            TransportPipeBlock.refreshPipe(server, worldPosition);
        }

        // Fade clear-glass Fluid/Item Pipe visuals cleanly after flow stops
        if (medium() == PipeMedium.FLUID && !displayFluid.isEmpty()) {
            if (securityMode != SecurityMode.PUBLIC || --displayFluidAge <= 0) {
                displayFluid = FluidResource.EMPTY;
                syncDisplayFluid();
            }
        } else if (medium() == PipeMedium.ITEM && !displayItem.isEmpty()) {
            if (securityMode != SecurityMode.PUBLIC || --displayItemAge <= 0) {
                displayItem = ItemResource.EMPTY;
                displayFlowFrom = null;
                displayFlowTo = null;
                displayFlowHop = 0;
                syncDisplayItem();
            }
        }

        // Only run extraction logic on pipes that currently have at least one EXTRACT arm!
        boolean hasExtract = false;
        for (Direction d : Direction.values()) {
            if (modeOn(d) == PipeConnectionMode.EXTRACT) {
                hasExtract = true;
                break;
            }
        }
        if (!hasExtract) return;

        if (nextExtractTick != Long.MIN_VALUE && now < nextExtractTick) return;
        if (remainingBudget(now) <= 0L) {
            // Waiting for the current item cycle window to finish is not an empty source:
            // resume cleanly on the exact tick the window opens without triggering idle backoff.
            if (budgetTick != Long.MIN_VALUE) {
                nextExtractTick = budgetTick + budgetWindowTicks();
            }
            return;
        }

        boolean moved = switch (medium()) {
            case FLUID -> PipeNetwork.tickFluidExtract(server, this);
            case GAS -> PipeNetwork.tickGasExtract(server, this);
            case ITEM -> PipeNetwork.tickItemExtract(server, this);
        };
        if (moved) {
            emptyExtractStreak = 0;
            nextExtractTick = medium() == PipeMedium.ITEM && tier().itemIntervalTicks() > 1
                    ? now + tier().itemIntervalTicks() : Long.MIN_VALUE;
        } else if (++emptyExtractStreak >= 4) {
            nextExtractTick = now + (medium() == PipeMedium.ITEM ? Math.max(4L, tier().itemIntervalTicks()) : 4L);
        }
    }

    @Override public ModelData getModelData() {
        return ModelData.of(SIDES_DATA, packedModes);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("sides", packedModes);
        if (securityMode == SecurityMode.PUBLIC && medium() == PipeMedium.FLUID && !displayFluid.isEmpty()) {
            Identifier id = BuiltInRegistries.FLUID.getKey(displayFluid.getFluid());
            if (id != null) tag.putString("display_fluid", id.toString());
        } else if (securityMode == SecurityMode.PUBLIC && medium() == PipeMedium.ITEM && !displayItem.isEmpty()) {
            Identifier id = BuiltInRegistries.ITEM.getKey(displayItem.getItem());
            if (id != null) {
                tag.putString("display_item", id.toString());
                tag.putInt("display_flow", packFlow(displayFlowFrom, displayFlowTo, displayFlowHop));
            }
        }
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int prevPacked = packedModes;
        int nextPacked = input.getIntOr("sides", -1);
        if (nextPacked >= 0) {
            packedModes = nextPacked;
            for (Direction d : Direction.values()) {
                computedModes.put(d, unpackMode(nextPacked, d));
            }
        }
        displayFluid = FluidResource.EMPTY;
        var raw = input.getString("display_fluid");
        if (raw.isPresent()) {
            Identifier id = Identifier.tryParse(raw.get());
            if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                Fluid fluid = BuiltInRegistries.FLUID.getValue(id);
                if (fluid != Fluids.EMPTY) displayFluid = FluidResource.of(fluid);
            }
        }
        displayItem = ItemResource.EMPTY;
        displayFlowFrom = null;
        displayFlowTo = null;
        displayFlowHop = 0;
        var rawItem = input.getString("display_item");
        if (rawItem.isPresent()) {
            Identifier id = Identifier.tryParse(rawItem.get());
            if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
                Item item = BuiltInRegistries.ITEM.getValue(id);
                if (item != Items.AIR) {
                    displayItem = ItemResource.of(item);
                    int packedFlow = input.getIntOr("display_flow", -1);
                    if (packedFlow >= 0) {
                        displayFlowFrom = unpackFlowDir(packedFlow, 0);
                        displayFlowTo = unpackFlowDir(packedFlow, 3);
                        displayFlowHop = (packedFlow >>> 6) & 0xFF;
                    }
                }
            }
        }
        if (prevPacked != packedModes) {
            requestModelDataUpdate();
            if (level != null && level.isClientSide()) {
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
            }
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (locked()) { output.store(RAW, unsupportedData); return; }
        output.putInt("schema", SCHEMA);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        int packed = 0;
        for (Direction d : Direction.values()) {
            packed |= (sideOverride(d).ordinal() & 3) << (d.ordinal() * 2);
        }
        if (packed != 0) output.putInt("side_overrides", packed);
        CompoundTag connTag = new CompoundTag();
        for (Direction d : Direction.values()) {
            PipeConnectorConfig cfg = connectors.getOrDefault(d, PipeConnectorConfig.DEFAULT);
            if (!cfg.isDefault()) {
                connTag.put(d.getName(), cfg.toTag());
            }
        }
        if (!connTag.isEmpty()) output.store("connectors", CompoundTag.CODEC, connTag);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        CompoundTag raw = input.read(RAW).orElseGet(CompoundTag::new);
        unsupportedData = raw;
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        overrides.clear();
        overrides.putAll(defaultOverrides());
        connectors.clear();
        connectors.putAll(defaultConnectors());
        nextArmRefreshTick = Long.MIN_VALUE;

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
        if (loadedSec != SecurityMode.PUBLIC && loadedOwner == null) return;

        int packed = 0;
        if (raw.contains("side_overrides")) {
            if (!(raw.get("side_overrides") instanceof IntTag)) return;
            packed = raw.getIntOr("side_overrides", -1);
            if ((packed & ~0xFFF) != 0) return;
        }

        EnumMap<Direction, PipeConnectorConfig> loadedConnectors = defaultConnectors();
        if (raw.contains("connectors")) {
            if (!(raw.get("connectors") instanceof CompoundTag connTag)) return;
            for (String key : connTag.keySet()) {
                Direction d = Direction.byName(key);
                if (d == null || !(connTag.get(key) instanceof CompoundTag entry)) return;
                PipeConnectorConfig parsed = PipeConnectorConfig.fromTagStrict(entry);
                if (parsed == null) return;
                loadedConnectors.put(d, parsed);
            }
        }

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        if (packed != 0) {
            for (Direction d : Direction.values()) {
                overrides.put(d, PipeSideOverride.byIndex((packed >>> (d.ordinal() * 2)) & 3));
            }
        }
        connectors.putAll(loadedConnectors);
    }
}
