package dev.latrox.rematter.content;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Facing points away from the single attached device. Input and output are relative to the network. */
public final class QuantumConnectorBlock extends QuantumDeviceBlock {
    public enum Mode implements StringRepresentable {
        INPUT, OUTPUT, BIDIRECTIONAL;
        @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
    }
    public static final EnumProperty<Direction> FACING = BlockStateProperties.FACING;
    public static final EnumProperty<Mode> MODE = EnumProperty.create("mode", Mode.class);
    private static final VoxelShape[] SHAPES = new VoxelShape[6];
    static {
        SHAPES[Direction.UP.ordinal()] = box(3, 0, 3, 13, 3, 13);
        SHAPES[Direction.DOWN.ordinal()] = box(3, 13, 3, 13, 16, 13);
        SHAPES[Direction.SOUTH.ordinal()] = box(3, 3, 0, 13, 13, 3);
        SHAPES[Direction.NORTH.ordinal()] = box(3, 3, 13, 13, 13, 16);
        SHAPES[Direction.EAST.ordinal()] = box(0, 3, 3, 3, 13, 13);
        SHAPES[Direction.WEST.ordinal()] = box(13, 3, 3, 16, 13, 13);
    }

    public QuantumConnectorBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.UP).setValue(MODE, Mode.BIDIRECTIONAL));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING, MODE); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getClickedFace());
    }
    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        super.onPlace(state, level, pos, previous, moved);
        // onPlace runs just before the existing block entity gets the new facing.
        if (!level.isClientSide() && previous.is(this) && state.getValue(FACING) != previous.getValue(FACING)
                && level.getBlockEntity(pos) instanceof QuantumConnectorBlockEntity link && link.hasAnchorUpgrade()) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, Mirror mirror) { return rotate(state, mirror.getRotation(state.getValue(FACING))); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return SHAPES[state.getValue(FACING).ordinal()];
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new QuantumConnectorBlockEntity(pos, state); }
}
