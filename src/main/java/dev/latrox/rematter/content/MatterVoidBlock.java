package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import java.util.List;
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
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** 1x1 solid-state Universal Void / Matter Annihilator destroying filtered Items, Fluids, and Gases safely. */
public final class MatterVoidBlock extends Block implements EntityBlock {
    public static final MapCodec<MatterVoidBlock> CODEC = simpleCodec(MatterVoidBlock::new);
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;

    public MatterVoidBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return Shapes.block(); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) { return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite()); }
    @Override protected BlockState rotate(BlockState state, Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, Mirror mirror) { return rotate(state, mirror.getRotation(state.getValue(FACING))); }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (!level.isClientSide() && state.getBlock() != oldState.getBlock()) level.scheduleTick(pos, this, 1);
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new MatterVoidBlockEntity(pos, state); }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) mv.placedBy(placer, stack);
    }

    @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData, Player player) {
        return includeData ? ItemStack.EMPTY : new ItemStack(this);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                  ItemStack toolStack, boolean willHarvest, FluidState fluid) {
        if (!level.isClientSide() && (!(level.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) || !mv.canRemove(player))) {
            return false;
        }
        return super.onDestroyedByPlayer(state, level, pos, player, toolStack, willHarvest, fluid);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        var main = new ItemStack(this);
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof MatterVoidBlockEntity mv) {
            CustomNames.applyToStack(main, mv.customName());
        }
        return List.of(main);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof MatterVoidBlockEntity mv) {
            if (!level.isClientSide() && level.mayInteract(player, pos) && mv.interact(player)) {
                if (player.isShiftKeyDown()) {
                    var side = MachinePortMode.Side.local(state.getValue(FACING), hit.getDirection());
                    if (side == MachinePortMode.Side.FRONT) {
                        player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("port.rematter.closed.front"));
                    } else if (mv.stepPortMode(side, true)) {
                        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("port.rematter.side_mode",
                                side.label(), mv.portMode(side).label()));
                        ModSounds.play(level, pos, ModSounds.PORT_CYCLE);
                    }
                } else if (player instanceof ServerPlayer server) {
                    server.openMenu(mv, mv::writeMenuInit);
                }
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
}
