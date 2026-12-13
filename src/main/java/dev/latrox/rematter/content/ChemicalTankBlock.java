package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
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
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import org.jspecify.annotations.Nullable;

/**
 * Visible 1x1 Pressurized Tank (4 tiers: 64 B / 256 B / 1,024 B / 4,096 B).
 * Losslessly stores any vanilla/modded fluid, any ReMatter liquid/gas substance, or any
 * non-radioactive Mekanism chemical with configurable per-side ReMatter ports and dynamic fill rendering.
 * Silent by design like Matter Drives and Energy Cubes.
 */
public final class ChemicalTankBlock extends Block implements EntityBlock {
    public static final MapCodec<ChemicalTankBlock> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            propertiesCodec(),
            Codec.STRING.optionalFieldOf("tier", PressurizedTankTier.BASIC.id())
                    .xmap(PressurizedTankTier::byName, PressurizedTankTier::id)
                    .forGetter(ChemicalTankBlock::tier)
    ).apply(i, ChemicalTankBlock::new));
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");

    private final PressurizedTankTier tier;

    public ChemicalTankBlock(Properties properties) {
        this(properties, PressurizedTankTier.BASIC);
    }

    public ChemicalTankBlock(Properties properties, PressurizedTankTier tier) {
        super(properties);
        this.tier = tier;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ACTIVE, false));
    }

    public PressurizedTankTier tier() { return tier; }

    public static boolean connectsSide(BlockState state, Direction side) {
        return side != state.getValue(FACING);
    }

    public static boolean connectsMatterSide(BlockGetter level, BlockPos pos, BlockState state, Direction side) {
        if (!connectsSide(state, side)) return false;
        if (level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) {
            return tank.allowsMatterCable(side);
        }
        return true;
    }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING, ACTIVE); }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return Shapes.block(); }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) { return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite()); }
    @Override protected BlockState rotate(BlockState state, Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, Mirror mirror) { return rotate(state, mirror.getRotation(state.getValue(FACING))); }

    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (!level.isClientSide() && state.getBlock() != oldState.getBlock()) {
            level.scheduleTick(pos, this, 1);
        }
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        MatterCableBlock.refreshLoadedAround(level, pos);
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        MatterCableBlock.refreshLoadedAround(level, pos);
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ChemicalTankBlockEntity(pos, state);
    }

    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ModContent.CHEMICAL_TANK_ENTITY.get()) return null;
        return (world, pos, blockState, entity) -> ((ChemicalTankBlockEntity) entity).serverTick();
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) {
            tank.placedBy(placer, stack);
        }
    }

    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }
    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction side) {
        if (level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank
                && !tank.locked() && tank.securityMode() == SecurityMode.PUBLIC) {
            return MachineComparators.scale(tank.storedAmount(), tank.capacity());
        }
        return 0;
    }

    @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state,
                                                 boolean includeData, Player player) {
        // Portable tank state never copies through creative data picks (prevents fluid/matter duplication).
        return includeData ? ItemStack.EMPTY : new ItemStack(this);
    }

    public ItemStack storedDrop(ChemicalTankBlockEntity tank, net.minecraft.core.HolderLookup.Provider registries) {
        var main = new ItemStack(this);
        CustomNames.applyToStack(main, tank.customName());
        if (tank.hasPortableState()) {
            var data = tank.savePortableData(registries);
            main.set(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA,
                    net.minecraft.world.item.component.TypedEntityData.of(tank.getType(), data));
        }
        return main;
    }

    @Override public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative()
                && level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank
                && !tank.locked() && tank.hasPortableState()) {
            popResource(level, pos, storedDrop(tank, level.registryAccess()));
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                  ItemStack toolStack, boolean willHarvest, FluidState fluid) {
        if (!level.isClientSide() && (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)
                || !tank.canRemove(player))) return false;
        return super.onDestroyedByPlayer(state, level, pos, player, toolStack, willHarvest, fluid);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof ChemicalTankBlockEntity tank) {
            return List.of(storedDrop(tank, builder.getLevel().registryAccess()));
        }
        return List.of(new ItemStack(this));
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                    Player player, InteractionHand hand, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank)) return InteractionResult.PASS;
        if (!level.isClientSide() && !level.mayInteract(player, pos)) {
            return InteractionResult.CONSUME;
        }
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            if (!level.isClientSide() && tank.interact(player)) {
                tank.interactCanister(player, stack);
            }
            return InteractionResult.SUCCESS;
        }
        if (ItemAccess.forPlayerInteraction(player, hand).getCapability(Capabilities.Fluid.ITEM) != null) {
            if (!level.isClientSide() && tank.interact(player)) {
                tank.interactBucket(player, hand);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof ChemicalTankBlockEntity tank) {
            if (!level.isClientSide() && level.mayInteract(player, pos) && tank.interact(player)) {
                if (player.isShiftKeyDown()) {
                    var side = MachinePortMode.Side.local(state.getValue(FACING), hit.getDirection());
                    if (side == MachinePortMode.Side.FRONT) {
                        player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("port.rematter.closed.front"));
                    } else if (tank.cyclePortMode(player, hit.getDirection(), true)) {
                        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("port.rematter.side_mode",
                                side.label(), tank.portMode(side).label()));
                        ModSounds.play(level, pos, ModSounds.PORT_CYCLE);
                    }
                } else if (player instanceof ServerPlayer server) {
                    server.openMenu(tank, tank::writeMenuInit);
                }
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
}
