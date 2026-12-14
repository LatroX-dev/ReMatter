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
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.jspecify.annotations.Nullable;

/**
 * 1x1 bulk single-item Storage Bin (4 tiers: 4,096 / 16,384 / 65,536 / 1,048,576 items).
 * Supports Mekanism-style direct interaction strictly inside the recessed front display window
 * (right-click stores, double right-click stores all matching stacks, left-click extracts 1 item /
 * sneak-left-click extracts 1 full stack with per-player debounce in Survival & Creative without opening the UI),
 * normal right-click on the front outer rim or other 5 sides to open the configuration GUI, bare-hand
 * sneak-right-click on non-front sides to cycle port modes, 5-side port control (front closed) with active
 * Auto-Eject, and portable drop-with-data.
 */
public final class StorageBinBlock extends Block implements EntityBlock {
    /** Exact recessed front display opening matching the block model (x in [2.5..13.5], y in [3..13] px). */
    public static final double DISPLAY_MIN_U = 2.5 / 16.0;
    public static final double DISPLAY_MAX_U = 13.5 / 16.0;
    public static final double DISPLAY_MIN_V = 3.0 / 16.0;
    public static final double DISPLAY_MAX_V = 13.0 / 16.0;
    public static final MapCodec<StorageBinBlock> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            propertiesCodec(),
            Codec.STRING.optionalFieldOf("tier", StorageBinTier.BASIC.id())
                    .xmap(StorageBinTier::byName, StorageBinTier::id)
                    .forGetter(StorageBinBlock::tier)
    ).apply(i, StorageBinBlock::new));
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;

    private final StorageBinTier tier;

    public StorageBinBlock(Properties properties, StorageBinTier tier) {
        super(properties);
        this.tier = tier;
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    public StorageBinTier tier() { return tier; }

    @Override protected MapCodec<? extends Block> codec() { return CODEC; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING); }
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
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        TransportPipeBlock.refreshAround(level, pos);
    }

    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new StorageBinBlockEntity(pos, state);
    }

    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (level.isClientSide() || type != ModContent.STORAGE_BIN_ENTITY.get()) return null;
        return (world, pos, blockState, entity) -> ((StorageBinBlockEntity) entity).serverTick();
    }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (!level.isClientSide() && level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) {
            bin.placedBy(placer, stack);
        }
    }

    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }
    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction side) {
        if (level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin) {
            return bin.comparatorSignal();
        }
        return 0;
    }

    @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state,
                                                 boolean includeData, Player player) {
        // Never duplicate bulk stored items through Creative Ctrl+Pick.
        return includeData ? ItemStack.EMPTY : new ItemStack(this);
    }

    public ItemStack storedDrop(StorageBinBlockEntity bin, net.minecraft.core.HolderLookup.Provider registries) {
        var main = new ItemStack(this);
        CustomNames.applyToStack(main, bin.customName());
        if (bin.hasPortableState()) {
            var data = bin.savePortableData(registries);
            main.set(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA,
                    net.minecraft.world.item.component.TypedEntityData.of(bin.getType(), data));
        }
        return main;
    }

    @Override public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                  ItemStack toolStack, boolean willHarvest, FluidState fluid) {
        ItemStack creativeDrop = ItemStack.EMPTY;
        if (!level.isClientSide()) {
            if (!(level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)
                    || !bin.canRemove(player)
                    || !bin.canDropLosslessly(level.registryAccess())) {
                return false;
            }
            if (player.isCreative() && !bin.locked() && bin.hasPortableState()) {
                creativeDrop = storedDrop(bin, level.registryAccess());
            }
        }
        boolean removed = super.onDestroyedByPlayer(state, level, pos, player, toolStack, willHarvest, fluid);
        if (removed && !level.isClientSide() && !creativeDrop.isEmpty() && !level.getBlockState(pos).is(this)) {
            popResource(level, pos, creativeDrop);
        }
        return removed;
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof StorageBinBlockEntity bin) {
            return List.of(storedDrop(bin, builder.getLevel().registryAccess()));
        }
        return List.of(new ItemStack(this));
    }

    /** True iff {@code worldHit} on the front face of {@code pos} lies strictly inside the recessed display window. */
    public static boolean isInsideDisplayWindow(BlockPos pos, Direction facing, Vec3 worldHit) {
        double lx = worldHit.x - pos.getX();
        double ly = worldHit.y - pos.getY();
        double lz = worldHit.z - pos.getZ();
        double u = switch (facing) {
            case NORTH -> 1.0 - lx;
            case SOUTH -> lx;
            case WEST -> lz;
            case EAST -> 1.0 - lz;
            default -> 0.5;
        };
        return u >= DISPLAY_MIN_U && u <= DISPLAY_MAX_U && ly >= DISPLAY_MIN_V && ly <= DISPLAY_MAX_V;
    }

    /** Intersects the player's eye ray with the bin's front face plane and checks whether it hits the display window. */
    public static boolean isAimingAtDisplayWindow(Player player, BlockPos pos, Direction facing) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        double denom;
        double plane;
        double origin;
        switch (facing) {
            case NORTH -> { denom = look.z; plane = pos.getZ(); origin = eye.z; }
            case SOUTH -> { denom = look.z; plane = pos.getZ() + 1.0; origin = eye.z; }
            case WEST -> { denom = look.x; plane = pos.getX(); origin = eye.x; }
            case EAST -> { denom = look.x; plane = pos.getX() + 1.0; origin = eye.x; }
            default -> { return false; }
        }
        if (Math.abs(denom) < 1e-6) return false;
        double t = (plane - origin) / denom;
        if (t < 0.0 || t > 10.0) return false;
        Vec3 hit = eye.add(look.scale(t));
        return isInsideDisplayWindow(pos, facing, hit);
    }

    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                                    Player player, InteractionHand hand, BlockHitResult hit) {
        if (stack.isEmpty() || player.isShiftKeyDown()) return InteractionResult.TRY_WITH_EMPTY_HAND;
        // Let ReMatter tools / cards handle their own item interaction first on any face.
        if (stack.getItem() instanceof MatterWrenchItem
                || stack.getItem() instanceof ConfigurationCardItem
                || stack.getItem() instanceof SecurityCardItem) {
            return InteractionResult.PASS;
        }
        Direction facing = state.getValue(FACING);
        // Only the recessed front display window uses direct Mekanism-style deposit; outer front rim & other 5 faces open GUI.
        if (hit.getDirection() != facing || !isInsideDisplayWindow(pos, facing, hit.getLocation())) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
        if (!(level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)) return InteractionResult.PASS;
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!level.mayInteract(player, pos) || !bin.interact(player)) return InteractionResult.FAIL;
        bin.insertFromPlayerHand(player, hand);
        // Never fall through to opening the UI or placing blocks against the display window.
        return InteractionResult.SUCCESS;
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                                         Player player, BlockHitResult hit) {
        if (!(level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)) return InteractionResult.PASS;
        Direction facing = state.getValue(FACING);
        boolean onScreen = hit.getDirection() == facing && isInsideDisplayWindow(pos, facing, hit.getLocation());
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!level.mayInteract(player, pos) || !bin.interact(player)) return InteractionResult.FAIL;
        if (player.isShiftKeyDown()) {
            var side = MachinePortMode.Side.local(facing, hit.getDirection());
            if (side != MachinePortMode.Side.FRONT) {
                if (bin.stepSideMode(side, true)) {
                    player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("port.rematter.side_mode",
                            side.label(), bin.sideMode(side).label()));
                    ModSounds.play(level, pos, ModSounds.PORT_CYCLE);
                }
                return InteractionResult.SUCCESS;
            }
            if (player instanceof ServerPlayer server) {
                server.openMenu(bin, bin::writeMenuInit);
            }
            return InteractionResult.SUCCESS;
        }
        if (onScreen) {
            // Recessed front display click with empty hand: complete double-click deposit-all if active, never open GUI.
            if (player.getMainHandItem().isEmpty()) {
                bin.tryDoubleClickDeposit(player);
            }
            return InteractionResult.SUCCESS;
        }
        if (player instanceof ServerPlayer server) {
            server.openMenu(bin, bin::writeMenuInit);
        }
        return InteractionResult.SUCCESS;
    }

    /**
     * Recessed front-display left-click extracts 1 single item (or 1 full stack when sneaking) with a 4-tick
     * per-player debounce in both Survival and Creative without breaking the bin while it holds items
     * (clicking the outer front rim, the other 5 sides, or an empty bin breaks normally).
     * Strictly enforces server Survival/Creative mode, player reach, world border, mayInteract, and loaded-chunk guard
     * BEFORE any block/BE lookup.
     */
    public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getAction() != PlayerInteractEvent.LeftClickBlock.Action.START
                || event.isCanceled()
                || event.getUseBlock() == net.minecraft.util.TriState.FALSE) {
            return;
        }
        Player player = event.getEntity();
        if (player == null || player.isSpectator()) return;
        Level level = event.getLevel();
        BlockPos pos = event.getPos();

        if (level instanceof ServerLevel server) {
            if (!(player instanceof ServerPlayer sp)
                    || sp instanceof net.neoforged.neoforge.common.util.FakePlayer) {
                return;
            }
            var mode = sp.gameMode.getGameModeForPlayer();
            if ((mode != net.minecraft.world.level.GameType.SURVIVAL
                    && mode != net.minecraft.world.level.GameType.CREATIVE)
                    || !sp.isWithinBlockInteractionRange(pos, 1.0)
                    || !server.getWorldBorder().isWithinBounds(pos)
                    || !server.mayInteract(sp, pos)) {
                return;
            }
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return;
            BlockState state = chunk.getBlockState(pos);
            if (!(state.getBlock() instanceof StorageBinBlock)) return;
            Direction facing = state.getValue(FACING);
            if (event.getFace() != facing || !isAimingAtDisplayWindow(sp, pos, facing)) return;
            if (!(chunk.getBlockEntity(pos) instanceof StorageBinBlockEntity bin)) return;
            if (bin.locked() || bin.storedCount() <= 0 || !bin.canAccess(sp)) return;
            int want = sp.isShiftKeyDown() ? 64 : 1;
            bin.tryLeftClickExtract(sp, want);
            // Always cancel recessed display break while non-empty so Creative/full-inventory/cooldown clicks never destroy the bin.
            event.setCanceled(true);
            return;
        }

        if (!player.getAbilities().mayBuild
                || !player.isWithinBlockInteractionRange(pos, 1.0)
                || !level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
            return;
        }
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof StorageBinBlock)) return;
        Direction facing = state.getValue(FACING);
        if (event.getFace() != facing || !isAimingAtDisplayWindow(player, pos, facing)) return;
        if (level.getBlockEntity(pos) instanceof StorageBinBlockEntity bin
                && !bin.locked() && bin.storedCount() > 0 && !bin.clientPrivateHidden()) {
            event.setCanceled(true);
        }
    }
}
