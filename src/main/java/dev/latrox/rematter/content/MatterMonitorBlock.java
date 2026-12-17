package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;

/**
 * Slim wall-mounted telemetry panel displaying live Matter stock & rate trend, Energy Matrix fill,
 * Energy Reactor flux, network worker diagnostics, adjacent Tank/Storage level, or a full Overview dashboard.
 * Adjacent co-planar panels with matching owner and security merge seamlessly into multi-panel walls up to 5x3.
 * Passive and silent by design.
 */
public final class MatterMonitorBlock extends Block implements EntityBlock {
    public static final MapCodec<MatterMonitorBlock> CODEC = simpleCodec(MatterMonitorBlock::new);
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    public static final BooleanProperty UP = BooleanProperty.create("up");
    public static final BooleanProperty DOWN = BooleanProperty.create("down");
    public static final BooleanProperty LEFT = BooleanProperty.create("left");
    public static final BooleanProperty RIGHT = BooleanProperty.create("right");

    private static final Map<Direction, VoxelShape>[] SHAPES = buildShapeCache();

    @SuppressWarnings("unchecked")
    private static Map<Direction, VoxelShape>[] buildShapeCache() {
        Map<Direction, VoxelShape>[] cache = new Map[16];
        for (int mask = 0; mask < 16; mask++) {
            boolean up = (mask & 1) != 0;
            boolean down = (mask & 2) != 0;
            boolean left = (mask & 4) != 0;
            boolean right = (mask & 8) != 0;
            // In NORTH model space: viewer right = west (-X, x=0..2), viewer left = east (+X, x=14..16)
            double minX = right ? 0.0 : 1.0;
            double maxX = left ? 16.0 : 15.0;
            double minY = down ? 0.0 : 2.0;
            double maxY = up ? 16.0 : 14.0;
            cache[mask] = Shapes.rotateHorizontal(box(minX, minY, 11.5, maxX, maxY, 16.0));
        }
        return cache;
    }

    public MatterMonitorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ACTIVE, false)
                .setValue(UP, false)
                .setValue(DOWN, false)
                .setValue(LEFT, false)
                .setValue(RIGHT, false));
    }

    public static boolean connectsSide(BlockState state, Direction side) {
        return side == state.getValue(FACING).getOpposite();
    }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ACTIVE, UP, DOWN, LEFT, RIGHT);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int mask = (state.getValue(UP) ? 1 : 0)
                | (state.getValue(DOWN) ? 2 : 0)
                | (state.getValue(LEFT) ? 4 : 0)
                | (state.getValue(RIGHT) ? 8 : 0);
        return SHAPES[mask].get(state.getValue(FACING));
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        if (!context.replacingClickedOnBlock()) {
            Direction clickedFace = context.getClickedFace();
            BlockPos supportPos = context.getClickedPos().relative(clickedFace.getOpposite());
            if (context.getLevel().isLoaded(supportPos)) {
                BlockState support = context.getLevel().getBlockState(supportPos);
                if (support.getBlock() instanceof MatterMonitorBlock) {
                    Direction existingFacing = support.getValue(FACING);
                    if (clickedFace.getAxis() != existingFacing.getAxis()) {
                        facing = existingFacing;
                    }
                }
            }
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)))
                .setValue(UP, false).setValue(DOWN, false).setValue(LEFT, false).setValue(RIGHT, false);
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    private static final Map<ServerLevel, Set<ChunkPos>> RECENTLY_LOADED_CHUNKS = new WeakHashMap<>();

    @Override protected boolean isSignalSource(BlockState state) { return true; }

    @Override
    protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        if (level.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) {
            if (monitor.locked()) return 0;
            MatterMonitorBlockEntity master = monitor.findLoadedWallMaster();
            return master != null && !master.locked() && master.securityMode() == SecurityMode.PUBLIC ? master.alarmSignal() : 0;
        }
        return 0;
    }

    @Override
    protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
        // Strong redstone into the wall block behind the panel (facing.getOpposite() from block center -> direction == facing).
        return direction == state.getValue(FACING) ? getSignal(state, level, pos, direction) : 0;
    }

    private static List<BlockPos> collectAlarmNeighborTargets(BlockPos pos, Direction facing) {
        var targets = new ArrayList<BlockPos>(11);
        for (Direction d : Direction.values()) {
            targets.add(pos.relative(d));
        }
        BlockPos back = pos.relative(facing.getOpposite());
        for (Direction d : Direction.values()) {
            BlockPos adj = back.relative(d);
            if (!adj.equals(pos)) targets.add(adj);
        }
        return targets;
    }

    /**
     * Checks without loading chunks that {@code level.neighborChanged(start, ...)} cannot trigger
     * synchronous Vanilla chunk loads through lamps, comparators, conductors, pistons (incl. 12-block slime push),
     * powered rail searches, 42-block tripwire hook chains, {@code setBlock(..., 2/3)} shape/neighbor cascades
     * (e.g. trapdoor opening under dust or behind a tripwire hook), or signal-15 redstone dust networks
     * (including single-chunk 5x5 forceloads over deepslate/slabs and >256-node dust grids).
     * Third-party mod blocks performing arbitrary global lookups in {@code neighborChanged} remain outside a sender's control.
     */
    public static boolean isRedstonePropagationLoaded(ServerLevel level, BlockPos start) {
        return MonitorRedstonePropagation.isLoaded(level, start);
    }

    private static void enqueueDeferredAlarmTargets(ServerLevel level, BlockPos monitorPos, Direction facing) {
        var data = MatterMonitorAlarmSavedData.getOrCreate(level);
        for (BlockPos target : collectAlarmNeighborTargets(monitorPos, facing)) {
            data.add(target);
        }
    }

    /**
     * Chunk-safe redstone neighbor refresh around {@code pos} and the backing wall block behind it.
     * Each target neighbor is notified immediately only when its full Vanilla propagation region
     * (including dust up to 16 hops and powered rails up to 9 hops + radius-3 signal probes) is loaded
     * via {@code getChunkNow}; deferred targets persist in {@link MatterMonitorAlarmSavedData} across
     * chunk unloads, block removal, and server restarts.
     */
    public static void notifyLoadedAlarmNeighbors(ServerLevel level, BlockPos pos, Direction facing, Block block) {
        var existing = MatterMonitorAlarmSavedData.getExisting(level);
        for (BlockPos target : collectAlarmNeighborTargets(pos, facing)) {
            if (isRedstonePropagationLoaded(level, target)) {
                if (existing != null) existing.remove(target);
                level.neighborChanged(target, block, null);
            } else {
                if (existing == null) existing = MatterMonitorAlarmSavedData.getOrCreate(level);
                existing.add(target);
            }
        }
    }

    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel server) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        RECENTLY_LOADED_CHUNKS.computeIfAbsent(server, ignored -> new HashSet<>()).add(chunk.getPos());
    }

    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel server) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        ChunkPos cp = chunk.getPos();
        // Queue alarm updates for any loaded wall panels whose master is in the unloading chunk.
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            if (be instanceof MatterMonitorBlockEntity monitor && monitor.isWallMaster() && monitor.alarmSignal() != 0) {
                BlockState state = monitor.getBlockState();
                if (state.getBlock() instanceof MatterMonitorBlock) {
                    Direction facing = state.getValue(FACING);
                    for (BlockPos panelPos : monitor.wallPositions()) {
                        enqueueDeferredAlarmTargets(server, panelPos, facing);
                    }
                }
            }
        }
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] off : offsets) {
            LevelChunk neighbor = server.getChunkSource().getChunkNow(cp.x() + off[0], cp.z() + off[1]);
            if (neighbor == null) continue;
            for (BlockEntity be : neighbor.getBlockEntities().values()) {
                if (be instanceof MatterMonitorBlockEntity monitor && !monitor.isWallMaster()) {
                    BlockState state = monitor.getBlockState();
                    if (state.getBlock() instanceof MatterMonitorBlock) {
                        Direction facing = state.getValue(FACING);
                        Direction left = MatterMonitorWall.wallLeft(facing);
                        BlockPos masterPos = monitor.getBlockPos().relative(left, monitor.masterOffsetX()).below(monitor.masterOffsetY());
                        if ((masterPos.getX() >> 4) == cp.x() && (masterPos.getZ() >> 4) == cp.z()) {
                            enqueueDeferredAlarmTargets(server, monitor.getBlockPos(), facing);
                        }
                    }
                }
            }
        }
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        for (ServerLevel level : event.getServer().getAllLevels()) {
            Set<ChunkPos> loadedChunks = RECENTLY_LOADED_CHUNKS.remove(level);
            boolean chunkLoaded = loadedChunks != null && !loadedChunks.isEmpty();
            var refreshedMasters = new HashSet<BlockPos>();
            if (chunkLoaded) {
                MonitorChunkScan.visit(loadedChunks, MonitorRedstonePropagation.PROPAGATION_RADIUS_PISTON + 2,
                        chunk -> snapshotMonitors(level, chunk),
                        (pos, local) -> refreshLoadedMonitor(level, pos, local, refreshedMasters));
            }
            var saved = MatterMonitorAlarmSavedData.getExisting(level);
            if (saved == null || saved.isEmpty()) continue;
            // Re-evaluate deferred targets immediately when chunks load, plus a 1 Hz fallback for non-load transitions.
            if (!chunkLoaded && Math.floorMod(level.getGameTime(), 20L) != 0L) continue;
            var ready = new ArrayList<BlockPos>();
            var flushed = new HashSet<BlockPos>();
            for (BlockPos target : saved.snapshot()) {
                if (isRedstonePropagationLoaded(level, target)) {
                    ready.add(target);
                    flushed.add(target);
                }
            }
            if (!flushed.isEmpty()) {
                saved.removeAll(flushed);
                Block monitorBlock = ModContent.MATTER_MONITOR.get();
                for (BlockPos target : ready) {
                    refreshUnsampledMonitorsAround(level, target, refreshedMasters);
                    if (isRedstonePropagationLoaded(level, target)) {
                        level.neighborChanged(target, monitorBlock, null);
                    } else {
                        saved.add(target);
                    }
                }
            }
        }
    }

    /** Refreshes any loaded monitor within Manhattan distance 2 of {@code target} that needs an initial or post-load sample (deduped per tick). */
    private static void refreshUnsampledMonitorsAround(ServerLevel level, BlockPos target, Set<BlockPos> refreshedMasters) {
        var candidates = new ArrayList<BlockPos>(8);
        for (int dx = -2; dx <= 2; dx++) {
            int remY = 2 - Math.abs(dx);
            for (int dy = -remY; dy <= remY; dy++) {
                int remZ = remY - Math.abs(dy);
                for (int dz = -remZ; dz <= remZ; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    BlockPos p = target.offset(dx, dy, dz);
                    LevelChunk chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
                    if (chunk != null && chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity monitor
                            && !monitor.isRemoved()) {
                        candidates.add(p.immutable());
                    }
                }
            }
        }
        for (BlockPos p : candidates) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
            if (chunk == null || !(chunk.getBlockEntity(p) instanceof MatterMonitorBlockEntity monitor) || monitor.isRemoved()) {
                continue;
            }
            MatterMonitorBlockEntity master = monitor.findLoadedWallMaster();
            if (master != null && needsPreFlushRefresh(master) && refreshedMasters.add(master.getBlockPos().immutable())) {
                master.refreshTelemetryNow();
            }
        }
    }

    private static boolean needsPreFlushRefresh(MatterMonitorBlockEntity master) {
        return master.needsInitialSample()
                || (master.redstoneAlarm() && master.securityMode() == SecurityMode.PUBLIC && !master.networkReady());
    }

    /** An alarm can remove block entities during refresh, so finish the snapshot before any callbacks. */
    private static List<MonitorChunkScan.Panel> snapshotMonitors(ServerLevel level, ChunkPos cp) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(cp.x(), cp.z());
        if (chunk == null || chunk.getBlockEntities().isEmpty()) return List.of();
        var panels = new ArrayList<MonitorChunkScan.Panel>();
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            if (be instanceof MatterMonitorBlockEntity monitor && !monitor.isRemoved()) {
                panels.add(new MonitorChunkScan.Panel(monitor.getBlockPos().immutable(), monitor.remoteTargetPos()));
            }
        }
        return panels;
    }

    private static void refreshLoadedMonitor(ServerLevel level, BlockPos pos, boolean local, Set<BlockPos> refreshedMasters) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !(chunk.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) || monitor.isRemoved()) return;
        BlockState state = chunk.getBlockState(pos);
        if (!(state.getBlock() instanceof MatterMonitorBlock)) return;
        MatterMonitorBlockEntity master = monitor.findLoadedWallMaster();
        if (master != null && needsPreFlushRefresh(master) && refreshedMasters.add(master.getBlockPos().immutable())) {
            master.refreshTelemetryNow();
        }
        if (local) enqueueDeferredAlarmTargets(level, pos, state.getValue(FACING));
    }

    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel server) {
            RECENTLY_LOADED_CHUNKS.remove(server);
        }
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        RECENTLY_LOADED_CHUNKS.clear();
    }

    /** Test visibility helper reporting currently deferred durable alarm neighbor updates for {@code level}. */
    static int deferredAlarmQueueSize(ServerLevel level) {
        var saved = MatterMonitorAlarmSavedData.getExisting(level);
        return saved == null ? 0 : saved.size();
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (!level.isClientSide() && state.getBlock() != oldState.getBlock()) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        MatterMonitorWall.recomputeAround(level, pos, state.getValue(FACING));
        MatterCableBlock.refreshLoadedAround(level, pos);
        notifyLoadedAlarmNeighbors(level, pos, state.getValue(FACING), this);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (level.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) {
            if (monitor.wallLinked()) {
                MatterMonitorWall.recomputeAround(level, pos, state.getValue(FACING));
            } else if (monitor.needsInitialSample()) {
                monitor.refreshTelemetryNow();
            }
        }
        MatterCableBlock.refreshLoadedAround(level, pos);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MatterMonitorBlockEntity(pos, state);
    }

    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ModContent.MATTER_MONITOR_ENTITY.get()) return null;
        return (world, pos, blockState, entity) -> ((MatterMonitorBlockEntity) entity).serverTick();
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) {
            monitor.placedBy(placer, stack);
            if (level instanceof ServerLevel server && monitor.wallLinked()) {
                MatterMonitorWall.recomputeAround(server, pos, state.getValue(FACING));
            }
        }
    }

    @Override public ItemStack getCloneItemStack(net.minecraft.world.level.LevelReader level, BlockPos pos, BlockState state,
                                                 boolean includeData, Player player) {
        return includeData ? ItemStack.EMPTY : new ItemStack(this);
    }

    @Override protected java.util.List<ItemStack> getDrops(BlockState state, net.minecraft.world.level.storage.loot.LootParams.Builder builder) {
        var main = new ItemStack(this);
        if (builder.getOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY) instanceof MatterMonitorBlockEntity monitor) {
            CustomNames.applyToStack(main, monitor.customName());
        }
        return java.util.List.of(main);
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                    Player player, InteractionHand hand, BlockHitResult hit) {
        // Holding a Matter Monitor passes straight to BlockItem.useOn so players can extend monitor walls
        // without holding Sneak (preserving Sneak+Place exclusively for Solo 1x1 panels).
        if (stack.is(ModContent.MATTER_MONITOR_ITEM.get())) {
            return InteractionResult.PASS;
        }
        return super.useItemOn(stack, state, level, pos, player, hand, hit);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) {
            if (player instanceof ServerPlayer server) {
                if (player.isSpectator()) return InteractionResult.PASS;
                if (!server.level().mayInteract(player, pos)) return InteractionResult.FAIL;
                if (monitor.locked()) {
                    player.sendSystemMessage(Component.translatable("status.rematter.unsupported_data"));
                    return InteractionResult.FAIL;
                }
                MatterMonitorBlockEntity master = monitor.findLoadedWallMaster();
                if (master == null || master.locked() || !server.level().mayInteract(player, master.getBlockPos()) || !master.stillValid(player)) {
                    return InteractionResult.FAIL;
                }
                if (!master.interact(player)) return InteractionResult.SUCCESS;
                // Re-resolve master in case claiming an unowned panel repartitioned the wall (P2-05).
                master = monitor.findLoadedWallMaster();
                if (master == null || !master.stillValid(player)) return InteractionResult.FAIL;
                if (player.isShiftKeyDown()) {
                    if (master.options().lockInWorldCycle()) {
                        server.sendOverlayMessage(Component.translatable("message.rematter.matter_monitor.cycle_locked"));
                        return InteractionResult.SUCCESS;
                    }
                    var nextMode = master.displayMode().next();
                    master.configure(nextMode, master.target(), master.thresholdMode(), master.warnThreshold(), master.critThreshold());
                    if (nextMode == MatterMonitorBlockEntity.DisplayMode.QUANTUM_ENERGY && master.quantumNetworkId() == null) {
                        master.cycleQuantumNetwork(player, true);
                    }
                    ModSounds.play(server.level(), pos, ModSounds.PORT_CYCLE);
                    server.sendOverlayMessage(Component.translatable("message.rematter.matter_monitor.mode_changed",
                            Component.translatable("screen.rematter.matter_monitor.mode." + nextMode.id())));
                    return InteractionResult.SUCCESS;
                }
                master.refreshTelemetryNow();
                BlockPos clicked = pos.immutable();
                boolean clickedLinked = monitor.wallLinked();
                MatterMonitorBlockEntity openedMaster = master;
                server.openMenu(new net.minecraft.world.SimpleMenuProvider(
                        (id, inv, p) -> openedMaster.canAccess(p) ? new MatterMonitorMenu(id, inv, openedMaster, clicked) : null,
                        openedMaster.getDisplayName()), buf -> openedMaster.writeMenuInit(buf, clickedLinked));
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
}
