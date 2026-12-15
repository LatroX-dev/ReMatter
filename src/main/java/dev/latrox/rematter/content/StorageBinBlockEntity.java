package dev.latrox.rematter.content;

import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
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
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Bulk single-item storage block entity (4 tiers: 4,096 / 16,384 / 65,536 / 1,048,576 items).
 * Features exact transactional NeoForge item storage with SnapshotJournal, optional filter Lock,
 * Void Overflow, 5 connectable sides (front permanently closed) with active Auto-Eject, Redstone gating,
 * ReMatter Security, portable break/place & lossless tier upgrade, privacy-safe BER sync, and unknown-schema locking.
 * Quiet solid-state device per docs/sound-design.md.
 */
public final class StorageBinBlockEntity extends BlockEntity implements MenuProvider {
    public static final int SCHEMA = 1;
    public static final int MAX_PORTABLE_NBT_BYTES = 8_192;
    public static final int MAX_ITEM_TAG_BYTES = 4_096;
    public static final long LEFT_CLICK_EXTRACT_COOLDOWN_TICKS = 4L;

    private record BinSnapshot(ItemResource item, int count) {}

    private StorageBinTier tier;
    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private ItemResource stored = ItemResource.EMPTY;
    private int count;
    private boolean lockedFilter;
    private boolean voidOverflow;
    private int sideModes = StorageBinSideMode.defaultPacked();
    private RedstoneMode redstoneMode = RedstoneMode.IGNORED;
    private boolean automationAllowed = true;
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;
    private boolean pushing;
    private final StorageBinPlayerTransfers playerTransfers = new StorageBinPlayerTransfers(this);
    private boolean clientPrivateHidden;

    private final SnapshotJournal<BinSnapshot> storageJournal = new SnapshotJournal<>() {
        @Override protected BinSnapshot createSnapshot() { return new BinSnapshot(stored, count); }
        @Override protected void revertToSnapshot(BinSnapshot snap) {
            stored = snap.item();
            count = snap.count();
        }
        @Override protected void onRootCommit(BinSnapshot original) {
            if (!original.item().equals(stored) || original.count() != count) {
                markChunkDirtyOnly();
                syncVisuals();
                updateComparator();
            }
        }
    };

    private final ResourceHandler<ItemResource> directExtractSource = new ResourceHandler<>() {
        @Override public int size() { return 1; }
        @Override public ItemResource getResource(int index) { return index == 0 ? stored : ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return index == 0 ? count : 0L; }
        @Override public long getCapacityAsLong(int index, ItemResource resource) { return index == 0 ? capacity() : 0L; }
        @Override public boolean isValid(int index, ItemResource resource) { return false; }
        @Override public int insert(int index, ItemResource resource, int amount, TransactionContext tx) { return 0; }
        @Override public int extract(int index, ItemResource resource, int amount, TransactionContext tx) {
            return index == 0 ? extractInternal(resource, amount, tx) : 0;
        }
    };

    public StorageBinBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.STORAGE_BIN_ENTITY.get(), pos, state);
        this.tier = state.getBlock() instanceof StorageBinBlock b ? b.tier() : StorageBinTier.BASIC;
    }

    public StorageBinTier tier() {
        if (getBlockState().getBlock() instanceof StorageBinBlock b) tier = b.tier();
        return tier;
    }

    public int capacity() { return tier().capacity(); }
    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public ItemResource storedItem() { return stored; }
    public int storedCount() { return count; }
    public boolean lockedFilter() { return lockedFilter; }
    public boolean voidOverflow() { return voidOverflow; }
    public int packedSideModes() { return sideModes; }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean clientPrivateHidden() { return clientPrivateHidden; }

    public StorageBinSideMode sideMode(MachinePortMode.Side local) {
        return StorageBinSideMode.unpack(sideModes, local);
    }

    public StorageBinSideMode worldSideMode(Direction worldDir) {
        Direction front = getBlockState().hasProperty(StorageBinBlock.FACING)
                ? getBlockState().getValue(StorageBinBlock.FACING) : Direction.NORTH;
        return sideMode(MachinePortMode.Side.local(front, worldDir));
    }

    /** Rejects empty stacks and nested container/BE/bundle items to prevent recursive NBT chunk bombs. */
    public static boolean isAllowedItem(ItemResource resource) {
        return StorageBinItemData.isAllowedItem(resource);
    }

    public boolean fitsSerializedLimit(ItemResource resource) {
        if (!isAllowedItem(resource)) return false;
        if (resource.isComponentsPatchEmpty()) return true;
        if (level == null) return true;
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var encoded = ItemResource.CODEC.encodeStart(ops, resource).result().orElse(null);
        if (encoded == null) return false;
        return nbtByteSize(encoded) <= MAX_ITEM_TAG_BYTES;
    }

    public static int nbtByteSize(Tag tag) {
        return StorageBinItemData.nbtByteSize(tag);
    }

    private boolean hasConsistentOwnership() {
        return owner != null || securityMode == SecurityMode.PUBLIC;
    }

    public boolean networkLive() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return false;
        if (!hasConsistentOwnership()) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    public boolean canAccess(Player player) {
        if (locked() || !hasConsistentOwnership()) return false;
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean canManageSecurity(Player player) {
        if (locked() || !hasConsistentOwnership()) return false;
        return MachineAccess.canManage(owner, player);
    }

    public boolean canRemove(Player player) { return !locked() && !player.isSpectator() && canAccess(player); }
    public boolean stillValid(Player player) { return networkLive() && canAccess(player) && Container.stillValidBlockEntity(this, player); }

    public boolean allowsPipeAccess(Direction worldSide, PipeNetwork.AccessContext ctx) {
        if (!networkLive() || !automationAllowed) return false;
        StorageBinSideMode mode = worldSideMode(worldSide);
        if (mode == StorageBinSideMode.DISABLED) return false;
        return ctx.allowsEndpoint((ServerLevel) level, owner, securityMode);
    }

    public boolean allowsPipeInsert(Direction worldSide, PipeNetwork.AccessContext ctx) {
        return allowsPipeAccess(worldSide, ctx) && worldSideMode(worldSide).allowsInsert();
    }

    public boolean allowsPipeExtract(Direction worldSide, PipeNetwork.AccessContext ctx) {
        return allowsPipeAccess(worldSide, ctx) && worldSideMode(worldSide).allowsExtract();
    }

    private boolean redstoneAllows() {
        if (redstoneMode == RedstoneMode.IGNORED) return true;
        if (!(level instanceof ServerLevel server)) return false;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return redstoneMode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        setChanged();
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (locked()) return;
        UUID next = placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null;
        if (!Objects.equals(owner, next)) {
            owner = next;
            markChunkDirtyOnly();
        }
        if (securityMode == SecurityMode.PUBLIC && owner != null) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) {
            customName = fromItem;
            markChunkDirtyOnly();
        }
        syncVisuals();
        updateComparator();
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

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (next != SecurityMode.PUBLIC && owner == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        markChunkDirtyOnly();
        syncVisuals();
        updateComparator();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
            MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    public boolean stepSideMode(MachinePortMode.Side side, boolean forward) {
        if (!networkLive() || side == null || side == MachinePortMode.Side.FRONT) return false;
        StorageBinSideMode next = sideMode(side).step(forward);
        return setSideMode(side, next);
    }

    public boolean setSideMode(MachinePortMode.Side side, StorageBinSideMode next) {
        if (!networkLive() || side == null || side == MachinePortMode.Side.FRONT || next == null) return false;
        int updated = StorageBinSideMode.pack(sideModes, side, next);
        if (updated == sideModes) return false;
        sideModes = updated;
        setChanged();
        syncVisuals();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setAllSideModes(int packed) {
        if (!networkLive() || !StorageBinSideMode.validPacked(packed)) return false;
        if (sideModes == packed) return false;
        sideModes = packed;
        setChanged();
        syncVisuals();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean toggleLockedFilter() {
        if (!networkLive()) return false;
        if (!lockedFilter && stored.isEmpty()) return false; // lock requires a stored item to lock onto
        lockedFilter = !lockedFilter;
        if (!lockedFilter && count <= 0) {
            stored = ItemResource.EMPTY;
        }
        setChanged();
        syncVisuals();
        return true;
    }

    public void setLockedFilterDirect(boolean lock) {
        if (!networkLive()) return;
        if (lock && stored.isEmpty()) return;
        if (lockedFilter == lock) return;
        lockedFilter = lock;
        if (!lockedFilter && count <= 0) {
            stored = ItemResource.EMPTY;
        }
        setChanged();
        syncVisuals();
    }

    public boolean toggleVoidOverflow() {
        if (!networkLive()) return false;
        voidOverflow = !voidOverflow;
        setChanged();
        syncVisuals();
        return true;
    }

    public void setVoidOverflowDirect(boolean next) {
        if (!networkLive() || voidOverflow == next) return;
        voidOverflow = next;
        setChanged();
        syncVisuals();
    }

    public boolean setRedstoneMode(RedstoneMode next) {
        if (!networkLive() || next == null || next == RedstoneMode.PULSE || redstoneMode == next) return false;
        redstoneMode = next;
        markChunkDirtyOnly();
        return true;
    }

    public boolean cycleRedstoneMode(boolean forward) {
        return setRedstoneMode(redstoneMode.stepSimple(forward));
    }

    public boolean toggleAutomation() {
        if (!networkLive()) return false;
        automationAllowed = !automationAllowed;
        setChanged();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public void setAutomationAllowed(boolean next) {
        if (!networkLive() || automationAllowed == next) return;
        automationAllowed = next;
        setChanged();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
    }

    public boolean acceptsItem(ItemResource candidate) {
        if (locked() || !fitsSerializedLimit(candidate)) return false;
        if (stored.isEmpty()) return true;
        return stored.equals(candidate);
    }

    /** Direct transactional insertion used by hand interactions, GUI, and sided capabilities. */
    public int insertInternal(ItemResource resource, int amount, TransactionContext tx) {
        TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
        if (locked() || amount <= 0 || !acceptsItem(resource)) return 0;
        int cap = capacity();
        int room = Math.max(0, cap - count);
        int toStore = Math.min(amount, room);
        if (toStore > 0) {
            storageJournal.updateSnapshots(tx);
            if (stored.isEmpty()) stored = resource;
            count += toStore;
            return voidOverflow ? amount : toStore;
        }
        return voidOverflow ? amount : 0;
    }

    /** Direct transactional extraction used by hand interactions, GUI, and sided capabilities. */
    public int extractInternal(ItemResource resource, int amount, TransactionContext tx) {
        TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
        if (locked() || amount <= 0 || count <= 0 || !stored.equals(resource)) return 0;
        int taken = Math.min(amount, count);
        storageJournal.updateSnapshots(tx);
        count -= taken;
        if (count <= 0) {
            count = 0;
            if (!lockedFilter) stored = ItemResource.EMPTY;
        }
        return taken;
    }

    /**
     * True when {@code player} is within the 10-tick double-right-click (or brief hold) window after a front-face
     * deposit AND the Bin still holds the exact same {@link ItemResource} (including components) that started the window.
     */
    public boolean hasActiveDoubleClickWindow(Player player) {
        return playerTransfers.hasActiveDoubleClickWindow(player);
    }

    /** Consumes an active double-right-click window on empty-hand front click, depositing all matching main-inventory stacks. */
    public boolean tryDoubleClickDeposit(Player player) {
        return playerTransfers.tryDoubleClickDeposit(player);
    }

    /** Atomically moves items from a single player inventory slot into this Bin in one shared transaction (B-P1-12). */
    public int depositFromPlayerSlot(Player player, int invSlot) {
        return playerTransfers.depositFromPlayerSlot(player, invSlot);
    }

    /** Right-click front face insertion with clean double-click deposit-all from player main inventory (slots 0..35). */
    public boolean insertFromPlayerHand(Player player, net.minecraft.world.InteractionHand hand) {
        return playerTransfers.insertFromPlayerHand(player, hand);
    }

    /** Deposits all matching stacks from player main inventory (slots 0..35; offhand untouched) transactionally. */
    public int depositAllMatching(Player player) {
        return playerTransfers.depositAllMatching(player);
    }

    /** Debounced front-display left-click extraction (4-tick per-player cooldown so one click never bursts). */
    public ItemStack tryLeftClickExtract(Player player, int maxItems) {
        return playerTransfers.tryLeftClickExtract(player, maxItems);
    }

    /**
     * Atomically extracts up to {@code maxItems} (capped to the item's max stack size) directly into the player's
     * inventory within a single shared transaction. Never debits more than the inventory actually accepted, so
     * full inventories or cancelled toss events can never lose items.
     */
    public ItemStack extractToPlayer(Player player, int maxItems) {
        return playerTransfers.extractToPlayer(player, maxItems);
    }

    /** Public/external sided capability (only exposed on PUBLIC bins; Pipes use internalPipeBridge with AccessContext!). */
    public @Nullable ResourceHandler<ItemResource> itemHandler(@Nullable Direction worldSide) {
        if (worldSide == null || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) {
            return null;
        }
        StorageBinSideMode mode = worldSideMode(worldSide);
        if (mode == StorageBinSideMode.DISABLED) return null;
        return new SidedHandler(worldSide, false);
    }

    /** Access-verified handler for ReMatter Item Pipes (already checked against PipeNetwork.AccessContext). */
    public @Nullable ResourceHandler<ItemResource> pipeItemBridge(Direction worldSide) {
        if (!networkLive() || !automationAllowed) return null;
        if (worldSideMode(worldSide) == StorageBinSideMode.DISABLED) return null;
        return new SidedHandler(worldSide, true);
    }

    private final class SidedHandler implements ResourceHandler<ItemResource> {
        private final Direction worldSide;
        private final boolean bypassPublicCheck;

        SidedHandler(Direction worldSide, boolean bypassPublicCheck) {
            this.worldSide = worldSide;
            this.bypassPublicCheck = bypassPublicCheck;
        }

        private boolean live() {
            return networkLive() && automationAllowed
                    && (bypassPublicCheck || securityMode == SecurityMode.PUBLIC);
        }

        @Override public int size() { return 1; }
        @Override public ItemResource getResource(int index) { return index == 0 && live() ? stored : ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int index) { return index == 0 && live() ? count : 0L; }

        @Override public long getCapacityAsLong(int index, ItemResource resource) {
            if (index != 0 || !live()) return 0L;
            if (!resource.isEmpty() && !isValid(index, resource)) return 0L;
            return capacity();
        }

        @Override public boolean isValid(int index, ItemResource resource) {
            return index == 0 && live() && worldSideMode(worldSide).allowsInsert() && acceptsItem(resource);
        }

        @Override public int insert(int index, ItemResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || !live()) return 0;
            if (!worldSideMode(worldSide).allowsInsert() || !redstoneAllows()) return 0;
            return insertInternal(resource, amount, tx);
        }

        @Override public int extract(int index, ItemResource resource, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
            if (index != 0 || amount <= 0 || !live()) return 0;
            if (!worldSideMode(worldSide).allowsExtract() || !redstoneAllows()) return 0;
            return extractInternal(resource, amount, tx);
        }
    }

    public void serverTick() {
        if (!(level instanceof ServerLevel server) || !networkLive()) return;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;
        if (comparatorDirty) updateComparator();
        if (count <= 0 || stored.isEmpty() || !automationAllowed || !redstoneAllows() || pushing) return;

        int batch = tier().ejectBatchSize();
        pushing = true;
        try {
            for (var localSide : MachinePortMode.Side.values()) {
                if (count <= 0 || stored.isEmpty() || !networkLive() || !automationAllowed || !redstoneAllows()) break;
                if (!sideMode(localSide).isAutoEject()) continue;
                BlockState liveState = getBlockState();
                Direction front = liveState.hasProperty(StorageBinBlock.FACING)
                        ? liveState.getValue(StorageBinBlock.FACING) : Direction.NORTH;
                Direction worldDir = localSide.world(front);
                UUID snapOwner = owner;
                SecurityMode snapMode = securityMode;
                var ctx = new PipeNetwork.AccessContext(snapOwner, snapMode);
                ItemResource res = stored;
                int want = Math.min(batch, count);
                PipeNetwork.pushItemAutoEject(server, worldPosition, worldDir, ctx,
                        directExtractSource, 0, res, want, null, () -> {
                            if (!networkLive() || !automationAllowed || !redstoneAllows()) return false;
                            if (!Objects.equals(owner, snapOwner) || securityMode != snapMode) return false;
                            return worldSideMode(worldDir).isAutoEject();
                        });
            }
        } finally {
            pushing = false;
        }
    }

    public boolean hasPortableState() {
        return locked() || count > 0 || !stored.isEmpty() || lockedFilter || voidOverflow
                || sideModes != StorageBinSideMode.defaultPacked()
                || redstoneMode != RedstoneMode.IGNORED || !automationAllowed;
    }

    public boolean canDropLosslessly(HolderLookup.Provider registries) {
        if (!hasPortableState()) return true;
        return nbtByteSize(savePortableData(registries)) <= MAX_PORTABLE_NBT_BYTES;
    }

    public void afterRotation(ServerLevel server) {
        syncVisuals();
        server.invalidateCapabilities(worldPosition);
        TransportPipeBlock.refreshAround(server, worldPosition);
    }

    public CompoundTag savePortableData(HolderLookup.Provider registries) {
        CompoundTag data = saveCustomOnly(registries);
        if (locked()) return data;
        data.remove("owner");
        data.remove("security");
        return data;
    }

    public static boolean validatePortableTag(CompoundTag raw, StorageBinTier sourceTier, int targetCapacity,
                                              HolderLookup.@Nullable Provider registries) {
        return StorageBinItemData.validatePortableTag(raw, sourceTier, targetCapacity, registries);
    }

    public int comparatorSignal() {
        if (locked() || securityMode != SecurityMode.PUBLIC) return 0;
        return MachineComparators.scale(count, capacity());
    }

    @Override public void setRemoved() {
        super.setRemoved();
    }

    @Override public void setChanged() {
        if (level instanceof ServerLevel) {
            markChunkDirtyOnly();
            updateComparator();
        } else if (level != null) {
            super.setChanged();
        }
    }

    private void markChunkDirtyOnly() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
        } else if (level != null) {
            super.setChanged();
        }
    }

    private void updateComparator() {
        if (!(level instanceof ServerLevel server) || isRemoved()) return;
        int signal = comparatorSignal();
        if (signal == lastComparatorSignal && !comparatorDirty) return;
        if (!FluidPumpBlockEntity.isUpdateRegionLoaded(server, worldPosition)) {
            comparatorDirty = true;
            return;
        }
        comparatorDirty = false;
        lastComparatorSignal = signal;
        server.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
    }

    private void syncVisuals() {
        if (level instanceof ServerLevel server && !isRemoved()) {
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("side_modes", sideModes);
        boolean hidden = locked() || securityMode != SecurityMode.PUBLIC;
        tag.putBoolean("hidden", hidden);
        if (!hidden) {
            tag.putInt("count", count);
            tag.putBoolean("locked_filter", lockedFilter);
            tag.putBoolean("void_overflow", voidOverflow);
            if (!stored.isEmpty()) {
                var ops = registries.createSerializationContext(NbtOps.INSTANCE);
                ItemResource.CODEC.encodeStart(ops, stored).result().ifPresent(t -> tag.put("item", t));
            }
        }
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int prevSides = sideModes;
        int rawSides = input.getIntOr("side_modes", prevSides);
        sideModes = StorageBinSideMode.validPacked(rawSides) ? rawSides : StorageBinSideMode.defaultPacked();
        if (sideModes != prevSides && level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
        }
        clientPrivateHidden = input.getBooleanOr("hidden", false);
        if (clientPrivateHidden) {
            stored = ItemResource.EMPTY;
            count = 0;
            lockedFilter = false;
            voidOverflow = false;
            return;
        }
        count = Math.clamp(input.getIntOr("count", 0), 0, capacity());
        lockedFilter = input.getBooleanOr("locked_filter", false);
        voidOverflow = input.getBooleanOr("void_overflow", false);
        stored = input.read("item", ItemResource.CODEC).orElse(ItemResource.EMPTY);
        if (stored.isEmpty()) {
            count = 0;
            lockedFilter = false;
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    @Override public net.neoforged.neoforge.model.data.ModelData getModelData() {
        return net.neoforged.neoforge.model.data.ModelData.of(PortSides.PLATES, PortSides.packAppearances(side -> {
            if (side == MachinePortMode.Side.FRONT) return PortAppearance.DISABLED;
            return switch (sideMode(side)) {
                case INPUT_OUTPUT -> PortAppearance.AUTOMATIC;
                case INPUT -> PortAppearance.ITEM_INPUT;
                case OUTPUT, AUTO_EJECT -> PortAppearance.ITEM_OUTPUT;
                case DISABLED -> PortAppearance.DISABLED;
            };
        }));
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (unsupportedData != null) {
            output.store(unsupportedData.copy());
            return;
        }
        output.putInt("schema", SCHEMA);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (!stored.isEmpty()) {
            output.store("item", ItemResource.CODEC, stored);
        }
        if (count > 0) output.putInt("count", count);
        if (lockedFilter && !stored.isEmpty()) output.putBoolean("locked_filter", true);
        if (voidOverflow) output.putBoolean("void_overflow", true);
        if (sideModes != StorageBinSideMode.defaultPacked()) output.putInt("side_modes", sideModes);
        if (redstoneMode != RedstoneMode.IGNORED) output.putString("redstone_mode", redstoneMode.getSerializedName());
        if (!automationAllowed) output.putBoolean("automation", false);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        stored = ItemResource.EMPTY;
        count = 0;
        lockedFilter = false;
        voidOverflow = false;
        sideModes = StorageBinSideMode.defaultPacked();
        redstoneMode = RedstoneMode.IGNORED;
        automationAllowed = true;

        var raw = BlockEntityRawData.read(input).tag();
        if (raw.isEmpty()) {
            unsupportedData = null;
            return;
        }

        unsupportedData = raw;
        if (!StorageBinItemData.hasSupportedSchema(raw)) {
            return;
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
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return;
        int loadedCount = 0;
        if (raw.contains("count")) {
            if (!(raw.get("count") instanceof IntTag)) return;
            loadedCount = raw.getIntOr("count", -1);
            if (loadedCount < 0 || loadedCount > capacity()) return;
        }
        ItemResource loadedItem = ItemResource.EMPTY;
        if (raw.contains("item")) {
            if (!(raw.get("item") instanceof CompoundTag itemTag) || nbtByteSize(itemTag) > MAX_ITEM_TAG_BYTES) return;
            loadedItem = input.read("item", ItemResource.CODEC).orElse(null);
            if (loadedItem == null || loadedItem.isEmpty() || !isAllowedItem(loadedItem)) return;
        } else if (loadedCount > 0) {
            return;
        }
        boolean loadedLock = false;
        if (raw.contains("locked_filter")) {
            if (!(raw.get("locked_filter") instanceof ByteTag)) return;
            loadedLock = raw.getBooleanOr("locked_filter", false);
        }
        boolean loadedVoid = false;
        if (raw.contains("void_overflow")) {
            if (!(raw.get("void_overflow") instanceof ByteTag)) return;
            loadedVoid = raw.getBooleanOr("void_overflow", false);
        }
        int loadedSides = StorageBinSideMode.defaultPacked();
        if (raw.contains("side_modes")) {
            if (!(raw.get("side_modes") instanceof IntTag)) return;
            loadedSides = raw.getIntOr("side_modes", -1);
            if (!StorageBinSideMode.validPacked(loadedSides)) return;
        }
        RedstoneMode loadedRs = RedstoneMode.IGNORED;
        if (raw.contains("redstone_mode")) {
            if (!(raw.get("redstone_mode") instanceof StringTag s) || !RedstoneMode.validSimpleName(s.value())) return;
            loadedRs = RedstoneMode.loadSimple(s.value());
        }
        boolean loadedAuto = true;
        if (raw.contains("automation")) {
            if (!(raw.get("automation") instanceof ByteTag)) return;
            loadedAuto = raw.getBooleanOr("automation", true);
        }

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        stored = loadedItem;
        count = loadedCount;
        lockedFilter = loadedLock && !loadedItem.isEmpty();
        voidOverflow = loadedVoid;
        sideModes = loadedSides;
        redstoneMode = loadedRs;
        automationAllowed = loadedAuto;
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeVarInt(tier().ordinal());
        buf.writeBoolean(locked());
        buf.writeVarInt(count);
        buf.writeBoolean(lockedFilter);
        buf.writeBoolean(voidOverflow);
        buf.writeVarInt(sideModes);
        buf.writeVarInt(redstoneMode.ordinal());
        buf.writeBoolean(automationAllowed);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
        ItemStack preview = stored.isEmpty() ? ItemStack.EMPTY : stored.toStack(1);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, preview);
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, "block.rematter." + tier().id());
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new StorageBinMenu(id, inventory, this) : null;
    }
}
