package dev.latrox.rematter.content;

import java.util.EnumMap;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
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
    public static final ModelProperty<Integer> SIDES_DATA = new ModelProperty<>();
    private static final int DISPLAY_HOLD_TICKS = 40;
    private static final int ARM_REFRESH_PERIOD_TICKS = 10;

    private record BudgetSnapshot(long tick, long spent) {}

    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private final EnumMap<Direction, PipeSideOverride> overrides = defaultOverrides();
    private final EnumMap<Direction, PipeConnectionMode> computedModes = defaultComputedModes();
    private int packedModes;
    private int roundRobinCursor;
    private final int[] extractCandidateOffsets = new int[Direction.values().length];
    private long budgetTick = Long.MIN_VALUE;
    private long budgetSpent;
    private long nextArmRefreshTick = Long.MIN_VALUE;
    private long nextExtractTick = Long.MIN_VALUE;
    private int emptyExtractStreak;

    private FluidResource displayFluid = FluidResource.EMPTY;
    private int displayFluidAge;
    private FluidResource lastSyncedDisplayFluid = FluidResource.EMPTY;

    private final SnapshotJournal<BudgetSnapshot> budgetJournal = new SnapshotJournal<>() {
        @Override protected BudgetSnapshot createSnapshot() { return new BudgetSnapshot(budgetTick, budgetSpent); }
        @Override protected void revertToSnapshot(BudgetSnapshot snapshot) {
            budgetTick = snapshot.tick();
            budgetSpent = snapshot.spent();
        }
    };

    private final SnapshotJournal<Integer> cursorJournal = new SnapshotJournal<>() {
        @Override protected Integer createSnapshot() { return roundRobinCursor; }
        @Override protected void revertToSnapshot(Integer snapshot) { roundRobinCursor = snapshot; }
    };

    private static EnumMap<Direction, PipeSideOverride> defaultOverrides() {
        var map = new EnumMap<Direction, PipeSideOverride>(Direction.class);
        for (Direction d : Direction.values()) map.put(d, PipeSideOverride.AUTO);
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

    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public FluidResource displayFluid() { return displayFluid; }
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
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    /** Live remaining per-tick throughput budget for this physical pipe node (in mB or internal u). */
    public long remainingBudget(long gameTick) {
        if (!networkLive()) return 0L;
        long rate = tier().ratePerTick();
        long spent = budgetTick == gameTick ? budgetSpent : 0L;
        return Math.max(0L, rate - spent);
    }

    /** Reserves {@code amount} from this pipe's shared tick budget inside {@code tx} (rolls back on abort). */
    public void reserveBudget(long gameTick, long amount, TransactionContext tx) {
        if (amount <= 0L) return;
        budgetJournal.updateSnapshots(tx);
        if (budgetTick != gameTick) {
            budgetTick = gameTick;
            budgetSpent = 0L;
        }
        budgetSpent = Math.min(tier().ratePerTick(), budgetSpent + amount);
    }

    public int peekRoundRobinIndex(int size) {
        return size <= 0 ? 0 : Math.floorMod(roundRobinCursor, size);
    }

    /** Advances round-robin cursor transactionally so aborted simulations never shift target order. */
    public void advanceRoundRobin(int size, TransactionContext tx) {
        if (size <= 0) return;
        cursorJournal.updateSnapshots(tx);
        roundRobinCursor = (Math.floorMod(roundRobinCursor, size) + 1) % size;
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
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean canRemove(Player player) {
        return !player.isSpectator() && canAccess(player);
    }

    public boolean canManageSecurity(Player player) {
        return MachineAccess.canManage(owner, player);
    }

    public void placedBy(@Nullable LivingEntity placer) {
        if (securityMode == SecurityMode.PUBLIC) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        UUID next = placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null;
        if (!Objects.equals(owner, next)) {
            owner = next;
            setChanged();
        }
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!(level instanceof ServerLevel server) || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        setChanged();
        if (securityMode != SecurityMode.PUBLIC && !displayFluid.isEmpty()) {
            displayFluid = FluidResource.EMPTY;
            displayFluidAge = 0;
        }
        lastSyncedDisplayFluid = FluidResource.EMPTY;
        TransportPipeBlock.refreshPipe(server, worldPosition);
        TransportPipeBlock.refreshAround(server, worldPosition);
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        server.invalidateCapabilities(worldPosition);
        return true;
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
        if (dir == null || next == null) return false;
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

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (medium() != PipeMedium.FLUID || side == null || !networkLive()) return null;
        if (securityMode != SecurityMode.PUBLIC || sideOverride(side) == PipeSideOverride.DISABLED) return null;
        return PipeNetwork.pipeFluidPushHandler(this, side);
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }

    public void serverTick() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return;
        if (Transaction.getCurrentOpenedTransaction() != null) return;

        long now = server.getGameTime();
        if (nextArmRefreshTick == Long.MIN_VALUE) {
            nextArmRefreshTick = now + Math.floorMod(Long.hashCode(worldPosition.asLong()), ARM_REFRESH_PERIOD_TICKS);
        }
        if (now >= nextArmRefreshTick) {
            nextArmRefreshTick = now + ARM_REFRESH_PERIOD_TICKS;
            TransportPipeBlock.refreshPipe(server, worldPosition);
        }

        // Fade clear-glass Fluid Pipe visual cleanly after flow stops
        if (medium() == PipeMedium.FLUID && !displayFluid.isEmpty()) {
            if (securityMode != SecurityMode.PUBLIC || --displayFluidAge <= 0) {
                displayFluid = FluidResource.EMPTY;
                syncDisplayFluid();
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

        boolean moved = medium() == PipeMedium.FLUID
                ? PipeNetwork.tickFluidExtract(server, this)
                : PipeNetwork.tickGasExtract(server, this);
        if (moved) {
            emptyExtractStreak = 0;
            nextExtractTick = Long.MIN_VALUE;
        } else if (++emptyExtractStreak >= 4) {
            nextExtractTick = now + 4L;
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
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        int packed = 0;
        for (Direction d : Direction.values()) {
            packed |= (sideOverride(d).ordinal() & 3) << (d.ordinal() * 2);
        }
        if (packed != 0) output.putInt("side_overrides", packed);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        owner = input.getString("owner").map(s -> {
            try { return UUID.fromString(s); } catch (IllegalArgumentException e) { return null; }
        }).orElse(null);
        securityMode = input.getString("security").map(SecurityMode::load).orElse(SecurityMode.PUBLIC);
        overrides.clear();
        overrides.putAll(defaultOverrides());
        int packed = input.getIntOr("side_overrides", 0);
        if (packed != 0) {
            for (Direction d : Direction.values()) {
                overrides.put(d, PipeSideOverride.byIndex((packed >>> (d.ordinal() * 2)) & 3));
            }
        }
        nextArmRefreshTick = Long.MIN_VALUE;
    }
}
