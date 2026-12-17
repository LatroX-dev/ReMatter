package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.jspecify.annotations.Nullable;

/**
 * 6-way modular ReMatter Fluid Pipe (clear glass + tier edges, 1k/8k/64k mB/t) and
 * Gas Pipe (opaque pressurized steel + tier edges, 1k/8k/64k u/t).
 * Uses 6 boolean blockstate arm flags (64 states per pipe = 384 total across all 6 variants)
 * with exact per-side {@link PipeConnectionMode} carried via {@link TransportPipeBlockEntity} ModelData.
 * Fluid Pipes and Gas Pipes strictly never cross-connect with each other or with Matter Cables.
 */
public final class TransportPipeBlock extends Block implements EntityBlock {
    public static final MapCodec<TransportPipeBlock> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            propertiesCodec(),
            Codec.STRING.fieldOf("medium").xmap(PipeMedium::byName, PipeMedium::id).forGetter(TransportPipeBlock::medium),
            Codec.STRING.fieldOf("tier").xmap(PipeTier::byName, PipeTier::name).forGetter(TransportPipeBlock::tier)
    ).apply(i, TransportPipeBlock::new));

    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;
    public static final BooleanProperty UP = BlockStateProperties.UP;
    public static final BooleanProperty DOWN = BlockStateProperties.DOWN;

    public static final Map<Direction, BooleanProperty> SIDE_PROPS = Map.of(
            Direction.NORTH, NORTH, Direction.SOUTH, SOUTH,
            Direction.EAST, EAST, Direction.WEST, WEST,
            Direction.UP, UP, Direction.DOWN, DOWN);

    private static final VoxelShape CORE_JUNCTION = box(5.5, 5.5, 5.5, 10.5, 10.5, 10.5);
    private static final VoxelShape CORE_STRAIGHT = box(6, 6, 6, 10, 10, 10);
    private static final Map<Direction, VoxelShape> ARM_SHAPES = buildArmShapes();
    private static final Map<Direction, VoxelShape> FLANGE_SHAPES = buildFlangeShapes();
    private static final VoxelShape[] SHAPE_CACHE = new VoxelShape[64];

    private static Map<Direction, VoxelShape> buildArmShapes() {
        var map = new EnumMap<Direction, VoxelShape>(Direction.class);
        map.put(Direction.NORTH, box(5.5, 5.5, 0, 10.5, 10.5, 6));
        map.put(Direction.SOUTH, box(5.5, 5.5, 10, 10.5, 10.5, 16));
        map.put(Direction.WEST, box(0, 5.5, 5.5, 6, 10.5, 10.5));
        map.put(Direction.EAST, box(10, 5.5, 5.5, 16, 10.5, 10.5));
        map.put(Direction.DOWN, box(5.5, 0, 5.5, 10.5, 6, 10.5));
        map.put(Direction.UP, box(5.5, 10, 5.5, 10.5, 16, 10.5));
        return map;
    }

    /** 8x8 stepped adapter flange + 6x6 collar outline shapes for EXTRACT / INSERT / CONFIGURED endpoints (all 6 directions). */
    private static Map<Direction, VoxelShape> buildFlangeShapes() {
        var map = new EnumMap<Direction, VoxelShape>(Direction.class);
        map.put(Direction.NORTH, Shapes.or(box(4, 4, 0, 12, 12, 2), box(5, 5, 2, 11, 11, 3)));
        map.put(Direction.SOUTH, Shapes.or(box(4, 4, 14, 12, 12, 16), box(5, 5, 13, 11, 11, 14)));
        map.put(Direction.WEST, Shapes.or(box(0, 4, 4, 2, 12, 12), box(2, 5, 5, 3, 11, 11)));
        map.put(Direction.EAST, Shapes.or(box(14, 4, 4, 16, 12, 12), box(13, 5, 5, 14, 11, 11)));
        map.put(Direction.DOWN, Shapes.or(box(4, 0, 4, 12, 2, 12), box(5, 2, 5, 11, 3, 11)));
        map.put(Direction.UP, Shapes.or(box(4, 14, 4, 12, 16, 12), box(5, 13, 5, 11, 14, 11)));
        return map;
    }

    private final PipeMedium medium;
    private final PipeTier tier;

    public TransportPipeBlock(Properties properties, PipeMedium medium, PipeTier tier) {
        super(properties);
        this.medium = medium;
        this.tier = tier;
        registerDefaultState(stateDefinition.any()
                .setValue(NORTH, false)
                .setValue(SOUTH, false)
                .setValue(EAST, false)
                .setValue(WEST, false)
                .setValue(UP, false)
                .setValue(DOWN, false));
    }

    public PipeMedium medium() { return medium; }
    public PipeTier tier() { return tier; }

    public static boolean isConnected(BlockState state, Direction side) {
        return state.getValue(SIDE_PROPS.get(side));
    }

    public static PipeAxisShape axisShape(BlockState state) {
        return PipeAxisShape.of(
                isConnected(state, Direction.NORTH), isConnected(state, Direction.SOUTH),
                isConnected(state, Direction.EAST), isConnected(state, Direction.WEST),
                isConnected(state, Direction.UP), isConnected(state, Direction.DOWN));
    }

    public static PipeConnectionMode modeOn(Level level, BlockPos pos, Direction side) {
        if (level.getBlockEntity(pos) instanceof TransportPipeBlockEntity be) {
            return be.modeOn(side);
        }
        BlockState state = level.getBlockState(pos);
        return state.getBlock() instanceof TransportPipeBlock && isConnected(state, side)
                ? PipeConnectionMode.PIPE : PipeConnectionMode.NONE;
    }

    static boolean isChunkLoaded(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            return server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) != null;
        }
        return LoadedChunks.contains(level, pos);
    }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(NORTH, SOUTH, EAST, WEST, UP, DOWN);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int mask = 0;
        for (Direction d : Direction.values()) {
            if (isConnected(state, d)) mask |= (1 << d.ordinal());
        }
        VoxelShape base = SHAPE_CACHE[mask];
        if (base == null) {
            boolean straight = PipeAxisShape.of(
                    isConnected(state, Direction.NORTH), isConnected(state, Direction.SOUTH),
                    isConnected(state, Direction.EAST), isConnected(state, Direction.WEST),
                    isConnected(state, Direction.UP), isConnected(state, Direction.DOWN)) != PipeAxisShape.JUNCTION;
            VoxelShape shape = straight ? CORE_STRAIGHT : CORE_JUNCTION;
            for (Direction d : Direction.values()) {
                if ((mask & (1 << d.ordinal())) != 0) shape = Shapes.or(shape, ARM_SHAPES.get(d));
            }
            base = SHAPE_CACHE[mask] = shape;
        }
        if (mask != 0 && level.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe) {
            VoxelShape withFlanges = base;
            for (Direction d : Direction.values()) {
                if ((mask & (1 << d.ordinal())) == 0) continue;
                PipeConnectionMode cm = pipe.modeOn(d);
                if (cm == PipeConnectionMode.EXTRACT || cm == PipeConnectionMode.INSERT || cm == PipeConnectionMode.CONFIGURED) {
                    withFlanges = Shapes.or(withFlanges, FLANGE_SHAPES.get(d));
                }
            }
            return withFlanges;
        }
        return base;
    }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return computeState(context.getLevel(), context.getClickedPos(), defaultBlockState(), null, null);
    }

    @Override protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks,
                                               BlockPos pos, Direction direction, BlockPos neighborPos,
                                               BlockState neighborState, RandomSource random) {
        if (level instanceof Level world) {
            TransportPipeBlockEntity pipe = world.getBlockEntity(pos) instanceof TransportPipeBlockEntity be ? be : null;
            return computeState(world, pos, state, pipe, null);
        }
        return state;
    }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                             @Nullable Orientation orientation, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, orientation, movedByPiston);
        if (!level.isClientSide() && level instanceof ServerLevel server) {
            if (server.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe) {
                pipe.wakeExtract();
            }
            refreshPipe(server, pos);
        }
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (!level.isClientSide() && level instanceof ServerLevel server) {
            if (state.getBlock() != oldState.getBlock()) {
                server.scheduleTick(pos, this, 1);
            }
            server.invalidateCapabilities(pos);
            refreshAround(server, pos);
        }
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        level.invalidateCapabilities(pos);
        refreshAround(level, pos);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        refreshPipe(level, pos);
        refreshAround(level, pos);
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe) {
            pipe.placedBy(placer);
            if (level instanceof ServerLevel server) {
                refreshPipe(server, pos);
                refreshAround(server, pos);
            }
        }
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new TransportPipeBlockEntity(pos, state);
    }

    public static boolean isDeviceConnector(TransportPipeBlockEntity pipe, Direction dir) {
        PipeConnectionMode mode = pipe.modeOn(dir);
        return mode == PipeConnectionMode.EXTRACT
                || mode == PipeConnectionMode.INSERT
                || mode == PipeConnectionMode.CONFIGURED;
    }

    @Override protected net.minecraft.world.InteractionResult useWithoutItem(
            BlockState state, Level level, BlockPos pos, net.minecraft.world.entity.player.Player player,
            net.minecraft.world.phys.BlockHitResult hit) {
        if (!player.getMainHandItem().isEmpty() || player.isSpectator()) {
            return net.minecraft.world.InteractionResult.PASS;
        }
        if (player.isShiftKeyDown()) {
            if (!(level instanceof ServerLevel server)) return net.minecraft.world.InteractionResult.SUCCESS;
            return toggleSideInteraction(player, server, pos, hit);
        }
        if (!(level.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe)) {
            return net.minecraft.world.InteractionResult.PASS;
        }
        Direction dir = targetedSide(pos, hit.getLocation(), hit.getDirection());
        if (!isDeviceConnector(pipe, dir)) {
            return net.minecraft.world.InteractionResult.PASS;
        }
        if (!(level instanceof ServerLevel server)) return net.minecraft.world.InteractionResult.SUCCESS;
        if (!server.mayInteract(player, pos) || !pipe.interact(player)) {
            return net.minecraft.world.InteractionResult.FAIL;
        }
        if (player instanceof net.minecraft.server.level.ServerPlayer sp) {
            sp.openMenu(pipe.connectorMenuProvider(dir), buf -> pipe.writeConnectorMenuInit(buf, dir));
        }
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    static net.minecraft.world.InteractionResult toggleSideInteraction(
            net.minecraft.world.entity.player.Player player, ServerLevel server, BlockPos pos,
            net.minecraft.world.phys.BlockHitResult hit) {
        if (!server.mayInteract(player, pos)) {
            return net.minecraft.world.InteractionResult.FAIL;
        }
        if (!(server.getBlockEntity(pos) instanceof TransportPipeBlockEntity pipe)) {
            return net.minecraft.world.InteractionResult.FAIL;
        }
        if (pipe.locked()) {
            player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("status.rematter.unknown_schema"));
            return net.minecraft.world.InteractionResult.FAIL;
        }
        if (!pipe.canAccess(player)) {
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("message.rematter.private_machine"));
            return net.minecraft.world.InteractionResult.FAIL;
        }
        Direction dir = targetedSide(pos, hit.getLocation(), hit.getDirection());
        if (!pipe.cycleSideOverride(player, dir, true)) return net.minecraft.world.InteractionResult.FAIL;
        player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("port.rematter.pipe_side_mode",
                net.minecraft.network.chat.Component.translatable("direction.rematter." + dir.getName()),
                net.minecraft.network.chat.Component.translatable("port.rematter.pipe_mode." + pipe.sideOverride(dir).getSerializedName())));
        ModSounds.play(server, pos, ModSounds.WRENCH_CONFIGURE, 1.0F, 0.96F + server.getRandom().nextFloat() * 0.08F);
        return net.minecraft.world.InteractionResult.SUCCESS;
    }

    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ModContent.TRANSPORT_PIPE_ENTITY.get()) return null;
        return (world, pos, blockState, entity) -> ((TransportPipeBlockEntity) entity).serverTick();
    }

    /** Schedules non-loading arm & valve re-evaluation when a chunk loads or rejoins its neighbors. */
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel server) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        ChunkPos cp = chunk.getPos();
        scheduleChunkPipesAndValves(server, chunk, cp, true);
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] off : offsets) {
            LevelChunk neighbor = server.getChunkSource().getChunkNow(cp.x() + off[0], cp.z() + off[1]);
            if (neighbor != null) {
                scheduleChunkPipesAndValves(server, neighbor, cp, false);
            }
        }
    }

    /** Invalidates cached Valve redstone evaluations within radius 3 when a neighboring chunk unloads. */
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel server) || !(event.getChunk() instanceof LevelChunk chunk)) return;
        ChunkPos cp = chunk.getPos();
        int[][] offsets = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        for (int[] off : offsets) {
            LevelChunk neighbor = server.getChunkSource().getChunkNow(cp.x() + off[0], cp.z() + off[1]);
            if (neighbor == null) continue;
            for (BlockEntity be : neighbor.getBlockEntities().values()) {
                if (be instanceof PipeValveBlockEntity valve
                        && isWithinBorder(be.getBlockPos(), cp, PipeValveBlockEntity.REDSTONE_CHECK_RADIUS)) {
                    valve.invalidateGateCache();
                }
            }
        }
    }

    private static void scheduleChunkPipesAndValves(ServerLevel server, LevelChunk chunk, ChunkPos loadedPos, boolean isSelf) {
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            BlockPos pos = be.getBlockPos();
            if (be instanceof TransportPipeBlockEntity) {
                if (isSelf || isWithinBorder(pos, loadedPos, 1)) {
                    server.scheduleTick(pos, be.getBlockState().getBlock(), 1);
                }
            } else if (be instanceof PipeValveBlockEntity) {
                if (isSelf || isWithinBorder(pos, loadedPos, PipeValveBlockEntity.REDSTONE_CHECK_RADIUS)) {
                    server.scheduleTick(pos, be.getBlockState().getBlock(), 1);
                }
            }
        }
    }

    private static boolean isWithinBorder(BlockPos pos, ChunkPos loadedPos, int margin) {
        int minX = loadedPos.getMinBlockX() - margin;
        int maxX = loadedPos.getMaxBlockX() + margin;
        int minZ = loadedPos.getMinBlockZ() - margin;
        int maxZ = loadedPos.getMaxBlockZ() + margin;
        return pos.getX() >= minX && pos.getX() <= maxX && pos.getZ() >= minZ && pos.getZ() <= maxZ;
    }

    public static void refreshAround(ServerLevel level, BlockPos center) {
        for (Direction d : Direction.values()) {
            BlockPos adj = center.relative(d);
            if (level.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4) == null) continue;
            if (level.getBlockState(adj).getBlock() instanceof TransportPipeBlock) {
                refreshPipe(level, adj);
            }
        }
    }

    public static void refreshPipe(ServerLevel level, BlockPos pos) {
        if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) return;
        BlockState cur = level.getBlockState(pos);
        if (!(cur.getBlock() instanceof TransportPipeBlock block)) return;
        TransportPipeBlockEntity be = level.getBlockEntity(pos) instanceof TransportPipeBlockEntity p ? p : null;
        var computed = new EnumMap<Direction, PipeConnectionMode>(Direction.class);
        BlockState next = block.computeState(level, pos, cur, be, computed);
        boolean modesChanged = be != null && be.updateComputedModes(computed);
        boolean stateChanged = !next.equals(cur);
        if (stateChanged) {
            level.setBlock(pos, next, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
        if (modesChanged || stateChanged) {
            if (!stateChanged) {
                level.sendBlockUpdated(pos, cur, cur, Block.UPDATE_CLIENTS);
            }
            level.invalidateCapabilities(pos);
        }
    }

    public BlockState computeState(Level level, BlockPos pos, BlockState current,
                                   @Nullable TransportPipeBlockEntity pipe,
                                   @Nullable EnumMap<Direction, PipeConnectionMode> outModes) {
        BlockState result = current;
        for (Direction dir : Direction.values()) {
            PipeConnectionMode mode = resolveSide(level, pos, dir, pipe);
            if (outModes != null) outModes.put(dir, mode);
            result = result.setValue(SIDE_PROPS.get(dir), mode.isConnected());
        }
        return result;
    }

    public PipeConnectionMode resolveSide(Level level, BlockPos pos, Direction dir, @Nullable TransportPipeBlockEntity pipe) {
        PipeSideOverride override = pipe == null ? PipeSideOverride.AUTO : pipe.sideOverride(dir);
        if (override == PipeSideOverride.DISABLED) return PipeConnectionMode.NONE;

        BlockPos adjPos = pos.relative(dir);
        if (!isChunkLoaded(level, adjPos)) {
            return PipeConnectionMode.NONE;
        }
        BlockState adjState = level.getBlockState(adjPos);
        Block adjBlock = adjState.getBlock();
        Direction faceOnAdj = dir.getOpposite();
        UUID selfOwner = pipe == null ? null : pipe.owner();
        SecurityMode selfMode = pipe == null ? SecurityMode.PUBLIC : pipe.securityMode();

        // 1. Same-medium Transport Pipe (never cross-connects Fluid <-> Gas, obeys visibility & mutual security!)
        if (adjBlock instanceof TransportPipeBlock otherPipe) {
            if (otherPipe.medium != this.medium) return PipeConnectionMode.NONE;
            if (level.getBlockEntity(adjPos) instanceof TransportPipeBlockEntity otherBe) {
                if (otherBe.locked() || otherBe.sideOverride(faceOnAdj) == PipeSideOverride.DISABLED) return PipeConnectionMode.NONE;
                if (level instanceof ServerLevel server
                        && (selfMode != otherBe.securityMode()
                        || !MachineAccess.canLinkCable(server, selfOwner, selfMode, otherBe.owner(), otherBe.securityMode()))) {
                    return PipeConnectionMode.NONE;
                }
            }
            return PipeConnectionMode.PIPE;
        }

        // 2. Inline Pipe Valve along its axis (obeys visibility & mutual security!)
        if (adjBlock instanceof PipeValveBlock) {
            if (!PipeValveBlock.connectsSide(adjState, faceOnAdj)) return PipeConnectionMode.NONE;
            if (level instanceof ServerLevel server && level.getBlockEntity(adjPos) instanceof PipeValveBlockEntity valve) {
                if (valve.locked()
                        || selfMode != valve.securityMode()
                        || !MachineAccess.canLinkCable(server, selfOwner, selfMode, valve.owner(), valve.securityMode())) {
                    return PipeConnectionMode.NONE;
                }
            }
            return PipeConnectionMode.PIPE;
        }

        // 3. Matter Level Emitter (fluid/gas monitoring sensor, obeys visibility & access control!)
        if (adjBlock instanceof MatterLevelEmitterBlock) {
            if (!MatterLevelEmitterBlock.connectsSide(adjState, faceOnAdj)) return PipeConnectionMode.NONE;
            if (level instanceof ServerLevel server && level.getBlockEntity(adjPos) instanceof MatterLevelEmitterBlockEntity emitter) {
                if (!MachineMatterNetwork.visible(emitter.securityMode(), selfMode)
                        || !MachineAccess.canConnectCableToDevice(server, selfOwner, selfMode, emitter.owner(), emitter.securityMode())) {
                    return PipeConnectionMode.NONE;
                }
            }
            return PipeConnectionMode.NORMAL;
        }

        // 4. Endpoints (ReMatter Pressurized Tank, ReMatter Machine/Port, or modded Fluid/Mekanism Chemical handler!)
        if (!isValidEndpoint(level, adjPos, adjState, faceOnAdj, selfOwner, selfMode)) {
            return PipeConnectionMode.NONE;
        }
        return switch (override) {
            case EXTRACT -> PipeConnectionMode.EXTRACT;
            case INSERT -> PipeConnectionMode.INSERT;
            case AUTO -> (pipe != null && !pipe.connectorConfig(dir).isDefault())
                    ? PipeConnectionMode.CONFIGURED : PipeConnectionMode.NORMAL;
            case DISABLED -> PipeConnectionMode.NONE;
        };
    }

    public boolean isValidEndpoint(Level level, BlockPos adjPos, BlockState adjState, Direction faceOnAdj,
                                   @Nullable UUID pipeOwner, SecurityMode pipeMode) {
        Block adjBlock = adjState.getBlock();
        if (adjBlock instanceof MatterCableBlock || adjBlock instanceof MatterCableRelayBlock) return false;
        if (adjBlock instanceof MatterVoidBlock) {
            if (level.getBlockEntity(adjPos) instanceof MatterVoidBlockEntity mv) {
                if (mv.locked() || !mv.automationAllowed()) return false;
                if (level instanceof ServerLevel) {
                    return mv.allowsPipeInput(faceOnAdj, medium, new PipeNetwork.AccessContext(pipeOwner, pipeMode));
                }
                return mv.worldPortMode(faceOnAdj) != MachinePortMode.DISABLED;
            }
            return false;
        }
        if (adjBlock instanceof ChemicalTankBlock) {
            if (medium == PipeMedium.ITEM) return false;
            if (!ChemicalTankBlock.connectsSide(adjState, faceOnAdj)) return false;
            if (level.getBlockEntity(adjPos) instanceof ChemicalTankBlockEntity tank) {
                if (tank.locked()) return false;
                if (level instanceof ServerLevel server
                        && (!MachineMatterNetwork.visible(pipeMode, tank.securityMode())
                        || !MachineAccess.canConnectCableToDevice(server, pipeOwner, pipeMode, tank.owner(), tank.securityMode()))) {
                    return false;
                }
                return medium == PipeMedium.FLUID ? tank.allowsFluidPipe(faceOnAdj) : tank.allowsGasPipe(faceOnAdj);
            }
            return true;
        }
        if (medium == PipeMedium.ITEM) {
            if (adjBlock instanceof StorageBinBlock) {
                if (level.getBlockEntity(adjPos) instanceof StorageBinBlockEntity bin) {
                    if (bin.locked() || !bin.automationAllowed()) return false;
                    if (bin.worldSideMode(faceOnAdj) == StorageBinSideMode.DISABLED) return false;
                    if (level instanceof ServerLevel server) {
                        return bin.allowsPipeAccess(faceOnAdj, new PipeNetwork.AccessContext(pipeOwner, pipeMode));
                    }
                    return true;
                }
                return false;
            }
            if (adjBlock instanceof ChargingPadBlock) {
                if (level.getBlockEntity(adjPos) instanceof ChargingPadBlockEntity pad) {
                    if (!pad.automationAllowed()) return false;
                    if (level instanceof ServerLevel) {
                        return pad.allowsPipeAccess(faceOnAdj, new PipeNetwork.AccessContext(pipeOwner, pipeMode));
                    }
                    return pad.worldPortMode(faceOnAdj).allows(MachinePortMode.ITEM_INPUT)
                            || pad.worldPortMode(faceOnAdj).allows(MachinePortMode.ITEM_OUTPUT);
                }
                return false;
            }
            if (adjBlock instanceof MachineBlock) {
                if (level.getBlockEntity(adjPos) instanceof MachineBlockEntity m) {
                    if (level instanceof ServerLevel) {
                        return m.canConnectPipe(medium, faceOnAdj, pipeOwner, pipeMode);
                    }
                    return !m.kind().isStorage() && !IndustrialStructure.isIndustrial(m.kind())
                            && (m.allowsPort(faceOnAdj, MachinePortMode.ITEM_INPUT)
                            || m.allowsPort(faceOnAdj, MachinePortMode.ITEM_OUTPUT));
                }
                return false;
            }
            if (adjBlock instanceof MachinePortBlock) {
                var mode = adjState.getValue(MachinePortBlock.MODE);
                if (!mode.allows(MachinePortMode.ITEM_INPUT) && !mode.allows(MachinePortMode.ITEM_OUTPUT)) return false;
                if (level instanceof ServerLevel server && level.getBlockEntity(adjPos) instanceof MachinePortBlockEntity port) {
                    var controller = port.controller(faceOnAdj);
                    return controller != null && controller.automation()
                            && MachineMatterNetwork.visible(pipeMode, controller.securityMode())
                            && MachineAccess.canConnectCableToDevice(server, pipeOwner, pipeMode,
                            controller.networkOwner(), controller.securityMode());
                }
                return true;
            }
            if (adjBlock instanceof dev.latrox.rematter.energy.EnergyCubeBlock) {
                if (level.getBlockEntity(adjPos) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube) {
                    if (cube.locked()) return false;
                    if (level instanceof ServerLevel server
                            && (!MachineMatterNetwork.visible(pipeMode, cube.securityMode())
                            || !MachineAccess.canConnectCableToDevice(server, pipeOwner, pipeMode, cube.owner(), cube.securityMode()))) {
                        return false;
                    }
                    return cube.sidedItems(faceOnAdj) != null;
                }
                return false;
            }
            if (pipeMode != SecurityMode.PUBLIC) return false;
            if (!adjState.isAir() && level instanceof ServerLevel server) {
                return PipeNetwork.isExternalBlockChunkSafe(server, adjPos)
                        && server.getCapability(Capabilities.Item.BLOCK, adjPos, adjState, null, faceOnAdj) != null;
            }
            return !adjState.isAir() && level.getCapability(Capabilities.Item.BLOCK, adjPos, adjState, null, faceOnAdj) != null;
        }
        if (medium == PipeMedium.FLUID) {
            if (adjBlock instanceof FluidPumpBlock) {
                if (level.getBlockEntity(adjPos) instanceof FluidPumpBlockEntity pump) {
                    if (pump.locked() || !pump.automationAllowed()) return false;
                    if (level instanceof ServerLevel) {
                        return pump.allowsFluidPipeOutput(faceOnAdj, new PipeNetwork.AccessContext(pipeOwner, pipeMode));
                    }
                    return pump.worldPortMode(faceOnAdj).allows(MachinePortMode.FLUID_OUTPUT);
                }
                return false;
            }
            if (adjBlock instanceof MachineBlock) {
                if (level.getBlockEntity(adjPos) instanceof MachineBlockEntity m) {
                    if (level instanceof ServerLevel) {
                        return m.canConnectPipe(medium, faceOnAdj, pipeOwner, pipeMode);
                    }
                    return m.allowsPort(faceOnAdj, MachinePortMode.FLUID_INPUT)
                            || m.allowsPort(faceOnAdj, MachinePortMode.FLUID_OUTPUT);
                }
                return false;
            }
            if (adjBlock instanceof MachinePortBlock) {
                var mode = adjState.getValue(MachinePortBlock.MODE);
                if (!mode.allows(MachinePortMode.FLUID_INPUT) && !mode.allows(MachinePortMode.FLUID_OUTPUT)) return false;
                if (level instanceof ServerLevel server && level.getBlockEntity(adjPos) instanceof MachinePortBlockEntity port) {
                    var controller = port.controller(faceOnAdj);
                    return controller != null && controller.automation()
                            && (controller.kind().decomposition() || controller.kind().synthesis())
                            && MachineMatterNetwork.visible(pipeMode, controller.securityMode())
                            && MachineAccess.canConnectCableToDevice(server, pipeOwner, pipeMode,
                            controller.networkOwner(), controller.securityMode());
                }
                return true;
            }
            if (pipeMode != SecurityMode.PUBLIC) return false;
            if (!adjState.isAir() && level instanceof ServerLevel server) {
                return server.getCapability(Capabilities.Fluid.BLOCK, adjPos, adjState, null, faceOnAdj) != null;
            }
            return !adjState.isAir() && level.getCapability(Capabilities.Fluid.BLOCK, adjPos, adjState, null, faceOnAdj) != null;
        }
        // GAS medium: ReMatter storage machines (CHEMICAL port + automation + ownership) + external Mekanism chemical blocks
        if (adjBlock instanceof MachineBlock) {
            if (level.getBlockEntity(adjPos) instanceof MachineBlockEntity m) {
                if (level instanceof ServerLevel) {
                    return m.canConnectPipe(medium, faceOnAdj, pipeOwner, pipeMode);
                }
                return m.kind().isStorage() && m.allowsPort(faceOnAdj, MachinePortMode.CHEMICAL);
            }
            return false;
        }
        if (adjBlock instanceof MachinePortBlock) {
            return adjState.getValue(MachinePortBlock.MODE).allows(MachinePortMode.CHEMICAL)
                    && (!(level instanceof ServerLevel server)
                    || (level.getBlockEntity(adjPos) instanceof MachinePortBlockEntity port
                    && port.controller(faceOnAdj) instanceof MachineBlockEntity ctrl
                    && ctrl.chemicalAutomationAllowed()
                    && MachineMatterNetwork.visible(pipeMode, ctrl.securityMode())
                    && MachineAccess.canConnectCableToDevice(server, pipeOwner, pipeMode,
                    ctrl.networkOwner(), ctrl.securityMode())));
        }
        if (pipeMode != SecurityMode.PUBLIC) return false;
        return !adjState.isAir() && GasExternalBridge.hasExternalEndpoint(level, adjPos, faceOnAdj);
    }

    /** Picks the clicked arm when hitting a protruding arm (>0.20 from center), or the clicked face on the center hub. */
    public static Direction targetedSide(BlockPos pos, net.minecraft.world.phys.Vec3 hitLocation, Direction clickedFace) {
        double dx = hitLocation.x - (pos.getX() + 0.5);
        double dy = hitLocation.y - (pos.getY() + 0.5);
        double dz = hitLocation.z - (pos.getZ() + 0.5);
        double ax = Math.abs(dx), ay = Math.abs(dy), az = Math.abs(dz);
        double max = Math.max(ax, Math.max(ay, az));
        if (max > 0.20) {
            if (ax >= ay && ax >= az) return dx > 0 ? Direction.EAST : Direction.WEST;
            if (ay >= ax && ay >= az) return dy > 0 ? Direction.UP : Direction.DOWN;
            return dz > 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return clickedFace;
    }
}
