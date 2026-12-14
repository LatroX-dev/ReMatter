package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import org.jspecify.annotations.Nullable;

/**
 * Inline Fluid & Gas Pipe Valve (exact Matter Cable Relay axial silhouette in brushed steel + Mint):
 * sits along one axis (FACING <-> OPPOSITE), supports Redstone gating, Bidirectional or One-Way flow,
 * throughput rate limits, and Whitelist/Blacklist Fluid/Gas/Chemical filtering — never cross-bridging
 * Fluid Pipes with Gas Pipes.
 */
public final class PipeValveBlock extends Block implements EntityBlock {
    public static final MapCodec<PipeValveBlock> CODEC = simpleCodec(PipeValveBlock::new);
    public static final EnumProperty<Direction> FACING = BlockStateProperties.FACING;
    public static final BooleanProperty OPEN = BooleanProperty.create("open");
    public static final BooleanProperty DIRECTIONAL = BooleanProperty.create("directional");
    private static final Map<Direction, VoxelShape> SHAPES = buildShapes();

    private static Map<Direction, VoxelShape> buildShapes() {
        var map = new EnumMap<Direction, VoxelShape>(Direction.class);
        VoxelShape zShape = Shapes.or(box(5, 5, 0, 11, 11, 16), box(4, 4, 2, 12, 12, 14));
        VoxelShape xShape = Shapes.or(box(0, 5, 5, 16, 11, 11), box(2, 4, 4, 14, 12, 12));
        VoxelShape yShape = Shapes.or(box(5, 0, 5, 11, 16, 11), box(4, 2, 4, 12, 14, 12));
        map.put(Direction.NORTH, zShape);
        map.put(Direction.SOUTH, zShape);
        map.put(Direction.EAST, xShape);
        map.put(Direction.WEST, xShape);
        map.put(Direction.UP, yShape);
        map.put(Direction.DOWN, yShape);
        return map;
    }

    public PipeValveBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(OPEN, true)
                .setValue(DIRECTIONAL, false));
    }

    public static boolean connectsSide(BlockState state, Direction side) {
        Direction facing = state.getValue(FACING);
        return side == facing || side == facing.getOpposite();
    }

    private static boolean isAttachableNeighbor(Level level, BlockPos neighborPos, Direction faceOnNeighbor) {
        if (!TransportPipeBlock.isChunkLoaded(level, neighborPos)) return false;
        BlockState state = level.getBlockState(neighborPos);
        Block block = state.getBlock();
        if (block instanceof TransportPipeBlock) return true;
        if (block instanceof PipeValveBlock) return connectsSide(state, faceOnNeighbor);
        if (block instanceof ChemicalTankBlock) return ChemicalTankBlock.connectsSide(state, faceOnNeighbor);
        if (block instanceof StorageBinBlock) {
            return !(level.getBlockEntity(neighborPos) instanceof StorageBinBlockEntity bin)
                    || (!bin.locked() && bin.worldSideMode(faceOnNeighbor) != StorageBinSideMode.DISABLED);
        }
        if (block instanceof FluidPumpBlock || block instanceof ChargingPadBlock || block instanceof MatterVoidBlock) {
            return true;
        }
        if (block instanceof MachinePortBlock) {
            var mode = state.getValue(MachinePortBlock.MODE);
            return mode.allows(MachinePortMode.FLUID_INPUT) || mode.allows(MachinePortMode.FLUID_OUTPUT)
                    || mode.allows(MachinePortMode.CHEMICAL)
                    || mode.allows(MachinePortMode.ITEM_INPUT) || mode.allows(MachinePortMode.ITEM_OUTPUT);
        }
        if (block instanceof MachineBlock) {
            return level.getBlockEntity(neighborPos) instanceof MachineBlockEntity m
                    && (m.allowsPort(faceOnNeighbor, MachinePortMode.FLUID_INPUT)
                    || m.allowsPort(faceOnNeighbor, MachinePortMode.FLUID_OUTPUT)
                    || m.allowsPort(faceOnNeighbor, MachinePortMode.CHEMICAL)
                    || m.allowsPort(faceOnNeighbor, MachinePortMode.ITEM_INPUT)
                    || m.allowsPort(faceOnNeighbor, MachinePortMode.ITEM_OUTPUT));
        }
        if (!state.isAir() && level instanceof ServerLevel server) {
            if (server.getCapability(Capabilities.Fluid.BLOCK, neighborPos, state, null, faceOnNeighbor) != null) return true;
            if (PipeNetwork.isExternalBlockChunkSafe(server, neighborPos)
                    && server.getCapability(Capabilities.Item.BLOCK, neighborPos, state, null, faceOnNeighbor) != null) return true;
            if (GasExternalBridge.hasExternalEndpoint(server, neighborPos, faceOnNeighbor)) return true;
        }
        return false;
    }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING, OPEN, DIRECTIONAL); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return SHAPES.get(state.getValue(FACING)); }

    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        boolean sneaking = context.getPlayer() != null && context.getPlayer().isShiftKeyDown();
        if (!sneaking) {
            for (Direction axisDir : new Direction[]{Direction.NORTH, Direction.EAST, Direction.UP}) {
                boolean a = isAttachableNeighbor(level, pos.relative(axisDir), axisDir.getOpposite());
                boolean b = isAttachableNeighbor(level, pos.relative(axisDir.getOpposite()), axisDir);
                if (a && b) return defaultBlockState().setValue(FACING, axisDir).setValue(OPEN, true);
            }
            Direction clicked = context.getClickedFace().getOpposite();
            if (isAttachableNeighbor(level, pos.relative(clicked), clicked.getOpposite())) {
                return defaultBlockState().setValue(FACING, clicked).setValue(OPEN, true);
            }
            for (Direction d : Direction.values()) {
                BlockPos adj = pos.relative(d);
                if (TransportPipeBlock.isChunkLoaded(level, adj)
                        && level.getBlockState(adj).getBlock() instanceof TransportPipeBlock) {
                    return defaultBlockState().setValue(FACING, d).setValue(OPEN, true);
                }
            }
            for (Direction d : Direction.values()) {
                if (isAttachableNeighbor(level, pos.relative(d), d.getOpposite())) {
                    return defaultBlockState().setValue(FACING, d).setValue(OPEN, true);
                }
            }
        }
        Direction fallback = sneaking
                ? context.getNearestLookingDirection().getOpposite()
                : context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(FACING, fallback).setValue(OPEN, true);
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, Mirror mirror) { return rotate(state, mirror.getRotation(state.getValue(FACING))); }

    @Override protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock, @Nullable Orientation orientation, boolean movedByPiston) {
        super.neighborChanged(state, level, pos, neighborBlock, orientation, movedByPiston);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) {
            valve.refreshNow();
        }
    }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (level.isClientSide()) return;
        boolean replaced = state.getBlock() != oldState.getBlock();
        boolean rotated = !replaced && state.getValue(FACING) != oldState.getValue(FACING);
        if (replaced || rotated) {
            level.scheduleTick(pos, this, 1);
            level.invalidateCapabilities(pos);
            if (level instanceof ServerLevel server) {
                TransportPipeBlock.refreshAround(server, pos);
                server.updateNeighborsAt(pos, this);
            }
        }
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        level.invalidateCapabilities(pos);
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        TransportPipeBlock.refreshAround(level, pos);
        if (level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) valve.refreshNow();
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new PipeValveBlockEntity(pos, state);
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) {
            valve.placedBy(placer, stack);
        }
    }

    @Override public net.minecraft.world.item.ItemStack getCloneItemStack(net.minecraft.world.level.LevelReader level, BlockPos pos, BlockState state,
                                                 boolean includeData, Player player) {
        if (includeData && (!(level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve)
                || !valve.canRemove(player))) return ItemStack.EMPTY;
        return new ItemStack(this);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                  ItemStack toolStack, boolean willHarvest, net.minecraft.world.level.material.FluidState fluid) {
        if (!level.isClientSide() && (!(level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve)
                || !valve.canRemove(player))) return false;
        return super.onDestroyedByPlayer(state, level, pos, player, toolStack, willHarvest, fluid);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        var main = new ItemStack(this);
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof PipeValveBlockEntity valve) {
            CustomNames.applyToStack(main, valve.customName());
        }
        return List.of(main);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof PipeValveBlockEntity valve) {
            if (player instanceof ServerPlayer server && valve.interact(player)) {
                valve.refreshNow();
                server.openMenu(valve, valve::writeMenuInit);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
}
