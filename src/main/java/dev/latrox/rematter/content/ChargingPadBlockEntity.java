package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.WorldlyContainer;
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
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * 1x1 low-profile solid-state Charging Pad (quiet solid-state device per docs/sound-design.md).
 * Wirelessly charges FE items across inventory, armor, and offhand of authorized players genuinely standing
 * on its 4px deck, plus provides 4 dedicated GUI/automated charging slots (bottom-port only).
 * Implements WorldlyContainer with strict PUBLIC/port/automation hopper enforcement, transactional setItem
 * without simulation side effects, side-bound live-checking capability wrappers, and unknown-schema locking.
 */
public final class ChargingPadBlockEntity extends BlockEntity implements MenuProvider, WorldlyContainer {
    public static final int SCHEMA = 1;
    public static final int ENERGY_CAPACITY = 2_000_000;
    public static final int MAX_TRANSFER_PER_TICK = 32_000;
    public static final int SLOT_COUNT = 4;
    private static final int[] BOTTOM_SLOTS = {0, 1, 2, 3};
    private static final int[] NO_SLOTS = new int[0];

    public static final List<MachinePortMode> ALLOWED_PORT_MODES = PortSides.CHARGING_PAD_PORT_MODES;

    private static final int DEFAULT_PORT_MODES = PortSides.pack(
            side -> side == MachinePortMode.Side.BOTTOM ? MachinePortMode.AUTOMATIC : MachinePortMode.DISABLED);

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of(
            "schema", "owner", "security", "custom_name", "port_modes",
            "redstone_mode", "automation", "energy", "Items");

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
        return PortSides.sanitizeChargingPadPorts(raw);
    }

    /** True only when {@code stack} is a single allowed FE item that actually has room and accepts positive FE input. */
    public static boolean needsCharging(ItemStack stack) {
        if (stack.isEmpty() || stack.getCount() != 1 || !EnergyCubeBlockEntity.chargeable(stack)) return false;
        var handler = ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM);
        if (handler == null) return false;
        long cap = handler.getCapacityAsLong();
        if (cap <= 0L || handler.getAmountAsLong() >= cap) return false;
        var lc = Transaction.getLifecycle();
        if (lc == Transaction.Lifecycle.CLOSING || lc == Transaction.Lifecycle.ROOT_CLOSING) {
            return true;
        }
        try (var sim = Transaction.open(Transaction.getCurrentOpenedTransaction())) {
            return handler.insert(1, sim) > 0;
        }
    }

    private final SimpleEnergyHandler energy = new SimpleEnergyHandler(ENERGY_CAPACITY, MAX_TRANSFER_PER_TICK, MAX_TRANSFER_PER_TICK) {
        @Override protected void onEnergyChanged(int previous) {
            markChunkDirtyOnly();
            updateComparator();
        }
    };

    private final NonNullList<ItemStack> items = NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
    private final ResourceHandler<ItemResource> itemWrapper = VanillaContainerWrapper.of(this);
    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private int portModes = DEFAULT_PORT_MODES;
    private RedstoneMode redstoneMode = RedstoneMode.IGNORED;
    private boolean automationAllowed = true;
    private boolean chargingActive;
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;
    private boolean ticking;

    public ChargingPadBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.CHARGING_PAD_ENTITY.get(), pos, state);
    }

    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public int packedPortModes() { return portModes; }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public long energyStored() { return energy.getAmountAsLong(); }
    public boolean chargingActive() { return chargingActive; }

    private @Nullable BlockState installedState() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked()) return null;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(worldPosition) != this) return null;
        BlockState state = chunk.getBlockState(worldPosition);
        return state.getBlock() instanceof ChargingPadBlock ? state : null;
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
        Direction front = st.hasProperty(ChargingPadBlock.FACING)
                ? st.getValue(ChargingPadBlock.FACING) : Direction.NORTH;
        return portMode(MachinePortMode.Side.local(front, worldDir));
    }

    public boolean allowsPower(Direction side) {
        return side == Direction.DOWN && portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.POWER);
    }

    public @Nullable EnergyHandler energyHandler(@Nullable Direction side) {
        if (side != Direction.DOWN || !networkLive() || securityMode != SecurityMode.PUBLIC || !allowsPower(side)) return null;
        return new SidedEnergyInput(side, null, null);
    }

    public @Nullable EnergyHandler energyHandlerForCable(Direction side, @Nullable UUID cableOwner, SecurityMode cableMode) {
        if (side != Direction.DOWN || !networkLive() || !hasConsistentOwnership() || !allowsPower(side)) return null;
        if (!(level instanceof ServerLevel server)
                || !MachineAccess.canConnectCableToDevice(server, cableOwner, cableMode, owner, securityMode)) {
            return null;
        }
        return new SidedEnergyInput(side, cableOwner, cableMode);
    }

    public @Nullable ResourceHandler<ItemResource> itemHandler(@Nullable Direction side) {
        if (side != Direction.DOWN || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return null;
        MachinePortMode mode = portMode(MachinePortMode.Side.BOTTOM);
        if (!mode.allows(MachinePortMode.ITEM_INPUT) && !mode.allows(MachinePortMode.ITEM_OUTPUT)) return null;
        return new SidedItemHandler(side, null);
    }

    public boolean allowsPipeAccess(Direction worldSide, PipeNetwork.AccessContext ctx) {
        if (worldSide != Direction.DOWN || !networkLive() || !automationAllowed || !hasConsistentOwnership()) return false;
        MachinePortMode mode = portMode(MachinePortMode.Side.BOTTOM);
        if (!mode.allows(MachinePortMode.ITEM_INPUT) && !mode.allows(MachinePortMode.ITEM_OUTPUT)) return false;
        return level instanceof ServerLevel server && ctx.allowsEndpoint(server, owner, securityMode);
    }

    public @Nullable ResourceHandler<ItemResource> pipeItemBridge(Direction worldSide) {
        return pipeItemBridge(worldSide, new PipeNetwork.AccessContext(owner, securityMode));
    }

    public @Nullable ResourceHandler<ItemResource> pipeItemBridge(Direction worldSide, PipeNetwork.AccessContext ctx) {
        if (!allowsPipeAccess(worldSide, ctx)) return null;
        return new SidedItemHandler(worldSide, ctx);
    }

    private final class SidedEnergyInput implements EnergyHandler {
        private final Direction side;
        private final @Nullable UUID cableOwner;
        private final @Nullable SecurityMode cableMode;

        SidedEnergyInput(Direction side, @Nullable UUID cableOwner, @Nullable SecurityMode cableMode) {
            this.side = side;
            this.cableOwner = cableOwner;
            this.cableMode = cableMode;
        }

        private boolean live() {
            if (side != Direction.DOWN || installedState() == null || !hasConsistentOwnership()
                    || !portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.POWER)) {
                return false;
            }
            if (cableMode == null) {
                return securityMode == SecurityMode.PUBLIC;
            }
            return level instanceof ServerLevel server
                    && MachineAccess.canConnectCableToDevice(server, cableOwner, cableMode, owner, securityMode);
        }

        @Override public long getAmountAsLong() { return live() ? energy.getAmountAsLong() : 0L; }
        @Override public long getCapacityAsLong() { return live() ? ENERGY_CAPACITY : 0L; }
        @Override public int insert(int amount, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(amount);
            if (amount <= 0 || !live()) return 0;
            return energy.insert(amount, tx);
        }
        @Override public int extract(int amount, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(amount);
            return 0;
        }
    }

    private final class SidedItemHandler implements ResourceHandler<ItemResource> {
        private final Direction side;
        private final PipeNetwork.@Nullable AccessContext pipeCtx;
        SidedItemHandler(Direction side, PipeNetwork.@Nullable AccessContext pipeCtx) {
            this.side = side;
            this.pipeCtx = pipeCtx;
        }

        private boolean live() {
            if (side != Direction.DOWN || installedState() == null || !automationAllowed || !hasConsistentOwnership()) return false;
            MachinePortMode mode = portMode(MachinePortMode.Side.BOTTOM);
            if (!mode.allows(MachinePortMode.ITEM_INPUT) && !mode.allows(MachinePortMode.ITEM_OUTPUT)) return false;
            if (pipeCtx == null) return securityMode == SecurityMode.PUBLIC;
            return level instanceof ServerLevel server && pipeCtx.allowsEndpoint(server, owner, securityMode);
        }

        @Override public int size() { return SLOT_COUNT; }
        @Override public ItemResource getResource(int i) { return live() ? itemWrapper.getResource(i) : ItemResource.EMPTY; }
        @Override public long getAmountAsLong(int i) { return live() ? itemWrapper.getAmountAsLong(i) : 0L; }
        @Override public long getCapacityAsLong(int i, ItemResource r) { return live() && isValid(i, r) ? 1L : 0L; }
        @Override public boolean isValid(int i, ItemResource r) {
            return live() && i >= 0 && i < SLOT_COUNT && !r.isEmpty()
                    && portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.ITEM_INPUT)
                    && needsCharging(r.toStack(1));
        }

        @Override public int insert(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (!isValid(i, r) || amount <= 0) return 0;
            return itemWrapper.insert(i, r, Math.min(1, amount), tx);
        }

        @Override public int extract(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (!live() || i < 0 || i >= SLOT_COUNT || amount <= 0) return 0;
            if (!portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.ITEM_OUTPUT)) return 0;
            // Only automate-extract fully charged items so partially charged gear stays until full.
            if (!EnergyCubeBlockEntity.fullyChargedStack(items.get(i))) return 0;
            return itemWrapper.extract(i, r, amount, tx);
        }
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        markChunkDirtyOnly();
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

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (next != SecurityMode.PUBLIC && owner == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        markChunkDirtyOnly();
        updateComparator();
        if (level instanceof ServerLevel server) {
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
            MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    public boolean stepPortMode(MachinePortMode.Side side, boolean forward) {
        if (!networkLive() || side != MachinePortMode.Side.BOTTOM) return false;
        MachinePortMode cur = portMode(side);
        int idx = ALLOWED_PORT_MODES.indexOf(cur);
        if (idx < 0) idx = 0;
        return setPortMode(side, ALLOWED_PORT_MODES.get(Math.floorMod(idx + (forward ? 1 : -1), ALLOWED_PORT_MODES.size())));
    }

    public boolean setPortMode(MachinePortMode.Side side, MachinePortMode next) {
        if (!networkLive() || side != MachinePortMode.Side.BOTTOM || next == null) return false;
        if (!ALLOWED_PORT_MODES.contains(next)) return false;
        int packed = PortSides.with(portModes, side, next);
        if (packed == portModes) return false;
        portModes = packed;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
        return true;
    }

    public boolean setAllPortModes(int raw) {
        if (!networkLive() || !PortSides.validPackedChargingPadPorts(raw)) return false;
        if (raw == portModes) return false;
        portModes = raw;
        markChunkDirtyOnly();
        if (level instanceof ServerLevel server) {
            BlockState st = installedState();
            if (st != null) server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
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

    private boolean redstoneAllows(ServerLevel server) {
        if (redstoneMode == RedstoneMode.IGNORED) return true;
        if (!PipeValveBlockEntity.isRedstoneRegionLoaded(server, worldPosition)) return false;
        return redstoneMode.permits(server.hasNeighborSignal(worldPosition), false);
    }

    /** True only when {@code p} is grounded directly on top of this 4px pad deck. */
    private boolean isStandingOnPad(ServerPlayer p) {
        if (p.isSpectator() || !p.isAlive() || !p.onGround()) return false;
        double deckY = worldPosition.getY() + 0.25;
        if (Math.abs(p.getY() - deckY) > 0.125) return false;
        double px = p.getX();
        double pz = p.getZ();
        return px >= worldPosition.getX() && px <= worldPosition.getX() + 1.0
                && pz >= worldPosition.getZ() && pz <= worldPosition.getZ() + 1.0;
    }

    /**
     * Narrow internal-only transactional ItemResource handler for charging the 4 dedicated slots in place.
     * Unlike external inputs (which reject already-full items via {@link #needsCharging}), this permits replacing
     * an in-progress chargeable item with its newly 100%-charged version so the final charge tick never rolls back.
     */
    private final ResourceHandler<ItemResource> internalChargeHandler = new ResourceHandler<>() {
        private final net.neoforged.neoforge.transfer.transaction.SnapshotJournal<ItemStack[]> journal =
                new net.neoforged.neoforge.transfer.transaction.SnapshotJournal<>() {
                    @Override protected ItemStack[] createSnapshot() {
                        ItemStack[] snap = new ItemStack[SLOT_COUNT];
                        for (int i = 0; i < SLOT_COUNT; i++) snap[i] = items.get(i).copy();
                        return snap;
                    }
                    @Override protected void revertToSnapshot(ItemStack[] snap) {
                        for (int i = 0; i < SLOT_COUNT; i++) items.set(i, snap[i]);
                    }
                    @Override protected void onRootCommit(ItemStack[] original) {
                        markChunkDirtyOnly();
                        updateComparator();
                    }
                };

        @Override public int size() { return SLOT_COUNT; }
        @Override public ItemResource getResource(int i) {
            return i >= 0 && i < SLOT_COUNT && !items.get(i).isEmpty() ? ItemResource.of(items.get(i)) : ItemResource.EMPTY;
        }
        @Override public long getAmountAsLong(int i) { return i >= 0 && i < SLOT_COUNT ? items.get(i).getCount() : 0L; }
        @Override public long getCapacityAsLong(int i, ItemResource r) { return isValid(i, r) ? 1L : 0L; }
        @Override public boolean isValid(int i, ItemResource r) {
            return !locked() && i >= 0 && i < SLOT_COUNT && !r.isEmpty()
                    && EnergyCubeBlockEntity.chargeable(r.toStack(1));
        }
        @Override public int insert(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (!isValid(i, r) || amount <= 0 || !items.get(i).isEmpty()) return 0;
            journal.updateSnapshots(tx);
            items.set(i, r.toStack(1));
            return 1;
        }
        @Override public int extract(int i, ItemResource r, int amount, TransactionContext tx) {
            TransferPreconditions.checkNonEmptyNonNegative(r, amount);
            if (locked() || i < 0 || i >= SLOT_COUNT || amount <= 0) return 0;
            ItemStack cur = items.get(i);
            if (cur.isEmpty() || !ItemResource.of(cur).equals(r)) return 0;
            journal.updateSnapshots(tx);
            items.set(i, ItemStack.EMPTY);
            return 1;
        }
    };

    public void serverTick() {
        if (ticking) return;
        if (!(level instanceof ServerLevel server) || installedState() == null) return;
        if (Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;
        ticking = true;
        try {
            if (comparatorDirty) updateComparator();

            boolean movedAny = false;
            if (hasConsistentOwnership() && energy.getAmountAsLong() > 0L && redstoneAllows(server)) {
                int budget = (int) Math.min(MAX_TRANSFER_PER_TICK, energy.getAmountAsLong());

                // 1. Charge the 4 dedicated pad slots first (using internalChargeHandler so the final tick to 100% succeeds!).
                for (int i = 0; i < SLOT_COUNT && budget > 0 && installedState() != null; i++) {
                    ItemStack st = items.get(i);
                    if (!needsCharging(st)) continue;
                    var sink = ItemAccess.forHandlerIndexStrict(internalChargeHandler, i).getCapability(Capabilities.Energy.ITEM);
                    if (sink == null) continue;
                    if (installedState() == null) return;
                    try (var tx = Transaction.openRoot()) {
                        int moved = EnergyHandlerUtil.move(energy, sink, budget, tx);
                        if (moved > 0) {
                            tx.commit();
                            budget -= moved;
                            movedAny = true;
                        }
                    }
                }

                // 2. Wirelessly charge authorized players genuinely standing on the 4px pad deck (inventory + armor + offhand).
                if (budget > 0 && installedState() != null) {
                    AABB zone = new AABB(
                            worldPosition.getX(), worldPosition.getY() + 0.125, worldPosition.getZ(),
                            worldPosition.getX() + 1.0, worldPosition.getY() + 0.50, worldPosition.getZ() + 1.0);
                    List<ServerPlayer> players = server.getEntitiesOfClass(ServerPlayer.class, zone,
                            p -> isStandingOnPad(p) && canAccess(p));
                    for (ServerPlayer sp : players) {
                        if (budget <= 0 || installedState() == null) break;
                        var invWrapper = VanillaContainerWrapper.of(sp.getInventory());
                        int invSize = invWrapper.size();
                        for (int slot = 0; slot < invSize && budget > 0 && installedState() != null; slot++) {
                            // Re-verify standing & authorization after any external item capability callbacks.
                            if (!isStandingOnPad(sp) || !canAccess(sp)) break;
                            ItemStack st = sp.getInventory().getItem(slot);
                            if (!needsCharging(st)) continue;
                            var sink = ItemAccess.forHandlerIndexStrict(invWrapper, slot).getCapability(Capabilities.Energy.ITEM);
                            if (sink == null) continue;
                            if (installedState() == null || !isStandingOnPad(sp) || !canAccess(sp)) break;
                            try (var tx = Transaction.openRoot()) {
                                int moved = EnergyHandlerUtil.move(energy, sink, budget, tx);
                                if (moved > 0) {
                                    tx.commit();
                                    budget -= moved;
                                    movedAny = true;
                                }
                            }
                        }
                    }
                }
            }

            BlockState state = installedState();
            if (state == null) return;
            chargingActive = movedAny;
            if (state.hasProperty(ChargingPadBlock.ACTIVE) && state.getValue(ChargingPadBlock.ACTIVE) != movedAny) {
                server.setBlock(worldPosition, state.setValue(ChargingPadBlock.ACTIVE, movedAny), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        } finally {
            ticking = false;
        }
    }

    public int comparatorSignal() {
        if (locked() || securityMode != SecurityMode.PUBLIC) return 0;
        return MachineComparators.scale(energy.getAmountAsLong(), ENERGY_CAPACITY);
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
        BlockState st = installedState();
        if (st != null) {
            server.updateNeighbourForOutputSignal(worldPosition, st.getBlock());
        }
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!locked()) {
            super.preRemoveSideEffects(pos, state);
        }
    }

    // --- WorldlyContainer (4 charging slots; hoppers strictly gated to BOTTOM + PUBLIC + automation + port mode) ---
    @Override public int[] getSlotsForFace(Direction side) {
        if (side != Direction.DOWN || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) {
            return NO_SLOTS;
        }
        MachinePortMode mode = portMode(MachinePortMode.Side.BOTTOM);
        if (!mode.allows(MachinePortMode.ITEM_INPUT) && !mode.allows(MachinePortMode.ITEM_OUTPUT)) return NO_SLOTS;
        return BOTTOM_SLOTS;
    }

    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) {
        if (side != Direction.DOWN || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return false;
        if (!portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.ITEM_INPUT)) return false;
        return canPlaceItem(slot, stack);
    }

    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) {
        if (side != Direction.DOWN || !networkLive() || !automationAllowed || securityMode != SecurityMode.PUBLIC) return false;
        if (!portMode(MachinePortMode.Side.BOTTOM).allows(MachinePortMode.ITEM_OUTPUT)) return false;
        return slot >= 0 && slot < SLOT_COUNT && EnergyCubeBlockEntity.fullyChargedStack(items.get(slot));
    }

    @Override public int getContainerSize() { return SLOT_COUNT; }
    @Override public boolean isEmpty() { return items.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return slot >= 0 && slot < SLOT_COUNT ? items.get(slot) : ItemStack.EMPTY; }
    @Override public ItemStack removeItem(int slot, int amount) {
        if (locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return ItemStack.EMPTY;
        var r = ContainerHelper.removeItem(items, slot, amount);
        if (!r.isEmpty()) markChunkDirtyOnly();
        return r;
    }
    @Override public ItemStack removeItemNoUpdate(int slot) {
        return locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE
                ? ItemStack.EMPTY : ContainerHelper.takeItem(items, slot);
    }
    @Override public void setItem(int slot, ItemStack stack) {
        if (locked() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return;
        if (slot < 0 || slot >= SLOT_COUNT) return;
        if (!stack.isEmpty() && !canPlaceItem(slot, stack)) return;
        items.set(slot, stack);
        if (stack.getCount() > 1) stack.setCount(1);
        markChunkDirtyOnly();
    }
    @Override public void setItem(int slot, ItemStack stack, boolean insideTransaction) {
        if (insideTransaction && !locked() && slot >= 0 && slot < SLOT_COUNT) {
            items.set(slot, stack);
        } else {
            setItem(slot, stack);
        }
    }
    @Override public int getMaxStackSize() { return 1; }
    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return !locked() && slot >= 0 && slot < SLOT_COUNT && needsCharging(stack);
    }
    @Override public void clearContent() {
        if (!locked() && Transaction.getLifecycle() == Transaction.Lifecycle.NONE) {
            items.clear();
            markChunkDirtyOnly();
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
        output.putInt("energy", (int) Math.clamp(energy.getAmountAsLong(), 0L, ENERGY_CAPACITY));
        ContainerHelper.saveAllItems(output, items);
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
        energy.set(0);
        items.clear();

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
            if (!PortSides.validPackedChargingPadPorts(loadedPorts)) return;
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
        int loadedEnergy = 0;
        if (raw.contains("energy")) {
            if (!(raw.get("energy") instanceof IntTag)) return;
            loadedEnergy = raw.getIntOr("energy", -1);
            if (loadedEnergy < 0 || loadedEnergy > ENERGY_CAPACITY) return;
        }
        if (raw.contains("custom_name") && !(raw.get("custom_name") instanceof StringTag)) return;

        // Strictly validate every charging slot entry BEFORE clearing unsupportedData (allows already-full chargeable items).
        NonNullList<ItemStack> loadedItems = FluidPumpBlockEntity.parseStrictContainerItems(
                raw, input.lookup(), SLOT_COUNT, 1, (slot, stack) -> EnergyCubeBlockEntity.chargeable(stack));
        if (loadedItems == null) return;

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = loadedSec;
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        portModes = loadedPorts;
        redstoneMode = loadedRs;
        automationAllowed = loadedAuto;
        energy.set(loadedEnergy);
        for (int i = 0; i < SLOT_COUNT; i++) items.set(i, loadedItems.get(i));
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
        buf.writeVarInt((int) energy.getAmountAsLong());
        buf.writeBoolean(chargingActive);
        buf.writeVarInt(portModes);
        buf.writeVarInt(redstoneMode.ordinal());
        buf.writeBoolean(automationAllowed);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
    }

    @Override public Component getDisplayName() { return CustomNames.displayName(customName, "block.rematter.charging_pad"); }
    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return !locked() && canAccess(player) ? new ChargingPadMenu(id, inventory, this) : null;
    }
}
