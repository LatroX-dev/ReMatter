package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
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
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * 1x1 solid-state Universal Void / Matter Annihilator (quiet solid-state device per docs/sound-design.md).
 * Safely destroys unwanted Items, Fluids, and Gases fed via pipes/hoppers (gated by Redstone & Automation)
 * or explicit manual GUI trash slot drops (respecting the Item filter), with Whitelist/Blacklist filtering
 * (up to 8 resource IDs), 5 connectable sides (front permanently closed), ReMatter Security, and unknown-schema locking.
 */
public final class MatterVoidBlockEntity extends BlockEntity implements MenuProvider {
    public static final int SCHEMA = 1;
    public static final int MAX_FILTER_ENTRIES = 8;

    public static final List<MachinePortMode> ALLOWED_PORT_MODES = PortSides.MATTER_VOID_PORT_MODES;

    private static final int DEFAULT_PORT_MODES = PortSides.pack(
            side -> side == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "port_modes", "redstone_mode",
            "automation", "paused", "filter_whitelist", "filter_count",
            "filter_0", "filter_1", "filter_2", "filter_3", "filter_4", "filter_5", "filter_6", "filter_7",
            "voided_count");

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

    public static int sanitizePortModes(int raw) {
        return PortSides.sanitizeMatterVoidPorts(raw);
    }

    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private int portModes = DEFAULT_PORT_MODES;
    private RedstoneMode redstoneMode = RedstoneMode.IGNORED;
    private boolean automationAllowed = true;
    private boolean paused = true;
    private boolean filterWhitelist;
    private List<Identifier> filterIds = List.of();
    private Set<Identifier> filterSet = Set.of();
    private int filterRevision;
    private long voidedCount;

    private final SnapshotJournal<Long> countJournal = new SnapshotJournal<>() {
        @Override protected Long createSnapshot() { return voidedCount; }
        @Override protected void revertToSnapshot(Long snap) { voidedCount = snap; }
        @Override protected void onRootCommit(Long original) {
            if (voidedCount != original) markChunkDirtyOnly();
        }
    };

    public MatterVoidBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.MATTER_VOID_ENTITY.get(), pos, state);
    }

    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public int packedPortModes() { return portModes; }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean paused() { return paused; }
    public boolean filterWhitelist() { return filterWhitelist; }
    public List<Identifier> filterIds() { return filterIds; }
    public int filterRevision() { return filterRevision; }
    public long voidedCount() { return voidedCount; }

    private @Nullable BlockState installedState() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return null;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(worldPosition) != this) return null;
        BlockState state = chunk.getBlockState(worldPosition);
        return state.getBlock() instanceof MatterVoidBlock ? state : null;
    }

    public boolean networkLive() {
        return installedState() != null;
    }

    private boolean hasConsistentOwnership() {
        return owner != null || securityMode == SecurityMode.PUBLIC;
    }

    public boolean canAccess(Player player) {
        if (locked() || !hasConsistentOwnership()) return false;
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean canManageSecurity(Player player) {
        if (locked() || !hasConsistentOwnership()) return false;
        return MachineAccess.canManage(owner, player);
    }

    public boolean canRemove(Player player) {
        return !locked() && !player.isSpectator() && canAccess(player);
    }

    public boolean stillValid(Player player) {
        return networkLive() && canAccess(player) && Container.stillValidBlockEntity(this, player);
    }

    public MachinePortMode portMode(MachinePortMode.Side side) { return PortSides.unpack(portModes, side); }

    public MachinePortMode worldPortMode(Direction worldDir) {
        BlockState st = getBlockState();
        Direction front = st.hasProperty(MatterVoidBlock.FACING)
                ? st.getValue(MatterVoidBlock.FACING) : Direction.NORTH;
        return portMode(MachinePortMode.Side.local(front, worldDir));
    }

    private boolean redstoneAllows() {
        if (redstoneMode == RedstoneMode.IGNORED) return true;
        if (!(level instanceof ServerLevel server)) return false;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return redstoneMode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    public boolean allowsResource(PipeMedium medium, @Nullable Identifier primaryId, @Nullable Identifier secondaryId) {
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

    public boolean allowsPipeInput(Direction side, PipeMedium medium, PipeNetwork.AccessContext ctx) {
        if (!networkLive() || !automationAllowed || !hasConsistentOwnership()) return false;
        MachinePortMode required = switch (medium) {
            case ITEM -> MachinePortMode.ITEM_INPUT;
            case FLUID -> MachinePortMode.FLUID_INPUT;
            case GAS -> MachinePortMode.CHEMICAL;
        };
        if (!worldPortMode(side).allows(required)) return false;
        return level instanceof ServerLevel server && ctx.allowsEndpoint(server, owner, securityMode);
    }

    /** Transactionally voids a gas/chemical transfer routed via Gas Pipes. */
    public long voidGasTransactional(Direction side, @Nullable Identifier primaryId, @Nullable Identifier secondaryId,
                                     long amount, TransactionContext tx) {
        if (amount <= 0L || paused || !networkLive() || !automationAllowed || !hasConsistentOwnership() || !redstoneAllows()) return 0L;
        if (!worldPortMode(side).allows(MachinePortMode.CHEMICAL)) return 0L;
        if (!allowsResource(PipeMedium.GAS, primaryId, secondaryId)) return 0L;
        countJournal.updateSnapshots(tx);
        voidedCount = GasExternalBridge.saturatingAdd(voidedCount, amount);
        return amount;
    }

    /** Explicit manual GUI trash-slot disposal (intentionally bypasses Redstone/Automation; respects Item filter). */
    public boolean voidManualStack(ItemStack stack) {
        if (!networkLive() || stack.isEmpty()) return false;
        Identifier id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!allowsResource(PipeMedium.ITEM, id, null)) return false;
        voidedCount = GasExternalBridge.saturatingAdd(voidedCount, stack.getCount());
        markChunkDirtyOnly();
        return true;
    }

    public @Nullable ResourceHandler<ItemResource> itemHandler(@Nullable Direction side) {
        if (side == null || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return null;
        if (!worldPortMode(side).allows(MachinePortMode.ITEM_INPUT)) return null;
        return new VoidItemHandler(side, null);
    }

    public @Nullable ResourceHandler<ItemResource> pipeItemBridge(Direction side) {
        return pipeItemBridge(side, new PipeNetwork.AccessContext(owner, securityMode));
    }

    public @Nullable ResourceHandler<ItemResource> pipeItemBridge(Direction side, PipeNetwork.AccessContext ctx) {
        if (!allowsPipeInput(side, PipeMedium.ITEM, ctx)) return null;
        return new VoidItemHandler(side, ctx);
    }

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (side == null || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return null;
        if (!worldPortMode(side).allows(MachinePortMode.FLUID_INPUT)) return null;
        return new VoidFluidHandler(side, null);
    }

    public @Nullable ResourceHandler<FluidResource> pipeFluidBridge(Direction side) {
        return pipeFluidBridge(side, new PipeNetwork.AccessContext(owner, securityMode));
    }

    public @Nullable ResourceHandler<FluidResource> pipeFluidBridge(Direction side, PipeNetwork.AccessContext ctx) {
        if (!allowsPipeInput(side, PipeMedium.FLUID, ctx)) return null;
        return new VoidFluidHandler(side, ctx);
    }

    private final class VoidItemHandler implements ResourceHandler<ItemResource> {
        private final Direction side;
        private final PipeNetwork.@Nullable AccessContext pipeCtx;
        VoidItemHandler(Direction side, PipeNetwork.@Nullable AccessContext pipeCtx) {
            this.side = side;
            this.pipeCtx = pipeCtx;
        }

        private boolean live() {
            BlockState st = installedState();
            if (st == null || !automationAllowed || !hasConsistentOwnership()) return false;
            Direction front = st.hasProperty(MatterVoidBlock.FACING) ? st.getValue(MatterVoidBlock.FACING) : Direction.NORTH;
            if (!portMode(MachinePortMode.Side.local(front, side)).allows(MachinePortMode.ITEM_INPUT)) return false;
            if (pipeCtx == null) return securityMode == SecurityMode.PUBLIC;
            return level instanceof ServerLevel server && pipeCtx.allowsEndpoint(server, owner, securityMode);
        }

        @Override public int size() { return 1; }
        @Override public ItemResource getResource(int i) { return ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int i) { return 0L; }
        @Override public long getCapacityAsLong(int i, ItemResource r) {
            return i == 0 && !paused && live() && redstoneAllows() && (r.isEmpty() || isValid(i, r)) ? 64L : 0L;
        }
        @Override public boolean isValid(int i, ItemResource r) {
            return i == 0 && !r.isEmpty() && !paused && live() && allowsResource(PipeMedium.ITEM, BuiltInRegistries.ITEM.getKey(r.getItem()), null);
        }
        @Override public int extract(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            return 0;
        }
        @Override public int insert(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (i != 0 || amount <= 0 || paused || !live() || !redstoneAllows()) return 0;
            if (!allowsResource(PipeMedium.ITEM, BuiltInRegistries.ITEM.getKey(r.getItem()), null)) return 0;
            countJournal.updateSnapshots(tx);
            voidedCount = GasExternalBridge.saturatingAdd(voidedCount, amount);
            return amount;
        }
    }

    private final class VoidFluidHandler implements ResourceHandler<FluidResource> {
        private final Direction side;
        private final PipeNetwork.@Nullable AccessContext pipeCtx;
        VoidFluidHandler(Direction side, PipeNetwork.@Nullable AccessContext pipeCtx) {
            this.side = side;
            this.pipeCtx = pipeCtx;
        }

        private boolean live() {
            BlockState st = installedState();
            if (st == null || !automationAllowed || !hasConsistentOwnership()) return false;
            Direction front = st.hasProperty(MatterVoidBlock.FACING) ? st.getValue(MatterVoidBlock.FACING) : Direction.NORTH;
            if (!portMode(MachinePortMode.Side.local(front, side)).allows(MachinePortMode.FLUID_INPUT)) return false;
            if (pipeCtx == null) return securityMode == SecurityMode.PUBLIC;
            return level instanceof ServerLevel server && pipeCtx.allowsEndpoint(server, owner, securityMode);
        }

        @Override public int size() { return 1; }
        @Override public FluidResource getResource(int i) { return FluidResource.EMPTY; }
        @Override public long getAmountAsLong(int i) { return 0L; }
        @Override public long getCapacityAsLong(int i, FluidResource r) {
            return i == 0 && !paused && live() && redstoneAllows() && (r.isEmpty() || isValid(i, r)) ? 1_000_000L : 0L;
        }
        @Override public boolean isValid(int i, FluidResource r) {
            return i == 0 && !r.isEmpty() && !paused && live() && allowsResource(PipeMedium.FLUID, BuiltInRegistries.FLUID.getKey(r.getFluid()), null);
        }
        @Override public int extract(int i, FluidResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            return 0;
        }
        @Override public int insert(int i, FluidResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (i != 0 || amount <= 0 || paused || !live() || !redstoneAllows()) return 0;
            if (!allowsResource(PipeMedium.FLUID, BuiltInRegistries.FLUID.getKey(r.getFluid()), null)) return 0;
            countJournal.updateSnapshots(tx);
            voidedCount = GasExternalBridge.saturatingAdd(voidedCount, amount);
            return amount;
        }
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (locked()) return;
        UUID next = placer instanceof Player p && !(p instanceof FakePlayer) ? p.getUUID() : null;
        if (!Objects.equals(owner, next)) { owner = next; markChunkDirtyOnly(); }
        if (securityMode == SecurityMode.PUBLIC && owner != null) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) { customName = fromItem; markChunkDirtyOnly(); }
    }

    public boolean interact(Player player) {
        if (locked()) {
            if (!player.level().isClientSide()) {
                player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
            }
            return false;
        }
        if (!hasConsistentOwnership()) {
            if (!player.level().isClientSide()) {
                player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
            }
            return false;
        }
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            owner = player.getUUID();
            markChunkDirtyOnly();
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    /** Strictly validates every entry; rejects malformed or oversized filter lists without altering the active filter. */
    public boolean configureFilter(boolean nextWhitelist, @Nullable List<Identifier> nextFilters, String nextName) {
        if (!networkLive() || nextFilters == null || nextFilters.size() > MAX_FILTER_ENTRIES) return false;
        var clean = new LinkedHashSet<Identifier>(nextFilters.size());
        for (Identifier id : nextFilters) {
            if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
            clean.add(id);
        }
        List<Identifier> finalList = List.copyOf(clean);
        String cleanName = CustomNames.sanitize(nextName);
        boolean filterChanged = filterWhitelist != nextWhitelist || !filterIds.equals(finalList);
        boolean nameChanged = !customName.equals(cleanName);
        if (!filterChanged && !nameChanged) return true;
        if (filterChanged) {
            filterWhitelist = nextWhitelist;
            filterIds = finalList;
            filterSet = Set.copyOf(finalList);
            filterRevision++;
        }
        customName = cleanName;
        markChunkDirtyOnly();
        return true;
    }

    /**
     * Revision-guarded filter update used by concurrent GUI viewers so a stale client never overwrites another
     * viewer's newly saved Blacklist/Whitelist. Does not touch {@code customName}.
     */
    public boolean configureFilterIfRevision(int expectedRevision, boolean nextWhitelist, @Nullable List<Identifier> nextFilters) {
        if (!networkLive() || expectedRevision != filterRevision || nextFilters == null || nextFilters.size() > MAX_FILTER_ENTRIES) {
            return false;
        }
        var clean = new LinkedHashSet<Identifier>(nextFilters.size());
        for (Identifier id : nextFilters) {
            if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH || !clean.add(id)) {
                return false;
            }
        }
        List<Identifier> finalList = List.copyOf(clean);
        if (filterWhitelist == nextWhitelist && filterIds.equals(finalList)) return true;
        filterWhitelist = nextWhitelist;
        filterIds = finalList;
        filterSet = Set.copyOf(finalList);
        filterRevision++;
        markChunkDirtyOnly();
        return true;
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        markChunkDirtyOnly();
    }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (next != SecurityMode.PUBLIC && owner == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) { return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous()); }

    public boolean stepPortMode(MachinePortMode.Side side, boolean forward) {
        if (!networkLive() || side == null || side == MachinePortMode.Side.FRONT) return false;
        MachinePortMode cur = portMode(side);
        int idx = ALLOWED_PORT_MODES.indexOf(cur);
        if (idx < 0) idx = 0;
        return setPortMode(side, ALLOWED_PORT_MODES.get(Math.floorMod(idx + (forward ? 1 : -1), ALLOWED_PORT_MODES.size())));
    }

    public boolean setPortMode(MachinePortMode.Side side, MachinePortMode next) {
        if (!networkLive() || side == null || side == MachinePortMode.Side.FRONT || next == null || !ALLOWED_PORT_MODES.contains(next)) return false;
        int packed = PortSides.with(portModes, side, next);
        if (packed == portModes) return false;
        portModes = packed;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setAllPortModes(int raw) {
        if (!networkLive() || !PortSides.validPackedMatterVoidPorts(raw)) return false;
        if (raw == portModes) return false;
        portModes = raw;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setRedstoneMode(RedstoneMode next) {
        if (!networkLive() || next == null || next == RedstoneMode.PULSE || redstoneMode == next) return false;
        redstoneMode = next;
        markChunkDirtyOnly();
        return true;
    }

    public boolean cycleRedstoneMode(boolean forward) { return setRedstoneMode(redstoneMode.stepSimple(forward)); }

    public boolean togglePaused() {
        return setPaused(!paused);
    }

    public boolean setPaused(boolean next) {
        if (!networkLive() || paused == next) return false;
        paused = next;
        markChunkDirtyOnly();
        return true;
    }

    public boolean toggleAutomation() {
        return setAutomationAllowed(!automationAllowed);
    }

    public boolean setAutomationAllowed(boolean next) {
        if (!networkLive() || automationAllowed == next) return false;
        automationAllowed = next;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    private void markChunkDirtyOnly() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            setChanged();
        }
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (locked()) { output.store(RAW, unsupportedData); return; }
        output.putInt("schema", SCHEMA);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (portModes != DEFAULT_PORT_MODES) output.putInt("port_modes", portModes);
        if (redstoneMode != RedstoneMode.IGNORED) output.putString("redstone_mode", redstoneMode.getSerializedName());
        if (!automationAllowed) output.putBoolean("automation", false);
        output.putBoolean("paused", paused);
        if (filterWhitelist) output.putBoolean("filter_whitelist", true);
        if (!filterIds.isEmpty()) {
            output.putInt("filter_count", filterIds.size());
            for (int i = 0; i < filterIds.size(); i++) output.putString("filter_" + i, filterIds.get(i).toString());
        }
        if (voidedCount > 0L) output.putLong("voided_count", voidedCount);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        CompoundTag raw = input.read(RAW).orElseGet(CompoundTag::new);
        unsupportedData = raw;
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        portModes = DEFAULT_PORT_MODES;
        redstoneMode = RedstoneMode.IGNORED;
        automationAllowed = true;
        paused = true;
        filterWhitelist = false;
        filterIds = List.of();
        filterSet = Set.of();
        voidedCount = 0L;

        if (raw.isEmpty()) {
            unsupportedData = null;
            return;
        }
        if (raw.contains("schema")) {
            if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA) return;
        }
        for (String key : raw.keySet()) {
            if (!FIELDS_V1.contains(key)) return;
        }

        UUID loadedOwner = null;
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof StringTag s)) return;
            try { loadedOwner = UUID.fromString(s.value()); } catch (IllegalArgumentException e) { return; }
        }
        SecurityMode loadedSec = SecurityMode.PUBLIC;
        if (raw.contains("security")) {
            if (!(raw.get("security") instanceof StringTag s) || !SecurityMode.validName(s.value())) return;
            loadedSec = SecurityMode.load(s.value());
        }
        if (loadedSec != SecurityMode.PUBLIC && loadedOwner == null) return;

        int loadedPorts = DEFAULT_PORT_MODES;
        if (raw.contains("port_modes")) {
            if (!(raw.get("port_modes") instanceof IntTag)) return;
            loadedPorts = raw.getIntOr("port_modes", -1);
            if (!PortSides.validPackedMatterVoidPorts(loadedPorts)) return;
        }
        RedstoneMode loadedRs = RedstoneMode.IGNORED;
        if (raw.contains("redstone_mode")) {
            if (!(raw.get("redstone_mode") instanceof StringTag s) || !RedstoneMode.validSimpleName(s.value())) return;
            loadedRs = RedstoneMode.loadSimple(s.value());
        }
        boolean loadedAuto = true;
        if (raw.contains("automation")) {
            if (!(raw.get("automation") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedAuto = b.value() != 0;
        }
        boolean loadedPaused = true;
        if (raw.contains("paused")) {
            if (!(raw.get("paused") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedPaused = b.value() != 0;
        }
        boolean loadedWhitelist = false;
        if (raw.contains("filter_whitelist")) {
            if (!(raw.get("filter_whitelist") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return;
            loadedWhitelist = b.value() != 0;
        }
        int cnt = 0;
        if (raw.contains("filter_count")) {
            if (!(raw.get("filter_count") instanceof IntTag)) return;
            cnt = raw.getIntOr("filter_count", -1);
            if (cnt < 0 || cnt > MAX_FILTER_ENTRIES) return;
        }
        // Reject stray filter_i keys beyond filter_count or malformed/duplicate/overlong canonical filter IDs (never weaken a blacklist or crash menu init!).
        var loadedFilters = new LinkedHashSet<Identifier>(cnt);
        for (int i = 0; i < MAX_FILTER_ENTRIES; i++) {
            String key = "filter_" + i;
            if (i < cnt) {
                if (!(raw.get(key) instanceof StringTag s)) return;
                String sVal = s.value();
                if (sVal.isEmpty() || sVal.length() > CellPartitionData.MAX_ID_LENGTH) return;
                Identifier parsed = Identifier.tryParse(sVal);
                if (parsed == null || parsed.getPath().isEmpty()
                        || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH
                        || !loadedFilters.add(parsed)) {
                    return;
                }
            } else if (raw.contains(key)) {
                return;
            }
        }
        long loadedVoided = 0L;
        if (raw.contains("voided_count")) {
            if (!(raw.get("voided_count") instanceof LongTag)) return;
            loadedVoided = raw.getLongOr("voided_count", -1L);
            if (loadedVoided < 0L) return;
        }
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return;

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        portModes = loadedPorts;
        redstoneMode = loadedRs;
        automationAllowed = loadedAuto;
        paused = loadedPaused;
        filterWhitelist = loadedWhitelist;
        filterIds = List.copyOf(loadedFilters);
        filterSet = Set.copyOf(loadedFilters);
        voidedCount = loadedVoided;
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("port_modes", portModes);
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int prev = portModes;
        portModes = sanitizePortModes(input.getIntOr("port_modes", prev));
        if (portModes != prev && level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    @Override public ModelData getModelData() {
        return ModelData.of(PortSides.PLATES, PortSides.packAppearances(side -> PortAppearance.of(portMode(side))));
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeBoolean(filterWhitelist);
        buf.writeVarInt(filterIds.size());
        for (Identifier id : filterIds) buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
        buf.writeVarInt(filterRevision);
        buf.writeVarInt(portModes);
        buf.writeVarInt(redstoneMode.ordinal());
        buf.writeBoolean(automationAllowed);
        buf.writeBoolean(paused);
        buf.writeVarLong(voidedCount);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
    }

    @Override public Component getDisplayName() { return CustomNames.displayName(customName, "block.rematter.matter_void"); }
    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return !locked() && canAccess(player) ? new MatterVoidMenu(id, inventory, this) : null;
    }
}
