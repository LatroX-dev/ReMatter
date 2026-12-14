package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Server-authoritative inline Fluid & Gas Pipe Valve.
 * Enforces non-chunk-loading Redstone gating, Bidirectional or One-Way flow (Green Input -> Red Output),
 * transactional shared per-tick rate limits, canonical Whitelist/Blacklist Fluid/Gas/Chemical filtering,
 * and lossless schema preservation (locking closed on unknown future NBT).
 */
public final class PipeValveBlockEntity extends BlockEntity implements MenuProvider {
    public static final int MAX_RATE_LIMIT = 1_000_000;
    public static final int MAX_FILTER_ENTRIES = 8;

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "gate_mode", "direction_mode",
            "rate_limit", "filter_whitelist", "filter_count",
            "filter_0", "filter_1", "filter_2", "filter_3", "filter_4", "filter_5", "filter_6", "filter_7");

    private static final MapCodec<CompoundTag> RAW = new MapCodec<>() {
        @Override public <T> Stream<T> keys(DynamicOps<T> ops) { return Stream.empty(); }
        @Override public <T> DataResult<CompoundTag> decode(DynamicOps<T> ops, MapLike<T> input) {
            var raw = new CompoundTag();
            input.entries().forEach(entry -> ops.getStringValue(entry.getFirst()).result()
                    .filter(key -> !METADATA.contains(key))
                    .ifPresent(key -> raw.put(key, ops.convertTo(NbtOps.INSTANCE, entry.getSecond()))));
            return DataResult.success(raw);
        }
        @Override public <T> RecordBuilder<T> encode(CompoundTag raw, DynamicOps<T> ops, RecordBuilder<T> prefix) {
            for (String key : raw.keySet()) prefix.add(key, NbtOps.INSTANCE.convertTo(ops, raw.get(key)));
            return prefix;
        }
    };

    private record BudgetSnapshot(long tick, long spent) {}

    public enum GateMode {
        ALWAYS_OPEN, REDSTONE_HIGH, REDSTONE_LOW;

        public String key() { return name().toLowerCase(Locale.ROOT); }
        public GateMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static GateMode byIndex(int i) { var v = values(); return i >= 0 && i < v.length ? v[i] : ALWAYS_OPEN; }
        public static GateMode byIndexStrict(int i) {
            var v = values();
            if (i < 0 || i >= v.length) throw new IllegalArgumentException("Invalid GateMode ordinal: " + i);
            return v[i];
        }
        public static @Nullable GateMode tryLoad(String raw) {
            for (var v : values()) if (v.key().equalsIgnoreCase(raw)) return v;
            return null;
        }
        public static GateMode load(String raw) {
            GateMode parsed = tryLoad(raw);
            return parsed != null ? parsed : ALWAYS_OPEN;
        }
    }

    public enum DirectionMode {
        BIDIRECTIONAL, ONE_WAY;

        public String key() { return name().toLowerCase(Locale.ROOT); }
        public DirectionMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static DirectionMode byIndex(int i) { var v = values(); return i >= 0 && i < v.length ? v[i] : BIDIRECTIONAL; }
        public static DirectionMode byIndexStrict(int i) {
            var v = values();
            if (i < 0 || i >= v.length) throw new IllegalArgumentException("Invalid DirectionMode ordinal: " + i);
            return v[i];
        }
        public static @Nullable DirectionMode tryLoad(String raw) {
            for (var v : values()) if (v.key().equalsIgnoreCase(raw)) return v;
            return null;
        }
        public static DirectionMode load(String raw) {
            DirectionMode parsed = tryLoad(raw);
            return parsed != null ? parsed : BIDIRECTIONAL;
        }
    }

    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private GateMode gateMode = GateMode.ALWAYS_OPEN;
    private DirectionMode directionMode = DirectionMode.BIDIRECTIONAL;
    private int rateLimit; // 0 = unlimited
    private boolean filterWhitelist;
    private List<Identifier> filterIds = List.of();
    private Set<Identifier> filterSet = Set.of();
    private boolean redstonePowered;
    private boolean gateOpen = true;
    private boolean gateEvaluated = true;
    private static final int PRIORITY_BUCKETS = PipeConnectorConfig.MAX_PRIORITY - PipeConnectorConfig.MIN_PRIORITY + 1;
    private long budgetTick = Long.MIN_VALUE;
    private long budgetSpent;
    private final int[] roundRobinCursors = new int[Direction.values().length * PRIORITY_BUCKETS];

    private final SnapshotJournal<BudgetSnapshot> budgetJournal = new SnapshotJournal<>() {
        @Override protected BudgetSnapshot createSnapshot() { return new BudgetSnapshot(budgetTick, budgetSpent); }
        @Override protected void revertToSnapshot(BudgetSnapshot snapshot) {
            budgetTick = snapshot.tick();
            budgetSpent = snapshot.spent();
        }
    };

    private final SnapshotJournal<int[]> cursorJournal = new SnapshotJournal<>() {
        @Override protected int[] createSnapshot() { return roundRobinCursors.clone(); }
        @Override protected void revertToSnapshot(int[] snapshot) {
            System.arraycopy(snapshot, 0, roundRobinCursors, 0, roundRobinCursors.length);
        }
    };

    private static int cursorSlot(@Nullable Direction side, int priority) {
        int d = side == null ? 0 : side.ordinal();
        int p = Math.clamp(priority, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY)
                - PipeConnectorConfig.MIN_PRIORITY;
        return d * PRIORITY_BUCKETS + p;
    }

    public int peekRoundRobinIndex(int size) {
        return peekRoundRobinIndex(Direction.NORTH, 0, size);
    }

    public int peekRoundRobinIndex(@Nullable Direction side, int priority, int size) {
        return size <= 0 ? 0 : Math.floorMod(roundRobinCursors[cursorSlot(side, priority)], size);
    }

    public void setRoundRobinNextIndex(int nextIndex, int size, TransactionContext tx) {
        setRoundRobinNextIndex(Direction.NORTH, 0, nextIndex, size, tx);
    }

    public void setRoundRobinNextIndex(@Nullable Direction side, int priority, int nextIndex, int size, TransactionContext tx) {
        if (size <= 0) return;
        cursorJournal.updateSnapshots(tx);
        roundRobinCursors[cursorSlot(side, priority)] = Math.floorMod(nextIndex, size);
    }

    /** Pipe Valves have no analog comparator signal; mark chunk dirty without triggering comparator neighbor walks. */
    @Override public void setChanged() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            super.setChanged();
        }
    }

    public PipeValveBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.PIPE_VALVE_ENTITY.get(), pos, state);
    }

    public static List<Identifier> sanitizeFilter(List<Identifier> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        var clean = new LinkedHashSet<Identifier>();
        for (var id : raw) {
            if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) continue;
            clean.add(id);
            if (clean.size() >= MAX_FILTER_ENTRIES) break;
        }
        return List.copyOf(clean);
    }

    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        setChanged();
    }
    public GateMode gateMode() { return gateMode; }
    public DirectionMode directionMode() { return directionMode; }
    public boolean isOneWay() { return directionMode == DirectionMode.ONE_WAY; }
    public Direction outputSide() { return getBlockState().getValue(PipeValveBlock.FACING); }
    public Direction inputSide() { return outputSide().getOpposite(); }
    public int rateLimit() { return rateLimit; }
    public boolean filterWhitelist() { return filterWhitelist; }
    public List<Identifier> filterIds() { return filterIds; }
    public boolean isGateEvaluated() { return gateEvaluated; }
    public boolean redstonePowered() { ensureGateEvaluated(); return redstonePowered; }
    public boolean isOpen() { ensureGateEvaluated(); return !locked() && gateOpen; }

    /**
     * Checks whether fluid or gas entering this valve from {@code enteredFace} and exiting through
     * {@code exitFace} is permitted by the valve's open state and direction mode.
     */
    public boolean allowsDirection(Direction enteredFace, Direction exitFace) {
        if (locked() || !networkLive() || !isOpen()) return false;
        Direction out = outputSide();
        Direction in = inputSide();
        if (enteredFace == in && exitFace == out) return true;
        if (!isOneWay() && enteredFace == out && exitFace == in) return true;
        return false;
    }

    public boolean allowsResource(@Nullable Identifier resourceId) {
        return allowsResource(resourceId, null);
    }

    /** Evaluates Whitelist/Blacklist filter using canonical chemical equivalence (Mekanism <-> ReMatter) for gases. */
    public boolean allowsResource(@Nullable Identifier primaryId, @Nullable Identifier secondaryId) {
        return allowsResource(PipeMedium.GAS, primaryId, secondaryId);
    }

    /** Evaluates Whitelist/Blacklist filter for the given pipe medium (chemical alias equivalence only on GAS). */
    public boolean allowsResource(PipeMedium medium, @Nullable Identifier primaryId, @Nullable Identifier secondaryId) {
        if (locked()) return false;
        if (filterSet.isEmpty()) return !filterWhitelist;
        boolean listed = (primaryId != null && filterSet.contains(primaryId))
                || (secondaryId != null && filterSet.contains(secondaryId));
        if (!listed && medium == PipeMedium.GAS) {
            for (Identifier entry : filterIds) {
                if (GasExternalBridge.idsEquivalent(entry, primaryId)
                        || GasExternalBridge.idsEquivalent(entry, secondaryId)) {
                    listed = true;
                    break;
                }
            }
        }
        return filterWhitelist ? listed : !listed;
    }

    public long remainingBudget(long gameTick) {
        if (locked() || !networkLive() || !isOpen()) return 0L;
        if (rateLimit <= 0) return Long.MAX_VALUE;
        long spent = budgetTick == gameTick ? budgetSpent : 0L;
        return Math.max(0L, rateLimit - spent);
    }

    /** Transactionally reserves {@code amount} from this valve's shared per-tick budget (rolls back on abort). */
    public void reserveBudget(long gameTick, long amount, TransactionContext tx) {
        if (rateLimit <= 0 || amount <= 0L) return;
        budgetJournal.updateSnapshots(tx);
        if (budgetTick != gameTick) {
            budgetTick = gameTick;
            budgetSpent = 0L;
        }
        budgetSpent = Math.min(rateLimit, budgetSpent + amount);
    }

    /** Maximum horizontal reach of Vanilla {@code SignalGetter.hasNeighborSignal} (conductor at ±1 + RedStoneWireBlock at ±2 reading its neighbor at ±3). */
    public static final int REDSTONE_CHECK_RADIUS = 3;

    /** Checks whether evaluating Vanilla redstone signals around {@code pos} (including conductors and RedStoneWireBlock neighbors) will read ONLY already-loaded chunks. */
    public static boolean isRedstoneRegionLoaded(ServerLevel server, BlockPos pos) {
        int minCx = (pos.getX() - REDSTONE_CHECK_RADIUS) >> 4;
        int maxCx = (pos.getX() + REDSTONE_CHECK_RADIUS) >> 4;
        int minCz = (pos.getZ() - REDSTONE_CHECK_RADIUS) >> 4;
        int maxCz = (pos.getZ() + REDSTONE_CHECK_RADIUS) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (server.getChunkSource().getChunkNow(cx, cz) == null) return false;
            }
        }
        return true;
    }

    /** Discards cached redstone state when a neighbor chunk within {@link #REDSTONE_CHECK_RADIUS} unloads. */
    public void invalidateGateCache() {
        if (locked()) return;
        gateEvaluated = false;
        if (gateMode != GateMode.ALWAYS_OPEN) {
            gateOpen = false;
        }
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }

    private void evaluateGateNonLoading(ServerLevel server) {
        if (locked()) {
            redstonePowered = false;
            gateOpen = false;
            gateEvaluated = true;
            return;
        }
        if (gateMode == GateMode.ALWAYS_OPEN) {
            if (isRedstoneRegionLoaded(server, worldPosition)) {
                redstonePowered = server.hasNeighborSignal(worldPosition);
            }
            gateOpen = true;
            gateEvaluated = true;
            return;
        }
        if (!isRedstoneRegionLoaded(server, worldPosition)) {
            gateOpen = false;
            gateEvaluated = false;
            return;
        }
        boolean powered = server.hasNeighborSignal(worldPosition);
        redstonePowered = powered;
        gateOpen = gateMode == GateMode.REDSTONE_HIGH ? powered : !powered;
        gateEvaluated = true;
    }

    private void ensureGateEvaluated() {
        if (locked()) {
            gateOpen = false;
            gateEvaluated = true;
            return;
        }
        if (gateMode == GateMode.ALWAYS_OPEN) {
            gateOpen = true;
            gateEvaluated = true;
            return;
        }
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread()) return;
        if (!isRedstoneRegionLoaded(server, worldPosition)) {
            gateOpen = false;
            gateEvaluated = false;
            return;
        }
        if (gateEvaluated) return;
        evaluateGateNonLoading(server);
    }

    public boolean networkLive() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    @Override public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
        }
    }

    public void refreshNow() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return;
        evaluateGateNonLoading(server);
        boolean nextOpen = !locked() && gateOpen;
        boolean oneWay = !locked() && directionMode == DirectionMode.ONE_WAY;
        BlockState state = getBlockState();
        if (state.getValue(PipeValveBlock.OPEN) != nextOpen || state.getValue(PipeValveBlock.DIRECTIONAL) != oneWay) {
            server.setBlock(worldPosition, state.setValue(PipeValveBlock.OPEN, nextOpen).setValue(PipeValveBlock.DIRECTIONAL, oneWay),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            server.invalidateCapabilities(worldPosition);
        }
    }

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (side == null || !PipeValveBlock.connectsSide(getBlockState(), side)) return null;
        if (locked() || !networkLive() || securityMode != SecurityMode.PUBLIC) return null;
        return PipeNetwork.valveFluidHandler(this, side);
    }

    public @Nullable ResourceHandler<ItemResource> itemHandler(@Nullable Direction side) {
        if (side == null || !PipeValveBlock.connectsSide(getBlockState(), side)) return null;
        if (locked() || !networkLive() || securityMode != SecurityMode.PUBLIC) return null;
        return PipeNetwork.valveItemHandler(this, side);
    }

    public boolean canManageSecurity(Player player) { return !locked() && MachineAccess.canManage(owner, player); }
    public boolean canAccess(Player player) { return !locked() && MachineAccess.allows(level, owner, securityMode, player); }
    public boolean canRemove(Player player) { return !locked() && !player.isSpectator() && canAccess(player); }
    public boolean stillValid(Player player) { return !locked() && canAccess(player) && Container.stillValidBlockEntity(this, player); }

    void explainRemovalBlock(Player player) {
        if (locked()) player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
        else if (!canAccess(player)) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
    }

    public boolean reverseDirection(Player player) {
        if (locked() || !(level instanceof ServerLevel server) || !networkLive() || player.isSpectator() || !canAccess(player)) return false;
        BlockState state = getBlockState();
        Direction flipped = state.getValue(PipeValveBlock.FACING).getOpposite();
        server.setBlock(worldPosition, state.setValue(PipeValveBlock.FACING, flipped), Block.UPDATE_ALL);
        afterRotation(server);
        return true;
    }

    public void afterRotation(ServerLevel server) {
        refreshNow();
        server.invalidateCapabilities(worldPosition);
        TransportPipeBlock.refreshAround(server, worldPosition);
        server.updateNeighborsAt(worldPosition, getBlockState().getBlock());
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (securityMode == SecurityMode.PUBLIC) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) {
            customName = fromItem;
            setChanged();
        }
        UUID next = placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null;
        if (!Objects.equals(owner, next)) {
            owner = next;
            setChanged();
        }
        refreshNow();
    }

    public boolean interact(Player player) {
        if (locked()) {
            if (!player.level().isClientSide()) {
                player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
            }
            return false;
        }
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            owner = player.getUUID();
            setChanged();
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (locked() || !networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        setChanged();
        if (level instanceof ServerLevel server) {
            TransportPipeBlock.refreshAround(server, worldPosition);
            server.invalidateCapabilities(worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    public void configure(GateMode nextGate, DirectionMode nextDir, int nextRate, boolean nextWhitelist, List<Identifier> nextFilters) {
        configure(nextGate, nextDir, nextRate, nextWhitelist, nextFilters, customName);
    }

    public void configure(GateMode nextGate, DirectionMode nextDir, int nextRate, boolean nextWhitelist,
                          List<Identifier> nextFilters, String nextName) {
        if (locked() || !networkLive() || nextGate == null || nextDir == null) return;
        if (nextRate < 0 || nextRate > MAX_RATE_LIMIT) return;
        List<Identifier> f = sanitizeFilter(nextFilters);
        String cleanName = CustomNames.sanitize(nextName);
        boolean changed = gateMode != nextGate || directionMode != nextDir || rateLimit != nextRate
                || filterWhitelist != nextWhitelist || !filterIds.equals(f) || !customName.equals(cleanName);
        gateMode = nextGate;
        directionMode = nextDir;
        rateLimit = nextRate;
        filterWhitelist = nextWhitelist;
        filterIds = f;
        filterSet = Set.copyOf(f);
        customName = cleanName;
        gateEvaluated = false;
        if (changed) {
            setChanged();
            refreshNow();
            level.invalidateCapabilities(worldPosition);
        }
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeVarInt(gateMode.ordinal());
        buf.writeVarInt(directionMode.ordinal());
        buf.writeVarInt(outputSide().ordinal());
        buf.writeVarInt(rateLimit);
        buf.writeBoolean(filterWhitelist);
        buf.writeVarInt(filterIds.size());
        for (Identifier id : filterIds) buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
        buf.writeBoolean(isOpen());
        buf.writeBoolean(redstonePowered());
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (unsupportedData != null) {
            output.store(RAW, unsupportedData);
            return;
        }
        output.putInt("schema", 1);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (gateMode != GateMode.ALWAYS_OPEN) output.putString("gate_mode", gateMode.key());
        if (directionMode != DirectionMode.BIDIRECTIONAL) output.putString("direction_mode", directionMode.key());
        if (rateLimit > 0) output.putInt("rate_limit", rateLimit);
        if (filterWhitelist) output.putBoolean("filter_whitelist", true);
        if (!filterIds.isEmpty()) {
            output.putInt("filter_count", filterIds.size());
            for (int i = 0; i < filterIds.size(); i++) {
                output.putString("filter_" + i, filterIds.get(i).toString());
            }
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        gateMode = GateMode.ALWAYS_OPEN;
        directionMode = DirectionMode.BIDIRECTIONAL;
        rateLimit = 0;
        filterWhitelist = false;
        filterIds = List.of();
        filterSet = Set.of();
        gateOpen = false;
        gateEvaluated = false;

        var raw = input.read(RAW).orElseGet(CompoundTag::new);
        if (raw.isEmpty()) {
            // Fresh block entity without persisted tag defaults cleanly.
            unsupportedData = null;
            gateOpen = true;
            gateEvaluated = true;
            return;
        }

        // Fail closed & preserve raw NBT verbatim on unknown schema, unknown fields, or invalid values!
        unsupportedData = raw;
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != 1
                || !FIELDS_V1.containsAll(raw.keySet())) {
            gateOpen = false;
            gateEvaluated = true;
            return;
        }

        UUID loadedOwner = null;
        if (raw.contains("owner")) {
            try { loadedOwner = UUID.fromString(raw.getStringOr("owner", "")); }
            catch (IllegalArgumentException invalid) { gateEvaluated = true; return; }
        }
        SecurityMode loadedSec = SecurityMode.PUBLIC;
        if (raw.contains("security")) {
            String rawSec = raw.getStringOr("security", "");
            if (!SecurityMode.validName(rawSec)) { gateEvaluated = true; return; }
            loadedSec = SecurityMode.load(rawSec);
        }
        if (raw.contains("custom_name") && raw.getString("custom_name").isEmpty()) {
            gateEvaluated = true;
            return;
        }
        GateMode loadedGate = GateMode.ALWAYS_OPEN;
        if (raw.contains("gate_mode")) {
            loadedGate = GateMode.tryLoad(raw.getStringOr("gate_mode", ""));
            if (loadedGate == null) { gateEvaluated = true; return; }
        }
        DirectionMode loadedDir = DirectionMode.BIDIRECTIONAL;
        if (raw.contains("direction_mode")) {
            loadedDir = DirectionMode.tryLoad(raw.getStringOr("direction_mode", ""));
            if (loadedDir == null) { gateEvaluated = true; return; }
        }
        int loadedRate = 0;
        if (raw.contains("rate_limit")) {
            if (!(raw.get("rate_limit") instanceof IntTag)) { gateEvaluated = true; return; }
            loadedRate = raw.getIntOr("rate_limit", -1);
            if (loadedRate < 0 || loadedRate > MAX_RATE_LIMIT) { gateEvaluated = true; return; }
        }
        boolean loadedWl = false;
        if (raw.contains("filter_whitelist")) {
            if (!(raw.get("filter_whitelist") instanceof ByteTag)) { gateEvaluated = true; return; }
            loadedWl = raw.getBooleanOr("filter_whitelist", false);
        }
        int count = 0;
        if (raw.contains("filter_count")) {
            if (!(raw.get("filter_count") instanceof IntTag)) { gateEvaluated = true; return; }
            count = raw.getIntOr("filter_count", -1);
            if (count < 0 || count > MAX_FILTER_ENTRIES) { gateEvaluated = true; return; }
        }
        var loadedFilters = new ArrayList<Identifier>(count);
        for (int i = 0; i < count; i++) {
            String key = "filter_" + i;
            if (!raw.contains(key)) { gateEvaluated = true; return; }
            String rawId = raw.getStringOr(key, "");
            Identifier parsed = rawId.isEmpty() || rawId.length() > CellPartitionData.MAX_ID_LENGTH
                    ? null : Identifier.tryParse(rawId);
            if (parsed == null || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                gateEvaluated = true;
                return;
            }
            loadedFilters.add(parsed);
        }
        for (int i = count; i < MAX_FILTER_ENTRIES; i++) {
            if (raw.contains("filter_" + i)) { gateEvaluated = true; return; }
        }

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        gateMode = loadedGate;
        directionMode = loadedDir;
        rateLimit = loadedRate;
        filterWhitelist = loadedWl;
        filterIds = sanitizeFilter(loadedFilters);
        filterSet = Set.copyOf(filterIds);
        gateEvaluated = false;
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, "block.rematter.pipe_valve");
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new PipeValveMenu(id, inventory, this) : null;
    }
}
