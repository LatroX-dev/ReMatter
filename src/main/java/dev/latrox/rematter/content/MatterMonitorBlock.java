package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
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
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.AbstractChestBlock;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.BarrierBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CandleBlock;
import net.minecraft.world.level.block.ChainBlock;
import net.minecraft.world.level.block.CopperBulbBlock;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.DecoratedPotBlock;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.DiodeBlock;
import net.minecraft.world.level.block.DirtPathBlock;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HeavyCoreBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.ObserverBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.RedstoneTorchBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowyBlock;
import net.minecraft.world.level.block.SpongeBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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

    /**
     * Exact chunk-load safety bounds for synchronous Vanilla redstone propagation from {@code start}:
     * Always traces the real loaded neighbor/shape graph via {@code getChunkNow} (no blind fixed-radius shortcut that
     * could miss 42-block {@link TripWireHookBlock} cascades), distinguishing {@code neighborChanged} vs {@code updateShape}
     * via a cached per-class reflection table so passive structural blocks ({@code Deepslate}/{@code RotatedPillarBlock},
     * slabs, stairs, walls, leaves, chests, etc.) never expand or block single-chunk 5x5 forceloads or >256-node dust fields.
     */
    private static final int PROPAGATION_RADIUS_PLAIN = PipeValveBlockEntity.REDSTONE_CHECK_RADIUS;
    private static final int PROPAGATION_RADIUS_PISTON = 14;
    private static final int MAX_GRAPH_NODES = 4096;
    private static final int MAX_RAIL_TRACE_STEPS = 17;
    private static final int TRIPWIRE_SCAN_DIST = 42;
    private static final int GAME_EVENT_MAX_RADIUS = 16;
    private static final int SPONGE_MAX_DEPTH = 6;
    private static final int SPONGE_MAX_COUNT = 64;
    private static final int MODE_NEIGHBOR = 1;
    private static final int MODE_SHAPE = 2;
    private static final int MODE_SIGNAL = 4;
    private static final int MODE_RAIL_FLIP = 8;
    private static final int MODE_BOTH = MODE_NEIGHBOR | MODE_SHAPE;

    private record BlockReaction(boolean hasNeighborChanged, boolean hasUpdateShape) {}

    private static final ClassValue<BlockReaction> BLOCK_REACTIONS = new ClassValue<>() {
        @Override
        protected BlockReaction computeValue(Class<?> type) {
            boolean nc = false;
            boolean us = false;
            for (Class<?> c = type; c != null && c != BlockBehaviour.class && c != Object.class; c = c.getSuperclass()) {
                if (!nc) {
                    try {
                        c.getDeclaredMethod("neighborChanged",
                                BlockState.class, Level.class, BlockPos.class, Block.class, Orientation.class, boolean.class);
                        nc = true;
                    } catch (NoSuchMethodException ignored) {}
                }
                if (!us) {
                    try {
                        c.getDeclaredMethod("updateShape",
                                BlockState.class, LevelReader.class, ScheduledTickAccess.class,
                                BlockPos.class, Direction.class, BlockPos.class, BlockState.class, RandomSource.class);
                        us = true;
                    } catch (NoSuchMethodException ignored) {}
                }
                if (nc && us) break;
            }
            return new BlockReaction(nc, us);
        }
    };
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

    private static boolean isRegionLoaded(ServerLevel level, BlockPos center, int radius) {
        int minCx = (center.getX() - radius) >> 4;
        int maxCx = (center.getX() + radius) >> 4;
        int minCz = (center.getZ() - radius) >> 4;
        int maxCz = (center.getZ() + radius) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (level.getChunkSource().getChunkNow(cx, cz) == null) return false;
            }
        }
        return true;
    }

    private static @Nullable BlockState loadedState(ServerLevel level, BlockPos pos) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? null : chunk.getBlockState(pos);
    }

    /** Purely local Vanilla updateShape blocks that never self-destroy or trigger synchronous neighbor cascades. */
    private static boolean isNonCascadingShapeBlock(Block block) {
        return block instanceof SlabBlock
                || block instanceof StairBlock
                || block instanceof FenceBlock
                || block instanceof WallBlock
                || block instanceof IronBarsBlock
                || block instanceof LeavesBlock
                || block instanceof SnowyBlock
                || block instanceof FallingBlock
                || block instanceof AbstractChestBlock<?>
                || block instanceof ObserverBlock
                || block instanceof BarrierBlock
                || block instanceof CampfireBlock
                || block instanceof CandleBlock
                || block instanceof ChainBlock
                || block instanceof DecoratedPotBlock
                || block instanceof DirtPathBlock
                || block instanceof FarmlandBlock
                || block instanceof HeavyCoreBlock
                || block instanceof LiquidBlock;
    }

    /** Vanilla blocks whose {@code neighborChanged} only calls {@code setBlock(..., 2)} or {@code scheduleTick} (never Flag 3). */
    private static boolean isShapeOnlyOnNeighborChanged(Block block) {
        return block instanceof RedstoneLampBlock
                || block instanceof DoorBlock
                || block instanceof TrapDoorBlock
                || block instanceof FenceGateBlock
                || block instanceof HopperBlock
                || block instanceof DispenserBlock
                || block instanceof CrafterBlock
                || block instanceof AbstractSkullBlock
                || block instanceof BigDripleafBlock;
    }

    /**
     * Verifies without loading chunks that any registered {@link GameEvent} listener in loaded chunks within
     * {@link #GAME_EVENT_MAX_RADIUS} of {@code sourcePos} (e.g. {@code CalibratedSculkSensorBlockEntity} reading its
     * back redstone input via {@code getSignal} or {@code VibrationSystem.isOccluded} raycasting to the listener)
     * will not synchronously load an unloaded chunk.
     */
    private static boolean areGameEventListenersLoaded(ServerLevel level, BlockPos sourcePos) {
        int minCx = SectionPos.blockToSectionCoord(sourcePos.getX() - GAME_EVENT_MAX_RADIUS);
        int maxCx = SectionPos.blockToSectionCoord(sourcePos.getX() + GAME_EVENT_MAX_RADIUS);
        int minCz = SectionPos.blockToSectionCoord(sourcePos.getZ() - GAME_EVENT_MAX_RADIUS);
        int maxCz = SectionPos.blockToSectionCoord(sourcePos.getZ() + GAME_EVENT_MAX_RADIUS);
        int minSy = SectionPos.blockToSectionCoord(sourcePos.getY() - GAME_EVENT_MAX_RADIUS);
        int maxSy = SectionPos.blockToSectionCoord(sourcePos.getY() + GAME_EVENT_MAX_RADIUS);
        Vec3 sourceVec = Vec3.atCenterOf(sourcePos);
        GameEvent.Context ctx = GameEvent.Context.of((net.minecraft.world.entity.Entity) null);
        boolean[] unsafe = {false};
        for (int cx = minCx; cx <= maxCx && !unsafe[0]; cx++) {
            for (int cz = minCz; cz <= maxCz && !unsafe[0]; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (int sy = minSy; sy <= maxSy && !unsafe[0]; sy++) {
                    GameEventListenerRegistry reg = chunk.getListenerRegistry(sy);
                    if (reg.isEmpty()) continue;
                    reg.visitInRangeListeners(GameEvent.BLOCK_OPEN, sourceVec, ctx, (listener, destVec) -> {
                        if (unsafe[0]) return;
                        BlockPos destBlock = BlockPos.containing(destVec);
                        // Check the listener's signal-probe neighborhood (CalibratedSculkSensor.getBackSignal reads radius <= 3).
                        if (!isRegionLoaded(level, destBlock, PROPAGATION_RADIUS_PLAIN)) {
                            unsafe[0] = true;
                            return;
                        }
                        // Check all chunks spanned by the vibration occlusion ray between sourcePos and destBlock.
                        int rMinCx = Math.min(sourcePos.getX(), destBlock.getX()) >> 4;
                        int rMaxCx = Math.max(sourcePos.getX(), destBlock.getX()) >> 4;
                        int rMinCz = Math.min(sourcePos.getZ(), destBlock.getZ()) >> 4;
                        int rMaxCz = Math.max(sourcePos.getZ(), destBlock.getZ()) >> 4;
                        for (int rx = rMinCx; rx <= rMaxCx; rx++) {
                            for (int rz = rMinCz; rz <= rMaxCz; rz++) {
                                if (level.getChunkSource().getChunkNow(rx, rz) == null) {
                                    unsafe[0] = true;
                                    return;
                                }
                            }
                        }
                    });
                }
            }
        }
        return !unsafe[0];
    }

    /**
     * Vanilla blocks whose direct {@code neighborChanged} never emits a {@link GameEvent} or destroys blocks
     * synchronously (verified against MC 26.1.2 sources), so nearby Sculk Sensors cannot be triggered by them.
     */
    private static boolean isGameEventFreeOnNeighborChanged(Block block, BlockState state, ServerLevel level, BlockPos pos) {
        return block instanceof RedstoneLampBlock
                || block instanceof RedstoneTorchBlock
                || block instanceof HopperBlock
                || block instanceof DispenserBlock
                || block instanceof CrafterBlock
                || block instanceof AbstractSkullBlock
                || block instanceof CopperBulbBlock
                || block instanceof SpongeBlock
                || block instanceof PistonBaseBlock
                || block instanceof PistonHeadBlock
                || block instanceof PoweredRailBlock
                || block instanceof RailBlock
                || block instanceof LiquidBlock
                || (block instanceof RedStoneWireBlock && state.canSurvive(level, pos))
                || (block instanceof DiodeBlock && state.canSurvive(level, pos));
    }

    /**
     * Exact trace matching {@link RailBlock#updateState}, {@link DetectorRailBlock}, {@link BaseRailBlock#affectNeighborsAfterRemoval},
     * and {@link net.minecraft.world.level.block.RailState}: a {@code RailBlock} only switches when notified by a signal source
     * ({@code isSignalSource == true}) and having exactly 3 potential horizontal connections on {@code y - 1..y + 1}.
     * Connected {@code DetectorRailBlock}s are straight signal sources whose shape change triggers {@code affectNeighborsAfterRemoval}
     * on {@code conn}, {@code conn.below()}, and (if previously sloped) {@code conn.above()} with {@code MODE_SIGNAL}.
     */
    private static boolean traceGeneralRail(ServerLevel level, BlockPos pos, BlockState state, int todo,
                                            ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        boolean fromSignal = (todo & MODE_SIGNAL) != 0;
        boolean fromShape = (todo & MODE_SHAPE) != 0;
        if (!(state.getBlock() instanceof RailBlock)) {
            if (fromShape) {
                boolean isSignal = state.isSignalSource();
                int mode = isSignal ? (MODE_BOTH | MODE_SIGNAL) : MODE_BOTH;
                if (!enqueueDirectNeighbors(level, pos, mode, queue, visitedMode)) return false;
                if (state.getBlock() instanceof DetectorRailBlock
                        && !enqueueDirectNeighbors(level, pos.below(), mode, queue, visitedMode)) {
                    return false;
                }
                if (state.getBlock() instanceof BaseRailBlock br
                        && br.getRailDirection(state, level, pos, null).isSlope()
                        && !enqueueDirectNeighbors(level, pos.above(), mode, queue, visitedMode)) {
                    return false;
                }
            }
            return true;
        }
        // Inspect the 4 horizontal axes across y-1..y+1 exactly like RailState.hasNeighborRail / countPotentialConnections.
        var connectedRails = new ArrayList<BlockPos>(4);
        for (Direction h : Direction.Plane.HORIZONTAL) {
            BlockPos base = pos.relative(h);
            BlockPos found = null;
            for (int dy : new int[]{0, 1, -1}) {
                BlockPos np = base.offset(0, dy, 0);
                BlockState ns = loadedState(level, np);
                if (ns == null) return false;
                if (found == null && ns.getBlock() instanceof BaseRailBlock) {
                    found = np;
                }
            }
            if (found != null) connectedRails.add(found);
        }
        boolean canSwitch = fromSignal && connectedRails.size() == 3;
        if (!canSwitch && !fromShape) return true;
        // RailBlock's Flag-3 setBlock passes Blocks.RAIL (isSignalSource == false), so non-RailBlock neighbors react
        // while chained straight RailBlocks do not re-trigger updateDir.
        if (!enqueueRailAffectedNeighbors(level, pos, false, queue, visitedMode)) return false;
        if (state.getBlock() instanceof BaseRailBlock selfRail
                && selfRail.getRailDirection(state, level, pos, null).isSlope()
                && !enqueueRailAffectedNeighbors(level, pos.above(), false, queue, visitedMode)) {
            return false;
        }
        if (canSwitch) {
            for (BlockPos conn : connectedRails) {
                if (!isRegionLoaded(level, conn, PROPAGATION_RADIUS_PLAIN)) return false;
                BlockState cs = loadedState(level, conn);
                if (cs == null) return false;
                if (cs.getBlock() instanceof PoweredRailBlock) {
                    if (!enqueueReactive(level, conn, MODE_BOTH, queue, visitedMode)) return false;
                } else {
                    // RailState.connectTo() calls setBlock(conn, newState, 3); BaseRailBlock.affectNeighborsAfterRemoval
                    // also notifies conn.below() for straight rails (DetectorRailBlock, isSignalSource == true!)
                    // and conn.above() when the previous rail shape was sloped.
                    boolean connIsSignal = cs.isSignalSource();
                    boolean connIsStraight = cs.getBlock() instanceof DetectorRailBlock;
                    boolean connIsSlope = cs.getBlock() instanceof BaseRailBlock br
                            && br.getRailDirection(cs, level, conn, null).isSlope();
                    if (!enqueueRailAffectedNeighbors(level, conn, connIsSignal, queue, visitedMode)) return false;
                    if (connIsStraight && !enqueueRailAffectedNeighbors(level, conn.below(), connIsSignal, queue, visitedMode)) {
                        return false;
                    }
                    if (connIsSlope && !enqueueRailAffectedNeighbors(level, conn.above(), connIsSignal, queue, visitedMode)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean enqueueRailAffectedNeighbors(ServerLevel level, BlockPos center, boolean asSignalSource,
                                                        ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        int mode = asSignalSource ? (MODE_BOTH | MODE_SIGNAL) : MODE_BOTH;
        for (Direction d : Direction.values()) {
            BlockPos np = center.relative(d);
            BlockState ns = loadedState(level, np);
            if (ns == null) return false;
            if (!asSignalSource && ns.getBlock() instanceof RailBlock) continue;
            if (!enqueueReactive(level, np, mode, queue, visitedMode)) return false;
        }
        return true;
    }

    private static boolean enqueueReactive(ServerLevel level, BlockPos pos, int mode,
                                           ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        BlockState state = loadedState(level, pos);
        if (state == null) return false;
        if (state.isAir()) return true;
        Block block = state.getBlock();
        if (block instanceof MatterMonitorBlock) return true;
        BlockReaction reaction = BLOCK_REACTIONS.get(block.getClass());
        int eff = 0;
        if ((mode & MODE_NEIGHBOR) != 0 && reaction.hasNeighborChanged()) {
            eff |= MODE_NEIGHBOR | (mode & MODE_SIGNAL);
        }
        if ((mode & MODE_SHAPE) != 0 && reaction.hasUpdateShape() && !isNonCascadingShapeBlock(block)) {
            eff |= MODE_SHAPE;
        }
        if (eff == 0) return true;
        BlockPos immutable = pos.immutable();
        int prev = visitedMode.getOrDefault(immutable, 0);
        int next = prev | eff;
        if (next != prev) {
            if (prev == 0 && visitedMode.size() >= MAX_GRAPH_NODES) return false;
            visitedMode.put(immutable, next);
            queue.add(immutable);
        }
        return true;
    }

    private static boolean enqueueManhattanTwo(ServerLevel level, BlockPos center, int directMode, int outerMode,
                                               ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        for (int dx = -2; dx <= 2; dx++) {
            int remY = 2 - Math.abs(dx);
            for (int dy = -remY; dy <= remY; dy++) {
                int remZ = remY - Math.abs(dy);
                for (int dz = -remZ; dz <= remZ; dz++) {
                    int dist = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (dist == 0) continue;
                    int mode = dist == 1 ? directMode : outerMode;
                    if (!enqueueReactive(level, center.offset(dx, dy, dz), mode, queue, visitedMode)) return false;
                }
            }
        }
        return true;
    }

    private static boolean enqueueDirectNeighbors(ServerLevel level, BlockPos center, int mode,
                                                  ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        for (Direction d : Direction.values()) {
            if (!enqueueReactive(level, center.relative(d), mode, queue, visitedMode)) return false;
        }
        return true;
    }

    private static boolean tracePoweredRail(ServerLevel level, BlockPos startPos, BlockState startState,
                                            PoweredRailBlock startRail, boolean directSignalFeed, boolean promotedFlip,
                                            Set<BlockPos> signalFedPoweredRails, Map<BlockPos, Set<BlockPos>> railWatchers,
                                            ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode,
                                            Map<BlockPos, Integer> processedMode) {
        // Exact match to PoweredRailBlock.isSameRailWithPower (line 133): a PoweredRail only flips when within 8 rail
        // steps of a rail whose own hasNeighborSignal() changed (signalFedPoweredRails). Non-signal notifications
        // (parallel rails or slope pos.above()) run an 8-step search ONLY, and promote to flipping ONLY if that search
        // hits a rail in signalFedPoweredRails within 8 steps (either immediately or later in BFS via railWatchers).
        BlockPos startImm = startPos.immutable();
        if (directSignalFeed && signalFedPoweredRails.add(startImm)) {
            Set<BlockPos> waiting = railWatchers.remove(startImm);
            if (waiting != null) {
                for (BlockPos watcher : waiting) {
                    int prev = visitedMode.getOrDefault(watcher, 0);
                    if ((prev & (MODE_SIGNAL | MODE_SHAPE | MODE_RAIL_FLIP)) == 0) {
                        visitedMode.put(watcher, prev | MODE_RAIL_FLIP);
                        queue.add(watcher);
                    }
                }
            }
        }
        return tracePoweredRailWithFlip(level, startImm, startState, startRail, directSignalFeed || promotedFlip,
                signalFedPoweredRails, railWatchers, queue, visitedMode, processedMode);
    }

    private static boolean tracePoweredRailWithFlip(ServerLevel level, BlockPos startPos, BlockState startState,
                                                    PoweredRailBlock startRail, boolean canFlip,
                                                    Set<BlockPos> signalFedPoweredRails,
                                                    Map<BlockPos, Set<BlockPos>> railWatchers,
                                                    ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode,
                                                    Map<BlockPos, Integer> processedMode) {
        int maxSteps = canFlip ? MAX_RAIL_TRACE_STEPS : 8;
        var tracedFlipLine = new HashSet<BlockPos>();
        var flipNodes = new ArrayList<BlockPos>();
        var flipShapes = new ArrayList<RailShape>();
        if (canFlip) {
            tracedFlipLine.add(startPos);
            flipNodes.add(startPos);
            flipShapes.add(startState.getValue(PoweredRailBlock.SHAPE));
        }
        var watched = canFlip ? null : new ArrayList<BlockPos>(16);
        boolean[] promoted = {false};

        for (boolean forward : new boolean[]{true, false}) {
            var bestStep = new HashMap<BlockPos, Integer>();
            if (!tracePoweredRailDirection(level, startPos, startState, startRail, forward, 0, maxSteps, canFlip,
                    signalFedPoweredRails, watched, promoted, tracedFlipLine, flipNodes, flipShapes, bestStep)) {
                return false;
            }
            if (promoted[0]) {
                visitedMode.put(startPos, visitedMode.getOrDefault(startPos, 0) | MODE_RAIL_FLIP);
                processedMode.put(startPos, processedMode.getOrDefault(startPos, 0) | MODE_RAIL_FLIP);
                return tracePoweredRailWithFlip(level, startPos, startState, startRail, true,
                        signalFedPoweredRails, railWatchers, queue, visitedMode, processedMode);
            }
        }
        if (!canFlip && watched != null) {
            for (BlockPos w : watched) {
                railWatchers.computeIfAbsent(w, ignored -> new HashSet<>()).add(startPos);
            }
            return true;
        }
        for (int i = 0; i < flipNodes.size(); i++) {
            BlockPos railPos = flipNodes.get(i);
            RailShape shape = flipShapes.get(i);
            // Only skip rails actually walked along this flip line (never skip unconnected elevated/parallel rails
            // reached via pos.above() on ASCENDING_WEST/EAST slopes!). Pass MODE_NEIGHBOR (not MODE_SIGNAL/MODE_SHAPE)
            // to adjacent PoweredRailBlocks so parallel unpowered lines run search-only without ping-ponging.
            if (!enqueuePoweredRailSideNeighbors(level, railPos, tracedFlipLine, MODE_BOTH, queue, visitedMode)) return false;
            if (!enqueuePoweredRailSideNeighbors(level, railPos.below(), tracedFlipLine, MODE_NEIGHBOR, queue, visitedMode)) return false;
            if (shape.isSlope()
                    && !enqueuePoweredRailSideNeighbors(level, railPos.above(), tracedFlipLine, MODE_NEIGHBOR, queue, visitedMode)) {
                return false;
            }
        }
        return true;
    }

    private static boolean tracePoweredRailDirection(ServerLevel level, BlockPos curPos, BlockState curState,
                                                     PoweredRailBlock curRail, boolean forward, int step, int maxSteps,
                                                     boolean canFlip, Set<BlockPos> signalFedPoweredRails,
                                                     @Nullable List<BlockPos> watched, boolean[] promoted,
                                                     Set<BlockPos> tracedFlipLine, List<BlockPos> flipNodes,
                                                     List<RailShape> flipShapes, Map<BlockPos, Integer> bestStep) {
        if (!isRegionLoaded(level, curPos, PROPAGATION_RADIUS_PLAIN)) return false;
        BlockPos imm = curPos.immutable();
        Integer prevStep = bestStep.get(imm);
        if (prevStep != null && prevStep <= step) return true;
        bestStep.put(imm, step);
        if (!canFlip && step > 0) {
            if (signalFedPoweredRails.contains(imm)) {
                promoted[0] = true;
                return true;
            }
            if (watched != null) watched.add(imm);
        }
        RailShape shape = curState.getValue(PoweredRailBlock.SHAPE);
        if (canFlip && step > 0 && step <= 8 && tracedFlipLine.add(imm)) {
            flipNodes.add(imm);
            flipShapes.add(shape);
        }
        if (step >= maxSteps) return true;
        int x = curPos.getX(), y = curPos.getY(), z = curPos.getZ();
        boolean checkBelow = true;
        RailShape axis = shape;
        switch (shape) {
            case NORTH_SOUTH -> z += forward ? 1 : -1;
            case EAST_WEST -> x += forward ? -1 : 1;
            case ASCENDING_EAST -> {
                if (forward) x--; else { x++; y++; checkBelow = false; }
                axis = RailShape.EAST_WEST;
            }
            case ASCENDING_WEST -> {
                if (forward) { x--; y++; checkBelow = false; } else x++;
                axis = RailShape.EAST_WEST;
            }
            case ASCENDING_NORTH -> {
                if (forward) z++; else { z--; y++; checkBelow = false; }
                axis = RailShape.NORTH_SOUTH;
            }
            case ASCENDING_SOUTH -> {
                if (forward) { z++; y++; checkBelow = false; } else z--;
                axis = RailShape.NORTH_SOUTH;
            }
            default -> { return true; }
        }
        BlockPos nextPos = new BlockPos(x, y, z);
        BlockState nextState = loadedState(level, nextPos);
        if (nextState == null) return false;
        if (samePoweredRailAxis(curRail, axis, nextState)) {
            if (!tracePoweredRailDirection(level, nextPos, nextState, (PoweredRailBlock) nextState.getBlock(),
                    forward, step + 1, maxSteps, canFlip, signalFedPoweredRails, watched, promoted,
                    tracedFlipLine, flipNodes, flipShapes, bestStep)) {
                return false;
            }
            if (promoted[0]) return true;
        }
        // Vanilla PoweredRailBlock.findPoweredRailSignal:110-112 falls through to (x, y-1, z) whenever checkBelow is true
        // and the upper branch returned false, so trace the lower branch as well.
        if (checkBelow) {
            BlockPos belowPos = new BlockPos(x, y - 1, z);
            BlockState belowState = loadedState(level, belowPos);
            if (belowState == null) return false;
            if (samePoweredRailAxis(curRail, axis, belowState)) {
                if (!tracePoweredRailDirection(level, belowPos, belowState, (PoweredRailBlock) belowState.getBlock(),
                        forward, step + 1, maxSteps, canFlip, signalFedPoweredRails, watched, promoted,
                        tracedFlipLine, flipNodes, flipShapes, bestStep)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean enqueuePoweredRailSideNeighbors(ServerLevel level, BlockPos center, Set<BlockPos> tracedLine,
                                                           int nonRailMode, ArrayDeque<BlockPos> queue,
                                                           Map<BlockPos, Integer> visitedMode) {
        for (Direction d : Direction.values()) {
            BlockPos np = center.relative(d);
            if (tracedLine.contains(np)) continue;
            BlockState ns = loadedState(level, np);
            if (ns == null) return false;
            int mode = ns.getBlock() instanceof PoweredRailBlock ? MODE_NEIGHBOR : nonRailMode;
            if (!enqueueReactive(level, np, mode, queue, visitedMode)) return false;
        }
        return true;
    }

    private static boolean samePoweredRailAxis(PoweredRailBlock origin, RailShape axis, BlockState candidate) {
        if (!(candidate.getBlock() instanceof PoweredRailBlock other)) return false;
        if (origin.isActivatorRail() != other.isActivatorRail()) return false;
        RailShape otherShape = candidate.getValue(PoweredRailBlock.SHAPE);
        if (axis == RailShape.EAST_WEST) {
            return otherShape == RailShape.EAST_WEST || otherShape == RailShape.ASCENDING_EAST || otherShape == RailShape.ASCENDING_WEST;
        }
        if (axis == RailShape.NORTH_SOUTH) {
            return otherShape == RailShape.NORTH_SOUTH || otherShape == RailShape.ASCENDING_NORTH || otherShape == RailShape.ASCENDING_SOUTH;
        }
        return false;
    }

    /**
     * Exact trace matching {@link TripWireHookBlock#calculateState}: ALWAYS scans {@code i = 1..41} in {@code FACING}
     * (never stops early on air/non-tripwire, only on another {@code TripWireHookBlock}) and cascades into both hooks
     * and intermediate {@code TripWireBlock} neighbors when paired.
     */
    private static boolean traceTripWireHook(ServerLevel level, BlockPos pos, BlockState state,
                                             ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        Direction facing = state.getValue(TripWireHookBlock.FACING);
        int receiverDist = 0;
        for (int i = 1; i < TRIPWIRE_SCAN_DIST; i++) {
            BlockPos testPos = pos.relative(facing, i);
            BlockState testState = loadedState(level, testPos);
            if (testState == null) return false;
            if (testState.getBlock() instanceof TripWireHookBlock) {
                if (testState.getValue(TripWireHookBlock.FACING) == facing.getOpposite()) {
                    receiverDist = i;
                }
                break;
            }
        }
        if (!enqueueManhattanTwo(level, pos, MODE_BOTH | MODE_SIGNAL, MODE_NEIGHBOR | MODE_SIGNAL, queue, visitedMode)) return false;
        if (receiverDist > 0) {
            BlockPos recvPos = pos.relative(facing, receiverDist);
            if (!isRegionLoaded(level, recvPos, PROPAGATION_RADIUS_PLAIN)) return false;
            if (!areGameEventListenersLoaded(level, recvPos)) return false;
            if (!enqueueManhattanTwo(level, recvPos, MODE_BOTH | MODE_SIGNAL, MODE_NEIGHBOR | MODE_SIGNAL, queue, visitedMode)) return false;
            for (int i = 1; i < receiverDist; i++) {
                BlockPos wirePos = pos.relative(facing, i);
                BlockState ws = loadedState(level, wirePos);
                if (ws == null) return false;
                if (ws.getBlock() instanceof TripWireBlock) {
                    if (!enqueueDirectNeighbors(level, wirePos, MODE_BOTH, queue, visitedMode)) return false;
                }
            }
        }
        return true;
    }

    /** Exact trace matching {@link SpongeBlock}'s depth-6 water absorption BFS without loading chunks. */
    private static boolean traceSpongeWater(ServerLevel level, BlockPos origin,
                                            ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        var waterQueue = new ArrayDeque<BlockPos>();
        var waterDepth = new HashMap<BlockPos, Integer>();
        waterQueue.add(origin);
        waterDepth.put(origin, 0);
        int absorbed = 0;
        while (!waterQueue.isEmpty() && absorbed <= SPONGE_MAX_COUNT) {
            BlockPos cur = waterQueue.poll();
            int d = waterDepth.get(cur);
            if (d >= SPONGE_MAX_DEPTH) continue;
            for (Direction dir : Direction.values()) {
                BlockPos next = cur.relative(dir);
                if (waterDepth.containsKey(next)) continue;
                BlockState ns = loadedState(level, next);
                if (ns == null) return false;
                if (ns.getFluidState().is(FluidTags.WATER)) {
                    BlockPos imm = next.immutable();
                    waterDepth.put(imm, d + 1);
                    waterQueue.add(imm);
                    absorbed++;
                    if (!enqueueDirectNeighbors(level, imm, MODE_BOTH, queue, visitedMode)) return false;
                }
            }
        }
        return true;
    }

    /** Exact trace matching {@link TripWireBlock}'s 41-block hook search along horizontal axes. */
    private static boolean traceTripWire(ServerLevel level, BlockPos pos,
                                         ArrayDeque<BlockPos> queue, Map<BlockPos, Integer> visitedMode) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            for (int i = 1; i < TRIPWIRE_SCAN_DIST; i++) {
                BlockPos testPos = pos.relative(dir, i);
                BlockState testState = loadedState(level, testPos);
                if (testState == null) return false;
                if (testState.getBlock() instanceof TripWireHookBlock) {
                    if (!enqueueReactive(level, testPos, MODE_SHAPE, queue, visitedMode)) return false;
                    break;
                }
                if (!(testState.getBlock() instanceof TripWireBlock)) {
                    break;
                }
            }
        }
        return enqueueDirectNeighbors(level, pos, MODE_BOTH, queue, visitedMode);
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
        BlockState startState = loadedState(level, start);
        if (startState == null) return false;
        if (startState.isAir()) return true;
        Block startBlock = startState.getBlock();
        if (startBlock instanceof MatterMonitorBlock || !BLOCK_REACTIONS.get(startBlock.getClass()).hasNeighborChanged()) {
            return true;
        }

        BlockPos startImm = start.immutable();
        var queue = new ArrayDeque<BlockPos>();
        var visitedMode = new HashMap<BlockPos, Integer>();
        var processedMode = new HashMap<BlockPos, Integer>();
        var signalFedPoweredRails = new HashSet<BlockPos>();
        var railWatchers = new HashMap<BlockPos, Set<BlockPos>>();
        queue.add(startImm);
        visitedMode.put(startImm, MODE_NEIGHBOR | MODE_SIGNAL);

        while (!queue.isEmpty()) {
            BlockPos p = queue.poll();
            int mode = visitedMode.getOrDefault(p, 0);
            int done = processedMode.getOrDefault(p, 0);
            int todo = mode & ~done;
            if (todo == 0) continue;
            processedMode.put(p, done | todo);

            BlockState st = loadedState(level, p);
            if (st == null) return false;
            if (st.isAir()) continue;
            Block b = st.getBlock();
            if (b instanceof MatterMonitorBlock) continue;
            if (!isRegionLoaded(level, p, PROPAGATION_RADIUS_PLAIN)) return false;

            // Direct neighborChanged on a torch or surviving diode only schedules a tick (no setBlock / gameEvent / updateShape);
            // when reached via updateShape (e.g. sitting on an opening trapdoor), it can break and notify Manhattan <= 2.
            if (p.equals(startImm) && (todo & MODE_SHAPE) == 0
                    && (b instanceof RedstoneTorchBlock || (b instanceof DiodeBlock && st.canSurvive(level, p)))) {
                continue;
            }
            // Only check GameEvent listeners when this node can synchronously emit a GameEvent or self-destroy
            // via updateShape (lamps, copper bulbs, rails, surviving wire/diodes etc. emit no GameEvent on neighborChanged).
            if (((todo & MODE_SHAPE) != 0 || !isGameEventFreeOnNeighborChanged(b, st, level, p))
                    && !areGameEventListenersLoaded(level, p)) {
                return false;
            }

            if (b instanceof PistonBaseBlock) {
                if (!isRegionLoaded(level, p, PROPAGATION_RADIUS_PISTON)) return false;
                continue;
            }
            if (b instanceof PistonHeadBlock) {
                if (!isRegionLoaded(level, p, PROPAGATION_RADIUS_PISTON + 1)) return false;
                if ((todo & MODE_SHAPE) != 0 && !enqueueDirectNeighbors(level, p, MODE_BOTH, queue, visitedMode)) {
                    return false;
                }
                continue;
            }
            if (b instanceof TripWireHookBlock) {
                if (!traceTripWireHook(level, p, st, queue, visitedMode)) return false;
                continue;
            }
            if (b instanceof TripWireBlock) {
                if (!traceTripWire(level, p, queue, visitedMode)) return false;
                continue;
            }
            if (b instanceof SpongeBlock) {
                if (!traceSpongeWater(level, p, queue, visitedMode)) return false;
                continue;
            }
            if (b instanceof RedStoneWireBlock) {
                // Wire updates notify Manhattan <= 2 via neighborChanged (signal source!) and 6 direct neighbors via setBlock(..., 2) updateShape.
                if (!enqueueManhattanTwo(level, p, MODE_BOTH | MODE_SIGNAL, MODE_NEIGHBOR | MODE_SIGNAL, queue, visitedMode)) return false;
                continue;
            }
            if (b instanceof DiodeBlock || b instanceof RedstoneTorchBlock || st.isSignalSource()) {
                if (!enqueueManhattanTwo(level, p, MODE_BOTH | MODE_SIGNAL, MODE_NEIGHBOR | MODE_SIGNAL, queue, visitedMode)) return false;
                continue;
            }
            if (b instanceof LiquidBlock) {
                // LiquidBlock.updateShape only schedules fluid ticks; neighborChanged only mutates synchronously when a
                // fluid interaction (e.g. Lava + Water/SoulSoil/BlueIce or modded FluidInteractionRegistry) fires at p.
                if ((todo & MODE_NEIGHBOR) == 0) continue;
                var selfFluid = st.getFluidState().getType();
                boolean possibleInteraction = !st.getFluidState().is(FluidTags.WATER);
                for (Direction d : Direction.values()) {
                    BlockState ns = loadedState(level, p.relative(d));
                    if (ns == null) return false;
                    if (!possibleInteraction && !ns.getFluidState().isEmpty() && !ns.getFluidState().is(selfFluid)) {
                        possibleInteraction = true;
                    }
                }
                if (possibleInteraction) {
                    for (Direction d : Direction.values()) {
                        BlockPos np = p.relative(d);
                        BlockState ns = loadedState(level, np);
                        if (ns == null) return false;
                        // Fluid conversion at p never chains synchronously across identical fluid blocks.
                        if (ns.getBlock() instanceof LiquidBlock && ns.getFluidState().is(selfFluid)) continue;
                        if (!enqueueReactive(level, np, MODE_BOTH, queue, visitedMode)) return false;
                    }
                }
                continue;
            }
            if (b instanceof PoweredRailBlock rail) {
                boolean directSignalFeed = (todo & (MODE_SIGNAL | MODE_SHAPE)) != 0;
                boolean promotedFlip = (todo & MODE_RAIL_FLIP) != 0;
                if (!tracePoweredRail(level, p, st, rail, directSignalFeed, promotedFlip,
                        signalFedPoweredRails, railWatchers, queue, visitedMode, processedMode)) {
                    return false;
                }
                continue;
            }
            if (b instanceof BaseRailBlock) {
                if (!traceGeneralRail(level, p, st, todo, queue, visitedMode)) return false;
                continue;
            }
            if ((todo & MODE_SHAPE) == 0 && isShapeOnlyOnNeighborChanged(b)) {
                // Direct neighborChanged on these Vanilla blocks only uses setBlock(..., 2) (updateShape, no Flag 3).
                if (!enqueueDirectNeighbors(level, p, MODE_SHAPE, queue, visitedMode)) return false;
                continue;
            }
            // Any other reactive block (copper bulbs, note blocks, bells, shelves, TNT, breaking attachments, etc.)
            // or a block reached via updateShape may emit updateShape and/or Flag-3 neighborChanged on its 6 neighbors.
            if (!enqueueDirectNeighbors(level, p, MODE_BOTH, queue, visitedMode)) return false;
        }
        return true;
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
                for (ChunkPos cp : loadedChunks) {
                    enqueueMonitorsNearChunk(level, cp, refreshedMasters);
                }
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

    private static void enqueueMonitorsNearChunk(ServerLevel level, ChunkPos cp, Set<BlockPos> refreshedMasters) {
        // Snapshot monitor positions BEFORE any refreshTelemetryNow() call so an active alarm cannot mutate
        // LevelChunk.blockEntities (e.g. trapdoor breaking a comparator in the same chunk) during iteration (P1-02).
        // Scan up to +-3 chunks so a 32-block remote target whose adjacent Double Chest half loads 1 chunk further still refreshes (P2-02).
        var monitorPositions = new ArrayList<BlockPos>();
        var localMonitorPositions = new HashSet<BlockPos>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cp.x() + dx, cp.z() + dz);
                if (chunk == null) continue;
                boolean self = dx == 0 && dz == 0;
                boolean localRing = Math.abs(dx) <= 1 && Math.abs(dz) <= 1;
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    if (!(be instanceof MatterMonitorBlockEntity monitor) || monitor.isRemoved()) continue;
                    BlockPos pos = monitor.getBlockPos();
                    boolean localMatch = self || (localRing && isWithinChunkMargin(pos, cp, PROPAGATION_RADIUS_PISTON + 2));
                    BlockPos remote = monitor.remoteTargetPos();
                    boolean remoteNearChunk = remote != null
                            && Math.abs((remote.getX() >> 4) - cp.x()) <= 1
                            && Math.abs((remote.getZ() >> 4) - cp.z()) <= 1;
                    if (!localMatch && !remoteNearChunk) {
                        continue;
                    }
                    BlockPos imm = pos.immutable();
                    monitorPositions.add(imm);
                    if (localMatch) localMonitorPositions.add(imm);
                }
            }
        }
        for (BlockPos pos : monitorPositions) {
            LevelChunk chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null || !(chunk.getBlockEntity(pos) instanceof MatterMonitorBlockEntity monitor) || monitor.isRemoved()) {
                continue;
            }
            BlockState state = chunk.getBlockState(pos);
            if (state.getBlock() instanceof MatterMonitorBlock) {
                MatterMonitorBlockEntity master = monitor.findLoadedWallMaster();
                if (master != null && needsPreFlushRefresh(master) && refreshedMasters.add(master.getBlockPos().immutable())) {
                    master.refreshTelemetryNow();
                }
                if (localMonitorPositions.contains(pos)) {
                    enqueueDeferredAlarmTargets(level, pos, state.getValue(FACING));
                }
            }
        }
    }

    private static boolean isWithinChunkMargin(BlockPos pos, ChunkPos cp, int margin) {
        int minX = cp.getMinBlockX() - margin;
        int maxX = cp.getMaxBlockX() + margin;
        int minZ = cp.getMinBlockZ() - margin;
        int maxZ = cp.getMaxBlockZ() + margin;
        return pos.getX() >= minX && pos.getX() <= maxX && pos.getZ() >= minZ && pos.getZ() <= maxZ;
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
