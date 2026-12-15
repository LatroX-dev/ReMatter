package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.ReMatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;

/**
 * Automatic upper structural segments of multi-block passive generators (Wind Turbine mast/nacelle and
 * Resonance Harvester upper cage). Each registered block only defines its own legal {@link Part} values so
 * mismatched states cannot exist, self-cleans orphaned segments (on tick, neighbor update, chunk load, and
 * periodic tracked-chunk audits even with random_tick_speed=0), validates entity obstruction before placement,
 * and delegates all interactions, protection, clone data, and drops atomically to the owning {@link MachineBlockEntity}.
 */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public abstract class PassiveGeneratorPartBlock extends Block {
    public enum Part implements StringRepresentable {
        WIND_MID("wind_mid", 1, MachineKind.WIND_GENERATOR),
        WIND_TOP("wind_top", 2, MachineKind.WIND_GENERATOR),
        RESONANCE_TOP("resonance_top", 1, MachineKind.RESONANCE_GENERATOR);

        private final String id;
        private final int offsetY;
        private final MachineKind baseKind;

        Part(String id, int offsetY, MachineKind baseKind) {
            this.id = id;
            this.offsetY = offsetY;
            this.baseKind = baseKind;
        }

        @Override public String getSerializedName() { return id; }
        public int offsetY() { return offsetY; }
        public MachineKind baseKind() { return baseKind; }
    }

    public static final EnumProperty<Part> WIND_PART = EnumProperty.create("part", Part.class, p -> p.baseKind() == MachineKind.WIND_GENERATOR);
    public static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty ACTIVE = MachineBlock.ACTIVE;

    private static final Map<Part, Map<Direction, VoxelShape>> SHAPES = buildShapes();

    private final MachineKind baseKind;
    private final MapCodec<PassiveGeneratorPartBlock> codec;

    public static PassiveGeneratorPartBlock create(MachineKind baseKind, Properties properties) {
        return switch (baseKind) {
            case WIND_GENERATOR -> new WindPart(properties);
            case RESONANCE_GENERATOR -> new ResonancePart(properties);
            default -> throw new IllegalArgumentException("Unsupported passive generator part kind: " + baseKind);
        };
    }

    private static final class WindPart extends PassiveGeneratorPartBlock {
        private WindPart(Properties properties) { super(MachineKind.WIND_GENERATOR, properties); }
        @Override public @Nullable EnumProperty<Part> partProperty() { return WIND_PART; }
        @Override protected Part defaultPart() { return Part.WIND_MID; }
    }

    private static final class ResonancePart extends PassiveGeneratorPartBlock {
        private ResonancePart(Properties properties) { super(MachineKind.RESONANCE_GENERATOR, properties); }
        @Override public @Nullable EnumProperty<Part> partProperty() { return null; }
        @Override protected Part defaultPart() { return Part.RESONANCE_TOP; }
    }

    protected PassiveGeneratorPartBlock(MachineKind baseKind, Properties properties) {
        super(properties);
        this.baseKind = baseKind;
        this.codec = simpleCodec(p -> create(baseKind, p));
        BlockState initial = stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(ACTIVE, false);
        var prop = partProperty();
        if (prop != null) {
            initial = initial.setValue(prop, defaultPart());
        }
        registerDefaultState(initial);
    }

    public abstract @Nullable EnumProperty<Part> partProperty();
    protected abstract Part defaultPart();
    public MachineKind baseKind() { return baseKind; }

    public static @Nullable Part partOf(BlockState state) {
        if (!(state.getBlock() instanceof PassiveGeneratorPartBlock partBlock)) return null;
        var prop = partBlock.partProperty();
        if (prop == null) return partBlock.defaultPart();
        if (!state.hasProperty(prop)) return null;
        Part part = state.getValue(prop);
        return part.baseKind() == partBlock.baseKind() ? part : null;
    }

    @Override public net.minecraft.network.chat.MutableComponent getName() {
        return net.minecraft.network.chat.Component.translatable("block.rematter." + baseKind.id());
    }

    private static Map<Part, Map<Direction, VoxelShape>> buildShapes() {
        var map = new EnumMap<Part, Map<Direction, VoxelShape>>(Part.class);
        map.put(Part.WIND_MID, Shapes.rotateHorizontal(box(5.5, 0, 5.5, 10.5, 16, 10.5)));
        map.put(Part.WIND_TOP, Shapes.rotateHorizontal(Shapes.or(
                box(5.5, 0, 5.5, 10.5, 8, 10.5),
                box(4, 7.5, 2, 12, 14.5, 14),
                box(7, 14.5, 6, 9, 16, 13))));
        map.put(Part.RESONANCE_TOP, Shapes.rotateHorizontal(Shapes.or(
                box(1.5, 0, 1.5, 4, 13, 4),
                box(12, 0, 1.5, 14.5, 13, 4),
                box(1.5, 0, 12, 4, 13, 14.5),
                box(12, 0, 12, 14.5, 13, 14.5),
                box(1, 13, 1, 15, 16, 15))));
        return map;
    }

    @Override protected MapCodec<? extends Block> codec() { return codec; }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        var prop = partProperty();
        if (prop != null) builder.add(prop);
        builder.add(FACING, ACTIVE);
    }

    @Override protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Part part = partOf(state);
        return part == null ? Shapes.block() : SHAPES.get(part).get(state.getValue(FACING));
    }

    @Override protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override protected BlockState mirror(BlockState state, Mirror mirror) {
        return rotate(state, mirror.getRotation(state.getValue(FACING)));
    }

    /** Returns the base machine position only when {@code state} carries a valid part for this block type. */
    public static @Nullable BlockPos validBasePos(BlockPos partPos, BlockState state) {
        Part part = partOf(state);
        return part == null ? null : partPos.below(part.offsetY());
    }

    /** Verifies that the owning base block (and any intermediate wind mast segment) exists in place. */
    public static boolean hasValidBase(LevelReader level, BlockPos partPos, BlockState state) {
        Part part = partOf(state);
        if (part == null) return false;
        BlockPos base = partPos.below(part.offsetY());
        BlockState baseState = level.getBlockState(base);
        if (!(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != part.baseKind()) {
            return false;
        }
        if (part == Part.WIND_TOP) {
            BlockState mid = level.getBlockState(partPos.below());
            if (partOf(mid) != Part.WIND_MID) return false;
        }
        return true;
    }

    public static @Nullable MachineBlockEntity baseEntity(LevelReader level, BlockPos partPos, BlockState state) {
        Part part = partOf(state);
        if (part == null) return null;
        BlockPos base = partPos.below(part.offsetY());
        BlockState baseState = level.getBlockState(base);
        if (!(baseState.getBlock() instanceof MachineBlock mb) || mb.kind() != part.baseKind()) return null;
        if (level.getBlockEntity(base) instanceof MachineBlockEntity machine && machine.kind() == part.baseKind()) {
            return machine;
        }
        return null;
    }

    public static boolean matches(BlockState state, Part expected, Direction facing) {
        return partOf(state) == expected && state.getValue(FACING) == facing;
    }

    public static List<Part> partsFor(MachineKind kind) {
        return switch (kind) {
            case WIND_GENERATOR -> List.of(Part.WIND_MID, Part.WIND_TOP);
            case RESONANCE_GENERATOR -> List.of(Part.RESONANCE_TOP);
            default -> List.of();
        };
    }

    private static @Nullable PassiveGeneratorPartBlock blockFor(MachineKind kind) {
        return switch (kind) {
            case WIND_GENERATOR -> ModContent.WIND_GENERATOR_PART.get();
            case RESONANCE_GENERATOR -> ModContent.RESONANCE_GENERATOR_PART.get();
            default -> null;
        };
    }

    public static @Nullable BlockState stateFor(Part part, Direction facing, boolean active) {
        PassiveGeneratorPartBlock block = blockFor(part.baseKind());
        if (block == null) return null;
        BlockState state = block.defaultBlockState()
                .setValue(FACING, facing)
                .setValue(ACTIVE, active);
        var prop = block.partProperty();
        if (prop != null) {
            state = state.setValue(prop, part);
        }
        return state;
    }

    /** Validates bounds, replaceability, and entity obstruction for every automatic upper segment. */
    public static boolean canPlaceParts(Level level, BlockPos basePos, MachineKind kind, Direction facing, @Nullable BlockPlaceContext context) {
        var parts = partsFor(kind);
        PassiveGeneratorPartBlock partBlock = blockFor(kind);
        if (parts.isEmpty() || partBlock == null) return true;
        for (Part part : parts) {
            BlockPos target = basePos.above(part.offsetY());
            if (!level.isInWorldBounds(target)) return false;
            BlockState existing = level.getBlockState(target);
            boolean replaceable = (existing.isAir() || existing.canBeReplaced())
                    && (context == null || existing.canBeReplaced(context));
            if (!replaceable && !(existing.is(partBlock) && partOf(existing) == part)) {
                return false;
            }
            BlockState desired = stateFor(part, facing, false);
            if (desired == null || !level.isUnobstructed(desired, target, CollisionContext.empty())) {
                return false;
            }
        }
        return true;
    }

    private record PriorState(BlockPos pos, BlockState state) {}
    private static final ThreadLocal<Boolean> SUPPRESS_TEARDOWN = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<ResourceKey<Level>, Set<Long>> TRACKED_CHUNKS = new HashMap<>();
    private static final Map<ResourceKey<Level>, Map<BlockPos, MachineKind>> PENDING_FAILED_PLACEMENTS = new HashMap<>();
    private static int auditTickCounter;

    private static void trackChunk(Level level, BlockPos pos) {
        if (level instanceof ServerLevel server) {
            TRACKED_CHUNKS.computeIfAbsent(server.dimension(), ignored -> new HashSet<>())
                    .add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
        }
    }

    static boolean isChunkTracked(ServerLevel level, BlockPos pos) {
        var set = TRACKED_CHUNKS.get(level.dimension());
        return set != null && set.contains(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
    }

    static void markFailedPlacement(Level level, BlockPos pos, MachineKind kind) {
        if (level instanceof ServerLevel server) {
            PENDING_FAILED_PLACEMENTS.computeIfAbsent(server.dimension(), ignored -> new HashMap<>())
                    .put(pos.immutable(), kind);
        }
    }

    static void clearFailedPlacement(Level level, BlockPos pos, MachineKind kind) {
        if (level instanceof ServerLevel server) {
            var map = PENDING_FAILED_PLACEMENTS.get(server.dimension());
            if (map != null) {
                map.remove(pos, kind);
                if (map.isEmpty()) PENDING_FAILED_PLACEMENTS.remove(server.dimension());
            }
        }
    }

    static boolean consumeFailedPlacement(ServerLevel level, BlockPos pos, MachineKind kind) {
        var map = PENDING_FAILED_PLACEMENTS.get(level.dimension());
        if (map == null) return false;
        boolean removed = map.remove(pos, kind);
        if (map.isEmpty()) PENDING_FAILED_PLACEMENTS.remove(level.dimension());
        return removed;
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel server) {
            auditChunk(server, event.getChunk());
        }
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel server) {
            var set = TRACKED_CHUNKS.get(server.dimension());
            if (set != null) set.remove(event.getChunk().getPos().pack());
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        if (TRACKED_CHUNKS.isEmpty() || (++auditTickCounter % 100) != 0) return;
        var server = event.getServer();
        for (var entry : List.copyOf(TRACKED_CHUNKS.entrySet())) {
            ServerLevel level = server.getLevel(entry.getKey());
            if (level == null) {
                TRACKED_CHUNKS.remove(entry.getKey());
                continue;
            }
            for (long packed : List.copyOf(entry.getValue())) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                if (chunk == null) {
                    entry.getValue().remove(packed);
                    continue;
                }
                if (!auditChunk(level, chunk)) {
                    entry.getValue().remove(packed);
                }
            }
            if (entry.getValue().isEmpty()) TRACKED_CHUNKS.remove(entry.getKey());
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        TRACKED_CHUNKS.clear();
        PENDING_FAILED_PLACEMENTS.clear();
        auditTickCounter = 0;
    }

    /** Palette-filtered chunk audit: schedules silent cleanup for any orphaned parts even with random_tick_speed=0. */
    static boolean auditChunk(ServerLevel level, LevelChunk chunk) {
        var sections = chunk.getSections();
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        int minSectionY = chunk.getMinSectionY();
        boolean hasAnyPart = false;
        for (int s = 0; s < sections.length; s++) {
            var section = sections[s];
            if (section == null || section.hasOnlyAir()
                    || !section.maybeHas(st -> st.getBlock() instanceof PassiveGeneratorPartBlock)) {
                continue;
            }
            int secY = (minSectionY + s) << 4;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        BlockState st = section.getBlockState(x, y, z);
                        if (st.getBlock() instanceof PassiveGeneratorPartBlock partBlock) {
                            hasAnyPart = true;
                            BlockPos pos = new BlockPos(baseX + x, secY + y, baseZ + z);
                            if (!hasValidBase(level, pos, st)) {
                                level.scheduleTick(pos, partBlock, 1);
                            }
                        }
                    }
                }
            }
        }
        if (hasAnyPart) {
            TRACKED_CHUNKS.computeIfAbsent(level.dimension(), ignored -> new HashSet<>()).add(chunk.getPos().pack());
        }
        return hasAnyPart;
    }

    private static void clearSilently(Level level, BlockPos pos) {
        boolean prev = SUPPRESS_TEARDOWN.get();
        SUPPRESS_TEARDOWN.set(true);
        try {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        } finally {
            SUPPRESS_TEARDOWN.set(prev);
        }
    }

    /** Atomically places all upper structural segments, skipping identical states and rolling back partial writes without base teardown. */
    public static boolean placeParts(Level level, BlockPos basePos, MachineKind kind, Direction facing, boolean active) {
        return placeParts(level, basePos, kind, facing, active, part -> true);
    }

    static boolean placeParts(Level level, BlockPos basePos, MachineKind kind, Direction facing, boolean active, Predicate<Part> allowWrite) {
        var parts = partsFor(kind);
        if (parts.isEmpty() || level.isClientSide()) return true;
        if (!canPlaceParts(level, basePos, kind, facing, null)) return false;
        List<PriorState> written = new ArrayList<>(parts.size());
        for (Part part : parts) {
            BlockPos target = basePos.above(part.offsetY());
            BlockState desired = stateFor(part, facing, active);
            if (desired == null) {
                rollback(level, written);
                return false;
            }
            BlockState prior = level.getBlockState(target);
            if (prior.equals(desired)) continue;
            if (!allowWrite.test(part)) {
                rollback(level, written);
                return false;
            }
            boolean placed = level.setBlock(target, desired, Block.UPDATE_ALL);
            if (!placed || !level.getBlockState(target).equals(desired)) {
                rollback(level, written);
                return false;
            }
            written.add(new PriorState(target, prior));
            trackChunk(level, target);
        }
        return true;
    }

    private static void rollback(Level level, List<PriorState> written) {
        boolean prev = SUPPRESS_TEARDOWN.get();
        SUPPRESS_TEARDOWN.set(true);
        try {
            for (int i = written.size() - 1; i >= 0; i--) {
                PriorState entry = written.get(i);
                level.setBlock(entry.pos(), entry.state(), Block.UPDATE_ALL);
            }
        } finally {
            SUPPRESS_TEARDOWN.set(prev);
        }
    }

    /** Deferred base check run outside onPlace: guarantees complete segments or clears an incomplete base cleanly with zero recursion. */
    static boolean ensureOrClearBase(ServerLevel level, BlockPos basePos, BlockState baseState, MachineKind kind) {
        var parts = partsFor(kind);
        PassiveGeneratorPartBlock partBlock = blockFor(kind);
        if (parts.isEmpty() || partBlock == null) return true;
        boolean allPresent = true;
        for (Part part : parts) {
            BlockPos target = basePos.above(part.offsetY());
            BlockState existing = level.getBlockState(target);
            if (!existing.is(partBlock) || partOf(existing) != part) {
                allPresent = false;
                break;
            }
        }
        if (!allPresent) {
            Direction facing = baseState.getValue(MachineBlock.FACING);
            boolean active = baseState.getValue(MachineBlock.ACTIVE);
            if (!placeParts(level, basePos, kind, facing, active)) {
                // Never silently erase a base that already carries portable FE, upgrades, or slot items.
                if (level.getBlockEntity(basePos) instanceof MachineBlockEntity machine && machine.hasStoredResources()) {
                    auditBaseParts(level, basePos, kind);
                    return false;
                }
                clearSilently(level, basePos);
                return false;
            }
        }
        auditBaseParts(level, basePos, kind);
        return true;
    }

    /** Removes any invalid/mismatched upper structural segments above a loaded base machine without dropping items. */
    public static void auditBaseParts(Level level, BlockPos basePos, MachineKind kind) {
        var parts = partsFor(kind);
        PassiveGeneratorPartBlock partBlock = blockFor(kind);
        if (parts.isEmpty() || partBlock == null || level.isClientSide()) return;
        for (Part part : parts) {
            BlockPos target = basePos.above(part.offsetY());
            BlockState existing = level.getBlockState(target);
            if (existing.is(partBlock) && !hasValidBase(level, target, existing)) {
                clearSilently(level, target);
            }
        }
    }

    /** Synchronizes facing and active state from the base machine to its upper structural segments. */
    public static void syncParts(Level level, BlockPos basePos, MachineKind kind, Direction facing, boolean active) {
        var parts = partsFor(kind);
        PassiveGeneratorPartBlock partBlock = blockFor(kind);
        if (parts.isEmpty() || partBlock == null || level.isClientSide()) return;
        for (Part part : parts) {
            BlockPos target = basePos.above(part.offsetY());
            BlockState existing = level.getBlockState(target);
            if (existing.is(partBlock) && partOf(existing) == part) {
                BlockState desired = existing.setValue(FACING, facing).setValue(ACTIVE, active);
                if (desired != existing) {
                    level.setBlock(target, desired, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** Removes all upper structural segments belonging to a removed base machine without dropping items. */
    public static void removeParts(Level level, BlockPos basePos, MachineKind kind) {
        var parts = partsFor(kind);
        PassiveGeneratorPartBlock partBlock = blockFor(kind);
        if (parts.isEmpty() || partBlock == null || level.isClientSide()) return;
        boolean prev = SUPPRESS_TEARDOWN.get();
        SUPPRESS_TEARDOWN.set(true);
        try {
            for (Part part : parts) {
                BlockPos target = basePos.above(part.offsetY());
                BlockState existing = level.getBlockState(target);
                if (existing.is(partBlock)) {
                    level.setBlock(target, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                }
            }
        } finally {
            SUPPRESS_TEARDOWN.set(prev);
        }
    }

    @Override
    public void onBlockStateChange(LevelReader level, BlockPos pos, BlockState oldState, BlockState newState) {
        super.onBlockStateChange(level, pos, oldState, newState);
        if (level instanceof ServerLevel server) {
            // Fires even under /setblock ... strict (flag 818) when onPlace is skipped; purely marks the chunk for periodic audit.
            trackChunk(server, pos);
        }
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moved) {
        super.onPlace(state, level, pos, oldState, moved);
        if (!level.isClientSide()) {
            trackChunk(level, pos);
            if (!state.is(oldState.getBlock()) || partOf(state) != partOf(oldState)) {
                level.scheduleTick(pos, this, 1);
            }
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!hasValidBase(level, pos, state)) {
            clearSilently(level, pos);
            return;
        }
        BlockPos base = validBasePos(pos, state);
        if (base != null) {
            BlockState baseState = level.getBlockState(base);
            if (baseState.getBlock() instanceof MachineBlock) {
                BlockState synced = state
                        .setValue(FACING, baseState.getValue(MachineBlock.FACING))
                        .setValue(ACTIVE, baseState.getValue(MachineBlock.ACTIVE));
                if (synced != state) {
                    level.setBlock(pos, synced, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!hasValidBase(level, pos, state)) {
            clearSilently(level, pos);
        }
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess scheduledTickAccess,
            BlockPos pos, Direction direction, BlockPos neighborPos, BlockState neighborState, RandomSource random) {
        if (direction == Direction.DOWN && !hasValidBase(level, pos, state)) {
            // Schedule silent cleanup on tick instead of returning AIR directly so invalid neighbor transitions never tear down the base with drops.
            scheduledTickAccess.scheduleTick(pos, this, 1);
        }
        return super.updateShape(state, level, scheduledTickAccess, pos, direction, neighborPos, neighborState, random);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        MachineBlockEntity machine = baseEntity(level, pos, state);
        if (machine != null) {
            if (!level.isClientSide() && machine.interact(player)) {
                if (player.isShiftKeyDown()) {
                    player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("port.rematter.closed.structure"));
                } else {
                    player.openMenu(machine, buf -> MachineMenu.writeMachineInit(buf, machine, false, -1, player));
                }
            }
            return InteractionResult.SUCCESS;
        }
        if (!level.isClientSide() && !hasValidBase(level, pos, state)) {
            clearSilently(level, pos);
        }
        return InteractionResult.PASS;
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
        return InteractionResult.TRY_WITH_EMPTY_HAND;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        return List.of();
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData, Player player) {
        if (includeData) {
            MachineBlockEntity machine = baseEntity(level, pos, state);
            BlockPos base = validBasePos(pos, state);
            if (machine == null || base == null || !machine.canRemove(player)) {
                return ItemStack.EMPTY;
            }
            BlockState baseState = level.getBlockState(base);
            if (baseState.getBlock() instanceof MachineBlock mb) {
                return mb.storedItem(machine, level.registryAccess());
            }
            return ItemStack.EMPTY;
        }
        return new ItemStack(ModContent.MACHINES.get(baseKind).get());
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (level instanceof ServerLevel server) {
            BlockPos base = validBasePos(pos, state);
            if (base != null) {
                BlockState baseState = server.getBlockState(base);
                if (baseState.getBlock() instanceof MachineBlock mb && mb.kind() == baseKind
                        && MachineProtection.canBreak(server, base, baseState, server.getBlockEntity(base), player)) {
                    if (player.isCreative()) {
                        if (server.getBlockEntity(base) instanceof MachineBlockEntity machine && machine.hasStoredResources()) {
                            mb.playerWillDestroy(server, base, baseState, player);
                        }
                        server.setBlock(base, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    } else {
                        server.destroyBlock(base, player.hasCorrectToolForDrops(baseState, server, base), player);
                    }
                }
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        if (SUPPRESS_TEARDOWN.get() || level.getBlockState(pos).is(this)) return;
        BlockPos base = validBasePos(pos, state);
        if (base == null) return;
        BlockState baseState = level.getBlockState(base);
        if (baseState.getBlock() instanceof MachineBlock mb && mb.kind() == baseKind) {
            // Part was removed externally (e.g. non-player break/command): tear down the whole generator cleanly.
            level.destroyBlock(base, !moved);
        }
    }

    public static int lightEmission(BlockState state) {
        if (!state.getValue(ACTIVE)) return 0;
        Part part = partOf(state);
        if (part == null) return 0;
        return switch (part) {
            case WIND_TOP -> 4;
            case RESONANCE_TOP -> 10;
            case WIND_MID -> 0;
        };
    }
}
