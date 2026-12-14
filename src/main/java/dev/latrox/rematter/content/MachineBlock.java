package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.transfer.fluid.FluidUtil;

public class MachineBlock extends Block implements EntityBlock {
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ACTIVE = BooleanProperty.create("active");
    /** The alcove chassis: closed on the cable sides, open to the front and the top, with the showpiece inside. */
    private static final VoxelShape ALCOVE_CHASSIS = Shapes.or(box(0, 0, 10, 16, 16, 16),
            box(14, 0, 0, 16, 16, 10), box(0, 0, 0, 2, 16, 10), box(2, 0, 0, 14, 4, 10));
    private static final Map<Direction, VoxelShape> ALCOVE_CHASSIS_BY_FRONT = Shapes.rotateHorizontal(ALCOVE_CHASSIS);
    private final MachineKind kind;
    private final MapCodec<MachineBlock> codec;
    private final Map<Direction, VoxelShape> shapes;

    /** Network devices and structure controllers are closed cubes on every side. */
    public static boolean sealedCube(MachineKind kind) {
        return IndustrialStructure.isIndustrial(kind) || kind == MachineKind.DRIVE || kind == MachineKind.TERMINAL
                || kind == MachineKind.NETWORK_INTERFACE || kind == MachineKind.PRIMAL_CONVERTER || kind.crystalGenerator();
    }
    /** Process machines rebuilt on the alcove chassis. */
    public static boolean alcoveChassis(MachineKind kind) { return kind.openTop(); }
    /** Whether the outline may hide neighbouring faces and block light: a full cube does, a chassis per closed side. */
    public static boolean occludes(MachineKind kind) { return !kind.passiveGenerator(); }

    public static MachineBlock create(MachineKind kind, Properties properties) {
        if (alcoveChassis(kind)) return new Alcove(kind, properties);
        if (kind == MachineKind.PHOTOVOLTAIC_GENERATOR || kind == MachineKind.THERMAL_GRADIENT_GENERATOR) {
            return new LightBlocking(kind, properties);
        }
        return new MachineBlock(kind, properties);
    }

    /**
     * The closed sides of the chassis stop light and the open alcove lets it in, as stairs do. Block states read
     * this flag while the block is still being constructed, so it cannot depend on the machine kind field.
     */
    private static final class Alcove extends MachineBlock {
        private Alcove(MachineKind kind, Properties properties) { super(kind, properties); }
        @Override protected boolean useShapeForLightOcclusion(BlockState state) { return true; }
    }

    /**
     * Solid-state passive generators that intentionally shield light: stacked Photovoltaic Collectors shade panels
     * beneath them, and the Thermal Gradient Generator blocks Lava light from melting regular Ice on its cold side.
     */
    private static final class LightBlocking extends MachineBlock {
        private LightBlocking(MachineKind kind, Properties properties) { super(kind, properties); }
        @Override protected boolean propagatesSkylightDown(BlockState state) { return false; }
        @Override protected int getLightDampening(BlockState state) { return 15; }
    }

    private MachineBlock(MachineKind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        this.codec = simpleCodec(p -> create(kind, p));
        this.shapes = Shapes.rotateHorizontal(outline(kind));
        BlockState state = stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(ACTIVE, false);
        registerDefaultState(state);
    }
    public MachineKind kind() { return kind; }
    @Override protected MapCodec<? extends Block> codec() { return codec; }
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ACTIVE);
    }
    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return shapes.get(state.getValue(FACING));
    }
    /** Only the chassis hides neighbouring faces and stops light; the showpiece inside the alcove never does. */
    @Override protected VoxelShape getOcclusionShape(BlockState state) {
        return alcoveChassis(kind) ? ALCOVE_CHASSIS_BY_FRONT.get(state.getValue(FACING)) : super.getOcclusionShape(state);
    }
    private static VoxelShape outline(MachineKind kind) {
        if (sealedCube(kind)) return Shapes.block();
        if(kind!=MachineKind.REACTOR&&alcoveChassis(kind))return Shapes.or(ALCOVE_CHASSIS,BenchShapes.showpiece(kind));
        VoxelShape base = box(1,0,1,15,3.2,15);
        return switch (kind) {
            case ANALYZER -> Shapes.or(base,box(3.2,3.7,2.7,12.8,4.6,12.3),
                    box(1.7,3.2,10.6,3.7,12.3,14.3),box(3,12,9.7,11.7,14.7,14.3),
                    box(12,3.2,10.8,14,9,14.3));
            case SYNTHESIZER -> Shapes.or(base,box(3.7,4.1,3.1,12.3,5,11.7),
                    box(1.4,3.2,2.6,4.6,10.9,5.8),box(11.4,3.2,2.6,14.6,10.9,5.8),
                    box(6.4,3.2,10.8,9.6,15.1,14));
            case DECOMPOSER -> Shapes.or(base,box(3.4,3.8,3,12.6,4.7,12.2),
                    box(1.6,3.2,4.3,5.2,13,12.5),box(10.8,3.2,4.3,14.4,13,12.5));
            case PREPARATOR -> Shapes.or(base,box(2.8,5.1,2.5,13.2,6,12.9),
                    box(1.2,6.2,4,2.8,8.4,10.5),box(13.2,6.2,4,14.8,8.4,10.5),
                    box(2.15,3.2,10.9,4.25,13.8,14.1),box(6.95,3.2,10.9,9.05,13.8,14.1),
                    box(11.75,3.2,10.9,13.85,13.8,14.1));
            case HAND_PREPARATOR -> Shapes.or(base,box(1.5,3.2,3,3.5,9.2,13.5),box(12.5,3.2,3,14.5,9.2,13.5),
                    box(2.2,9.1,3.8,4,13.2,12.4),box(12,9.1,3.8,13.8,13.2,12.4),
                    box(3.5,3.3,4.2,12.5,5.2,11.8),box(13.4,10.3,5.2,15.95,15.2,6.8),
                    box(4,9.6,4.4,12,12.4,11),box(3.6,6.85,4.7,12.4,7.15,10.7));
            // Two reaction columns, their base and the upper connecting manifold; the centre stays open.
            case REACTOR -> Shapes.or(ALCOVE_CHASSIS, box(3, 4, 3, 13, 5, 8),
                    box(3, 5, 3, 6, 13, 8), box(10, 5, 3, 13, 13, 8), box(3, 13, 4, 13, 15, 7));
            case SINTER_FURNACE -> Shapes.or(base,box(.7,1.4,1.5,15.3,3.7,15),
                    box(1.1,3.7,5,3.6,12.5,14.6),box(12.4,3.7,5,14.9,12.5,14.6),
                    box(3.6,3.7,12.6,12.4,12.5,14.6),box(2.1,12.5,5,13.9,14.2,14.6),
                    box(5.3,14.2,7,10.7,15.5,12),box(3.5,3.7,.65,12.5,4.6,4.65));
            case PHOTOVOLTAIC_GENERATOR -> box(0, 0, 0, 16, 6, 16);
            case THERMAL_GRADIENT_GENERATOR, WIND_GENERATOR, RESONANCE_GENERATOR -> Shapes.block();
            default -> base;
        };
    }
    @Override public BlockState getStateForPlacement(BlockPlaceContext context) {
        Direction facing = context.getHorizontalDirection().getOpposite();
        if (dev.latrox.rematter.content.generation.PassiveGenerators.extraHeight(kind) > 0
                && !PassiveGeneratorPartBlock.canPlaceParts(context.getLevel(), context.getClickedPos(), kind, facing, context)) {
            return null;
        }
        return defaultBlockState().setValue(FACING, facing);
    }
    @Override protected BlockState rotate(BlockState state, net.minecraft.world.level.block.Rotation rotation) { return state.setValue(FACING, rotation.rotate(state.getValue(FACING))); }
    @Override protected BlockState mirror(BlockState state, net.minecraft.world.level.block.Mirror mirror) { return rotate(state, mirror.getRotation(state.getValue(FACING))); }
    @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        if (!level.isClientSide() && state.getBlock() != oldState.getBlock()) {
            if (!PassiveGeneratorPartBlock.placeParts(level, pos, kind, state.getValue(FACING), state.getValue(ACTIVE))) {
                PassiveGeneratorPartBlock.markFailedPlacement(level, pos, kind);
            }
            if (!IndustrialStructure.isIndustrial(kind)) {
                // Refreshes adjacent cable arms and reverts only explicitly failed fresh multi-block placements outside onPlace.
                level.scheduleTick(pos, this, 1);
            }
        }
    }
    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        if (!level.getBlockState(pos).is(this)) {
            ChunkAnchorManager.release(level, pos);
            PassiveGeneratorPartBlock.clearFailedPlacement(level, pos, kind);
            PassiveGeneratorPartBlock.removeParts(level, pos, kind);
        }
    }
    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (dev.latrox.rematter.content.generation.PassiveGenerators.extraHeight(kind) > 0) {
            if (PassiveGeneratorPartBlock.consumeFailedPlacement(level, pos, kind)) {
                if (!PassiveGeneratorPartBlock.ensureOrClearBase(level, pos, state, kind)) {
                    return;
                }
            } else {
                // Existing/loaded bases stay intact as structure_incomplete if an upper block was later replaced; only clean mismatched parts.
                PassiveGeneratorPartBlock.auditBaseParts(level, pos, kind);
            }
        }
        // A machine placement can expose a newly owned endpoint; only cable geometry needs refreshing.
        MatterCableBlock.refreshLoadedAround(level, pos);
    }
    @Override public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!state.getValue(ACTIVE)) return;
        if (kind == MachineKind.SINTER_FURNACE && random.nextFloat() < 0.45F) {
            Direction front = state.getValue(FACING);
            double x = pos.getX() + 0.5 + front.getStepX() * 0.34 + (random.nextDouble() - 0.5) * 0.24;
            double y = pos.getY() + 0.32 + random.nextDouble() * 0.16;
            double z = pos.getZ() + 0.5 + front.getStepZ() * 0.34 + (random.nextDouble() - 0.5) * 0.24;
            level.addParticle(net.minecraft.core.particles.ParticleTypes.SMOKE, x, y, z, 0.0, 0.01, 0.0);
            level.addParticle(net.minecraft.core.particles.ParticleTypes.FLAME, x, y, z, 0.0, 0.005, 0.0);
        }
    }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new MachineBlockEntity(pos, state); }
    @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (type != ModContent.MACHINE_ENTITY.get()) return null;
        if (level.isClientSide()) {
            return ModSounds.workingSound(kind) == null ? null
                    : (world, pos, blockState, entity) -> MachineClientAudio.tick(world, pos, blockState, kind,
                            entity instanceof MachineBlockEntity machine && machine.soundMuted());
        }
        return (world, pos, blockState, entity) -> ((MachineBlockEntity) entity).serverTick();
    }
    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.getBlockEntity(pos) instanceof MachineBlockEntity machine) {
            machine.clearIndustrialProtectionClaim();
            machine.placedBy(placer, stack);
        }
    }
    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof MachineBlockEntity machine) {
            if (!level.isClientSide() && level.mayInteract(player, pos) && machine.interact(player)) {
                if (DriveBayInteraction.tryExtract(state, level, pos, player, hit, machine)) {
                    return InteractionResult.SUCCESS;
                }
                if (player.isShiftKeyDown() && MachinePortMode.configurable(kind)) {
                    var side = MachinePortMode.Side.local(state.getValue(FACING), hit.getDirection());
                    var closed = PortSides.closed(kind, side);
                    if (closed != null) {
                        // The front and an open top are never connections; say so instead of doing nothing.
                        player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable(
                                "port.rematter.closed." + closed.name().toLowerCase(java.util.Locale.ROOT)));
                    } else if (machine.cyclePort(player, hit.getDirection())) {
                        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(
                                "port.rematter.side_mode", side.label(), machine.portMode(side).label()));
                        ModSounds.play(level, pos, ModSounds.PORT_CYCLE);
                    }
                } else player.openMenu(machine, buf -> MachineMenu.writeMachineInit(buf, machine, false, -1, player));
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
    @Override protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        if (level.getBlockEntity(pos) instanceof MachineBlockEntity machine) {
            if (!level.isClientSide() && !level.mayInteract(player, pos)) {
                return InteractionResult.CONSUME;
            }
            InteractionResult bayResult = DriveBayInteraction.tryInsert(stack, state, level, pos, player, hand, hit, machine);
            if (bayResult != InteractionResult.TRY_WITH_EMPTY_HAND) return bayResult;
            InteractionResult canisterResult = PressurizedCanisterItem.interactWithMachine(stack, level, pos, player, hand, machine);
            if (canisterResult != InteractionResult.TRY_WITH_EMPTY_HAND) return canisterResult;
            InteractionResult mekResult = tryMekanismItem(stack, level, pos, player, hand, machine);
            if (mekResult != InteractionResult.TRY_WITH_EMPTY_HAND) return mekResult;
            if (!level.isClientSide() && machine.interact(player)) {
                if (player.isShiftKeyDown() && machine.tryInstallUpgrade(player, stack)) return InteractionResult.SUCCESS;
                if (FluidUtil.interactWithFluidHandler(player, hand, pos, machine.playerFluidHandler(), null)) return InteractionResult.SUCCESS;
            } else if (level.isClientSide() && player.isShiftKeyDown() && MachineInputPolicy.isUpgradeItem(stack)) {
                return InteractionResult.SUCCESS;
            }
            // Sneaking with a Pressurized Canister must never fall through to port cycling or world fluid placement.
            if (player.isShiftKeyDown() && stack.getItem() instanceof PressurizedCanisterItem && stack.getCount() == 1) {
                return InteractionResult.SUCCESS;
            }
        }
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }
    static InteractionResult tryMekanismItem(ItemStack stack, Level level, BlockPos pos, Player player, InteractionHand hand, @org.jspecify.annotations.Nullable MachineBlockEntity machine) {
        if (!net.neoforged.fml.ModList.get().isLoaded("mekanism")) return InteractionResult.TRY_WITH_EMPTY_HAND;
        try {
            return dev.latrox.rematter.compat.mekanism.MekanismCompat.interactWithMachine(stack, level, pos, player, hand, machine);
        } catch (LinkageError incompatible) {
            return InteractionResult.TRY_WITH_EMPTY_HAND;
        }
    }
    @Override protected boolean hasAnalogOutputSignal(BlockState state) { return true; }
    @Override protected int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos, Direction direction) {
        return level.getBlockEntity(pos) instanceof MachineBlockEntity machine ? MachineComparators.machine(machine) : 0;
    }
    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof MachineBlockEntity machine) {
            if (machine.suppressTemporaryDrops()) return List.of();
            return storedDrops(machine, builder.getLevel().registryAccess());
        }
        return List.of(new ItemStack(this));
    }
    ItemStack storedItem(MachineBlockEntity machine, HolderLookup.Provider registries) {
        return storedDrops(machine, registries).getFirst();
    }
    /** Conservative ceiling below Minecraft's 2 MiB COMPOUND_TAG NbtAccounter wire quota for portable BLOCK_ENTITY_DATA. */
    private static final int MAX_PORTABLE_BLOCK_ENTITY_NBT_BYTES = 1_800_000;

    static boolean exceedsWireNbtBudget(net.minecraft.nbt.CompoundTag tag) {
        return estimateNbtAccounterBytes(tag, MAX_PORTABLE_BLOCK_ENTITY_NBT_BYTES) > MAX_PORTABLE_BLOCK_ENTITY_NBT_BYTES;
    }

    private static int estimateNbtAccounterBytes(net.minecraft.nbt.Tag tag, int limit) {
        int[] used = {0};
        countNbtAccounterBytes(tag, limit, used);
        return used[0];
    }

    private static void countNbtAccounterBytes(net.minecraft.nbt.Tag tag, int limit, int[] used) {
        if (used[0] > limit) return;
        if (tag instanceof net.minecraft.nbt.CompoundTag compound) {
            used[0] += 48;
            for (String key : compound.keySet()) {
                used[0] += 36 + key.length() * 2 + 4;
                if (used[0] > limit) return;
                var child = compound.get(key);
                if (child != null) countNbtAccounterBytes(child, limit, used);
            }
        } else if (tag instanceof net.minecraft.nbt.ListTag list) {
            used[0] += 37 + list.size() * 4;
            for (var child : list) {
                if (used[0] > limit) return;
                countNbtAccounterBytes(child, limit, used);
            }
        } else if (tag instanceof net.minecraft.nbt.StringTag str) {
            used[0] += 36 + str.value().length() * 2;
        } else if (tag instanceof net.minecraft.nbt.ByteArrayTag ba) {
            used[0] += 24 + ba.size();
        } else if (tag instanceof net.minecraft.nbt.IntArrayTag ia) {
            used[0] += 24 + ia.size() * 4;
        } else if (tag instanceof net.minecraft.nbt.LongArrayTag la) {
            used[0] += 24 + la.size() * 8;
        } else {
            used[0] += Math.max(16, tag.sizeInBytes());
        }
    }

    private List<ItemStack> storedDrops(MachineBlockEntity machine, HolderLookup.Provider registries) {
        ItemStack drop = new ItemStack(this);
        // Placement loads custom BE data and item components through separate vanilla paths.
        drop.applyComponents(machine.collectComponents());
        var data=machine.saveCustomOnly(registries);
        if (machine.hasUnsupportedData()) {
            // Preserve unknown/unsupported machine payloads verbatim without mutating work, power, or foreign keys.
            drop.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(machine.getType(), data));
            return List.of(drop);
        }
        // A machine item is a portable container: the next placer becomes its owner.
        data.remove("owner");
        data.remove("security");
        data.remove("industrial_claim");
        if (data.contains("work")) {
            long paid = data.getCompoundOrEmpty("work").getLongOr("energy_paid", 0L);
            data.remove("work");
            if (paid > 0L) {
                var power = data.getCompoundOrEmpty("power");
                int stored = Math.max(0, power.getIntOr("energy", 0));
                int cap = machine.energyCapacity();
                long room = Math.max(0L, (long) cap - stored);
                long intoBuffer = Math.min(paid, room);
                power.putInt("energy", (int) (stored + intoBuffer));
                data.put("power", power);
                long overflow = paid - intoBuffer;
                if (overflow > 0L) {
                    long existing = Math.max(0L, data.getLongOr("refunded_work_energy", 0L));
                    long totalOverflow = overflow > Long.MAX_VALUE - existing ? Long.MAX_VALUE : existing + overflow;
                    data.putLong("refunded_work_energy", totalOverflow);
                }
            }
        }
        // P1-01: When six heavily populated/partitioned cells together would exceed Minecraft's 2 MiB wire NBT quota,
        // emit the original mounted cells as separate drops alongside the empty drive so zero contents are ever lost or un-syncable.
        var drops = new java.util.ArrayList<ItemStack>();
        if (machine.kind().isStorage() && exceedsWireNbtBudget(data) && data.get("items") instanceof net.minecraft.nbt.ListTag savedItems) {
            for (int bay = 0; bay < machine.cellBayCount(); bay++) {
                int slot = machine.cellSlotForBay(bay);
                if (slot >= 0 && slot < savedItems.size()) {
                    ItemStack cell = machine.getItem(slot);
                    if (!cell.isEmpty()) {
                        drops.add(cell.copy());
                        savedItems.set(slot, new net.minecraft.nbt.CompoundTag());
                    }
                }
            }
        }
        drop.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(machine.getType(), data));
        CustomNames.applyToStack(drop, machine.customName());
        drops.addFirst(drop);
        return drops;
    }
    @Override public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData, Player player) {
        // Vanilla appends full block data after this call, so an empty result must stop foreign or oversized data picks.
        if (includeData && level.getBlockEntity(pos) instanceof MachineBlockEntity machine) {
            if (!machine.canRemove(player)) return ItemStack.EMPTY;
            if (machine.kind().isStorage() && exceedsWireNbtBudget(machine.saveCustomOnly(level.registryAccess()))) {
                return ItemStack.EMPTY;
            }
        }
        return new ItemStack(this);
    }
    @Override public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (!level.isClientSide() && player.isCreative() && level.getBlockEntity(pos) instanceof MachineBlockEntity machine && machine.hasStoredResources()) {
            for (var drop : storedDrops(machine, level.registryAccess())) popResource(level, pos, drop);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }
}
