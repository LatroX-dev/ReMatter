package dev.latrox.rematter.energy;

import dev.latrox.rematter.content.*;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.*;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.*;
import net.neoforged.neoforge.transfer.item.*;
import net.neoforged.neoforge.transfer.transaction.*;
import org.jspecify.annotations.Nullable;

/** A server-owned FE buffer with cross-mod Charge and Discharge item bays. */
public final class EnergyCubeBlockEntity extends BlockEntity implements WorldlyContainer, MenuProvider {
    private boolean ticking;
    private int bidirectionalPushDepth;
    private final EnergyCubeTier tier;
    private final NonNullList<ItemStack> items;
    private final ResourceHandler<ItemResource> itemHandler;
    private final LongEnergyBuffer energy;
    private final EnergyCubeBudget inputBudget, outputBudget;

    /** Rollback-safe 64-bit FE store so multi-giga-FE cubes never overflow signed 32-bit int. */
    private final class LongEnergyBuffer extends SnapshotJournal<Long> {
        private final long capacity;
        private long amount;
        private LongEnergyBuffer(long capacity) { this.capacity = capacity; }
        long getAmountAsLong() { return amount; }
        void set(long value) { amount = Math.clamp(value, 0L, capacity); }
        int insert(int requested, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(requested);
            int added = (int) Math.min((long) requested, capacity - amount);
            if (added > 0) { updateSnapshots(tx); amount += added; }
            return added;
        }
        int extract(int requested, TransactionContext tx) {
            TransferPreconditions.checkNonNegative(requested);
            int taken = (int) Math.min((long) requested, amount);
            if (taken > 0) { updateSnapshots(tx); amount -= taken; }
            return taken;
        }
        @Override protected Long createSnapshot() { return amount; }
        @Override protected void revertToSnapshot(Long snapshot) { amount = snapshot; }
        @Override protected void onRootCommit(Long originalState) {
            if (amount != originalState) { setChanged(); publishCharge(); }
        }
    }
    private final EnergyCubeFlow flow = new EnergyCubeFlow();
    private final long[] lastDirectInputTick = {-1, -1, -1, -1, -1, -1};
    private final DirectInputJournal[] directInputJournals = new DirectInputJournal[Direction.values().length];
    private @Nullable UUID owner;
    private @Nullable CompoundTag unsupportedData;
    private int lastComparatorSignal = -1;
    private String customName = "";
    private RedstoneMode redstoneMode = RedstoneMode.IGNORED;
    private boolean automationAllowed = true;
    // FRONT is ordinal zero. Every other face starts as an input.
    private int sideModes = EnergyCubeSideMode.OUTPUT.ordinal();

    private final class DirectInputJournal extends SnapshotJournal<Long> {
        private final int sideIndex;
        private long pending = -1;
        private DirectInputJournal(int sideIndex) { this.sideIndex = sideIndex; }
        private void mark(long tick, TransactionContext tx) { updateSnapshots(tx); pending = tick; }
        @Override protected Long createSnapshot() { return pending; }
        @Override protected void revertToSnapshot(Long snapshot) { pending = snapshot; }
        @Override protected void onRootCommit(Long originalState) {
            if (pending >= 0) { lastDirectInputTick[sideIndex] = pending; pending = -1; }
        }
    }

    public EnergyCubeBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.ENERGY_CUBE_ENTITY.get(), pos, state);
        tier = ((EnergyCubeBlock) state.getBlock()).tier();
        items = NonNullList.withSize(tier.totalSlots(), ItemStack.EMPTY);
        inputBudget = new EnergyCubeBudget(tier.transferRate());
        outputBudget = new EnergyCubeBudget(tier.transferRate());
        for (var dir : Direction.values()) directInputJournals[dir.ordinal()] = new DirectInputJournal(dir.ordinal());
        energy = new LongEnergyBuffer(tier.capacity());
        // The native stack handler copies its constructor list. A Container wrapper keeps one authoritative
        // inventory and journals component changes together with charging, discharging, pickup and automation.
        itemHandler = VanillaContainerWrapper.of(this);
    }

    public EnergyCubeTier tier() { return tier; }
    public long energy() { return energy.getAmountAsLong(); }
    public boolean locked() { return unsupportedData != null; }
    public @Nullable UUID owner() { return owner; }
    public String customName() { return customName; }
    public void setCustomName(String next) {
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        setChanged();
    }
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    public SecurityMode securityMode() { return securityMode; }
    public boolean canManageSecurity(Player player) { return MachineAccess.canManage(owner, player); }
    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!live() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        setChanged();
        touchTopology();
        if (level instanceof ServerLevel server) {
            dev.latrox.rematter.content.MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, worldPosition);
        }
        return true;
    }
    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }
    public RedstoneMode redstoneMode() { return redstoneMode; }
    public boolean automationAllowed() { return automationAllowed; }
    public boolean redstoneAllows() {
        if (redstoneMode == RedstoneMode.IGNORED || level == null) return true;
        boolean powered = level.hasNeighborSignal(worldPosition);
        return redstoneMode == RedstoneMode.HIGH ? powered : !powered;
    }
    public boolean redstonePaused() { return !redstoneAllows(); }
    public boolean cycleRedstoneMode(Player player, boolean forward) {
        if (!live() || player.isSpectator() || !canAccess(player) || !Container.stillValidBlockEntity(this, player)) return false;
        RedstoneMode next = redstoneMode.stepSimple(forward);
        if (redstoneMode == next) return true;
        redstoneMode = next;
        setChanged();
        return true;
    }
    public boolean toggleAutomation(Player player) {
        if (!live() || player.isSpectator() || !canAccess(player) || !Container.stillValidBlockEntity(this, player)) return false;
        automationAllowed = !automationAllowed;
        setChanged();
        touchTopology();
        return true;
    }
    public int packedSideModes() { return sideModes; }
    public EnergyCubeSideMode sideMode(MachinePortMode.Side side) { return EnergyCubeSideMode.values()[(sideModes >>> (side.ordinal() * 2)) & 3]; }
    public EnergyCubeSideMode sideMode(Direction side) { return sideMode(local(side)); }

    public boolean isChargeSlot(int slot) { return slot >= 0 && slot < tier.chargingSlots(); }
    public boolean isDischargeSlot(int slot) { return slot >= tier.chargingSlots() && slot < tier.totalSlots(); }

    private MachinePortMode.Side local(Direction side) {
        var front = getBlockState().getValue(EnergyCubeBlock.FACING);
        for (var candidate : MachinePortMode.Side.values()) if (candidate.world(front) == side) return candidate;
        throw new IllegalArgumentException("Unknown cube face");
    }

    private @Nullable BlockState installedCubeState() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return null;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        if (chunk == null || chunk.getBlockEntity(worldPosition) != this) return null;
        BlockState state = chunk.getBlockState(worldPosition);
        return state.getBlock() instanceof EnergyCubeBlock ? state : null;
    }

    private boolean installed() {
        return installedCubeState() != null;
    }

    private boolean live() { return installed() && !locked() && owner != null; }

    public boolean canRemove(Player player) {
        return canAccess(player);
    }

    public boolean canAccess(Player player) {
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public void placedBy(@Nullable LivingEntity placer) {
        placedBy(placer, ItemStack.EMPTY);
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (securityMode == SecurityMode.PUBLIC && !locked()) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty() && !locked()) {
            customName = fromItem;
            setChanged();
        }
        assignOwner(placer instanceof Player player ? player.getUUID() : null);
        publishCharge();
    }

    public boolean interact(Player player) {
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) assignOwner(player.getUUID());
        return canAccess(player);
    }

    private void assignOwner(@Nullable UUID next) {
        if (Objects.equals(owner, next)) return;
        owner = next;
        setChanged();
        touchTopology();
    }

    public boolean cycleSide(Player player, MachinePortMode.Side side) { return cycleSide(player, side, true); }

    public boolean cycleSide(Player player, MachinePortMode.Side side, boolean forward) {
        if (!live() || player.isSpectator() || !canAccess(player) || !Container.stillValidBlockEntity(this, player) || !PortSides.energyCube(side)) return false;
        var next = forward ? sideMode(side).next() : sideMode(side).previous();
        int shift = side.ordinal() * 2;
        sideModes = (sideModes & ~(3 << shift)) | next.ordinal() << shift;
        setChanged();
        touchTopology();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
        return true;
    }

    public boolean applyCopiedSides(Player player, int packed) {
        if (!live() || player.isSpectator() || !canAccess(player) || !Container.stillValidBlockEntity(this, player) || !EnergyCubeData.validModes(packed)) return false;
        if (sideModes == packed) return true;
        sideModes = packed;
        setChanged();
        touchTopology();
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
        return true;
    }

    public void afterRotation(ServerLevel server) {
        setChanged();
        touchTopology();
        server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt("side_modes", sideModes);
        return tag;
    }

    @Override public net.minecraft.network.protocol.Packet<net.minecraft.network.protocol.game.ClientGamePacketListener> getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int shown = sideModes;
        sideModes = input.getIntOr("side_modes", shown);
        if (sideModes != shown && level != null && level.isClientSide()) {
            requestModelDataUpdate();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), net.minecraft.world.level.block.Block.UPDATE_IMMEDIATE);
        }
    }

    @Override public void onDataPacket(net.minecraft.network.Connection connection, ValueInput input) { handleUpdateTag(input); }

    /** Direction selects only the seat's appearance; the server's side modes still authorize every transfer. */
    @Override public net.neoforged.neoforge.model.data.ModelData getModelData() {
        return net.neoforged.neoforge.model.data.ModelData.of(PortSides.PLATES, PortSides.packAppearances(side -> switch (sideMode(side)) {
            case INPUT -> PortAppearance.ENERGY_INPUT;
            case OUTPUT -> PortAppearance.ENERGY_OUTPUT;
            case INPUT_OUTPUT -> PortAppearance.ENERGY_INPUT_OUTPUT;
            case DISABLED -> PortAppearance.DISABLED;
        }));
    }

    private void touchTopology() {
        if (level instanceof ServerLevel server) {
            ChunkRevisions.touchLoaded(server, worldPosition);
            server.invalidateCapabilities(worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
        }
    }

    private boolean isDirectNeighborPush(Direction side) {
        if (!(level instanceof ServerLevel server)) return false;
        return MatterCablePower.isDirectEnergyNeighbor(server, worldPosition.relative(side));
    }

    public @Nullable EnergyHandler sidedEnergy(@Nullable Direction side) {
        if (side == null || sideMode(side) == EnergyCubeSideMode.DISABLED || !(level instanceof ServerLevel)) return null;
        return new EnergyHandler() {
            public long getAmountAsLong() { return live() && sideMode(side) != EnergyCubeSideMode.DISABLED ? energy.getAmountAsLong() : 0; }
            public long getCapacityAsLong() { return live() && sideMode(side) != EnergyCubeSideMode.DISABLED ? tier.capacity() : 0; }
            public int insert(int amount, TransactionContext tx) {
                TransferPreconditions.checkNonNegative(amount);
                var mode = sideMode(side);
                if (!live() || !mode.allowsInput()) return 0;
                if (mode == EnergyCubeSideMode.INPUT_OUTPUT && bidirectionalPushDepth > 0) return 0;
                int moved = inputBudget.transfer(level.getGameTime(), amount, tx, n -> energy.insert(n, tx));
                if (moved > 0 && mode == EnergyCubeSideMode.INPUT_OUTPUT && isDirectNeighborPush(side))
                    directInputJournals[side.ordinal()].mark(level.getGameTime(), tx);
                return moved;
            }
            public int extract(int amount, TransactionContext tx) {
                TransferPreconditions.checkNonNegative(amount);
                return live() && redstoneAllows() && sideMode(side).allowsOutput() ? drain(amount, tx) : 0;
            }
        };
    }

    private int accept(int amount, TransactionContext tx) {
        return live() ? inputBudget.transfer(level.getGameTime(), amount, tx, n -> energy.insert(n, tx)) : 0;
    }

    private int drain(int amount, TransactionContext tx) {
        return live() ? outputBudget.transfer(level.getGameTime(), amount, tx, n -> energy.extract(n, tx)) : 0;
    }

    private final EnergyHandler dischargingSink = new EnergyHandler() {
        public long getAmountAsLong() { return energy(); }
        public long getCapacityAsLong() { return tier.capacity(); }
        public int insert(int amount, TransactionContext tx) { TransferPreconditions.checkNonNegative(amount); return accept(amount, tx); }
        public int extract(int amount, TransactionContext tx) { TransferPreconditions.checkNonNegative(amount); return 0; }
    };

    private final EnergyHandler chargingSource = new EnergyHandler() {
        public long getAmountAsLong() { return energy(); }
        public long getCapacityAsLong() { return tier.capacity(); }
        public int insert(int amount, TransactionContext tx) { TransferPreconditions.checkNonNegative(amount); return 0; }
        public int extract(int amount, TransactionContext tx) { TransferPreconditions.checkNonNegative(amount); return drain(amount, tx); }
    };

    /** Automation follows face roles: Charge slots fill depleted items; Discharge slots drain charged batteries. */
    public @Nullable ResourceHandler<ItemResource> sidedItems(@Nullable Direction side) {
        if (side == null || sideMode(side) == EnergyCubeSideMode.DISABLED || !(level instanceof ServerLevel)) return null;
        return new ResourceHandler<>() {
            private boolean available() { return live() && automationAllowed && sideMode(side) != EnergyCubeSideMode.DISABLED; }
            public int size() { return itemHandler.size(); }
            public ItemResource getResource(int index) { return available() ? itemHandler.getResource(index) : ItemResource.EMPTY; }
            public long getAmountAsLong(int index) { return available() ? itemHandler.getAmountAsLong(index) : 0; }
            public long getCapacityAsLong(int index, ItemResource resource) { return available() ? 1 : 0; }
            public boolean isValid(int index, ItemResource resource) {
                return accepts(index, resource, TransferState.containerCallbackParent());
            }
            private boolean accepts(int index, ItemResource resource, @Nullable TransactionContext parent) {
                if (!available() || !sideMode(side).allowsInput() || !itemHandler.isValid(index, resource)) return false;
                ItemStack candidate = resource.toStack();
                if (isDischargeSlot(index)) return canDischargeStack(candidate, parent);
                return sideMode(side) != EnergyCubeSideMode.INPUT_OUTPUT || !fullyChargedStack(candidate);
            }
            public int insert(int index, ItemResource resource, int amount, TransactionContext tx) {
                TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
                return accepts(index, resource, tx) ? itemHandler.insert(index, resource, amount, tx) : 0;
            }
            public int extract(int index, ItemResource resource, int amount, TransactionContext tx) {
                TransferPreconditions.checkNonEmptyNonNegative(resource, amount);
                if (!available() || !sideMode(side).allowsOutput()) return 0;
                boolean readyToLeave = isDischargeSlot(index) ? depletedForDischarge(index, tx) : fullyCharged(index);
                return readyToLeave ? itemHandler.extract(index, resource, amount, tx) : 0;
            }
        };
    }

    public static boolean chargeable(ItemStack stack) {
        return !stack.isEmpty()
                && EnergyCubeData.allowsNestedChargeItem(stack)
                && ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM) != null;
    }

    public static boolean dischargeable(ItemStack stack) {
        return chargeable(stack);
    }

    public static boolean fullyChargedStack(ItemStack stack) {
        if (stack.isEmpty()) return false;
        var handler = ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM);
        return handler != null && handler.getCapacityAsLong() > 0 && handler.getAmountAsLong() >= handler.getCapacityAsLong();
    }

    public static boolean canDischargeStack(ItemStack stack) {
        return canDischargeStack(stack, TransferState.containerCallbackParent());
    }

    private static boolean canDischargeStack(ItemStack stack, @Nullable TransactionContext parent) {
        if (stack.isEmpty()) return false;
        var handler = ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM);
        if (handler == null || handler.getAmountAsLong() <= 0) return false;
        if (parent == null && Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return false;
        try (var sim = Transaction.open(parent)) {
            return handler.extract(1, sim) > 0;
        }
    }

    private boolean fullyCharged(int index) {
        var handler = ItemAccess.forHandlerIndexStrict(itemHandler, index).getCapability(Capabilities.Energy.ITEM);
        return handler != null && handler.getCapacityAsLong() > 0 && handler.getAmountAsLong() >= handler.getCapacityAsLong();
    }

    private boolean depletedForDischarge(int index, @Nullable TransactionContext parent) {
        var handler = ItemAccess.forHandlerIndexStrict(itemHandler, index).getCapability(Capabilities.Energy.ITEM);
        if (handler == null || handler.getAmountAsLong() <= 0) return true;
        if (parent == null && Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return false;
        try (var sim = Transaction.open(parent)) {
            return handler.extract(1, sim) == 0;
        }
    }

    public static int[] allocateFairly(int totalAvailable, int[] capacities) {
        return EnergyCubeBudget.allocateFairly(totalAvailable, capacities);
    }

    public void serverTick() {
        if (ticking || !live() || TransferState.hasOpenTransaction()) return;
        ticking = true;
        try {
            long gameTime = level.getGameTime();

            if (redstoneAllows()) {
                // 1. Drain items in Discharge Slots into the Cube buffer using the shared input allowance.
                int dischargeCount = tier.dischargingSlots();
                int dischargeOffset = tier.chargingSlots();
                if (live() && redstoneAllows() && energy() < tier.capacity() && dischargeCount > 0) {
                    int start = Math.floorMod(gameTime, dischargeCount);
                    var pendingDischarge = new ArrayList<Integer>();
                    for (int i = 0; i < dischargeCount; i++) {
                        int slot = dischargeOffset + (start + i) % dischargeCount;
                        if (items.get(slot).isEmpty()) continue;
                        var source = ItemAccess.forHandlerIndexStrict(itemHandler, slot).getCapability(Capabilities.Energy.ITEM);
                        if (source != null && source.getAmountAsLong() > 0) pendingDischarge.add(slot);
                    }
                    for (int i = 0; i < pendingDischarge.size() && live() && redstoneAllows()
                            && energy() < tier.capacity() && inputBudget.remaining(gameTime) > 0; i++) {
                        var source = ItemAccess.forHandlerIndexStrict(itemHandler, pendingDischarge.get(i)).getCapability(Capabilities.Energy.ITEM);
                        int available = (int) Math.min(tier.capacity() - energy(), (long) inputBudget.remaining(gameTime));
                        int offer = Math.max(1, available / (pendingDischarge.size() - i));
                        if (source != null && available > 0) {
                            try (var tx = Transaction.openRoot()) {
                                if (EnergyHandlerUtil.move(source, dischargingSink, Math.min(available, offer), tx) > 0) tx.commit();
                            }
                        }
                    }
                }

                // 2. Charge items in Charge Slots FIRST with fair water-filling so internal charging always has strict priority over external push.
                int count = tier.chargingSlots(), start = Math.floorMod(gameTime, count);
                if (live() && redstoneAllows() && energy() > 0 && outputBudget.remaining(gameTime) > 0) {
                    var pending = new ArrayList<Integer>(count);
                    int totalAvailable = (int) Math.min(energy(), (long) outputBudget.remaining(gameTime));
                    for (int i = 0; i < count; i++) {
                        int slot = (start + i) % count;
                        if (items.get(slot).isEmpty()) continue;
                        var sink = ItemAccess.forHandlerIndexStrict(itemHandler, slot).getCapability(Capabilities.Energy.ITEM);
                        if (sink != null && sink.getAmountAsLong() < sink.getCapacityAsLong()) pending.add(slot);
                    }
                    if (!pending.isEmpty() && totalAvailable > 0) {
                        int[] capacities = new int[pending.size()];
                        ItemStack[] simStacks = new ItemStack[pending.size()];
                        for (int i = 0; i < pending.size() && live() && redstoneAllows(); i++) {
                            int slot = pending.get(i);
                            simStacks[i] = items.get(slot).copy();
                            var sink = ItemAccess.forHandlerIndexStrict(itemHandler, slot).getCapability(Capabilities.Energy.ITEM);
                            if (sink == null) continue;
                            try (var sim = Transaction.openRoot()) {
                                capacities[i] = EnergyHandlerUtil.move(chargingSource, sink, totalAvailable, sim);
                            }
                        }
                        if (live() && redstoneAllows()) {
                            int curAvail = (int) Math.min(energy(), (long) outputBudget.remaining(gameTime));
                            int[] alloc = allocateFairly(curAvail, capacities);
                            int[] accepted = new int[pending.size()];
                            boolean[] canRedistribute = new boolean[pending.size()];
                            ItemStack[] postPass1Stacks = new ItemStack[pending.size()];
                            boolean anyShortfall = false;
                            for (int i = 0; i < pending.size() && live() && redstoneAllows()
                                    && energy() > 0 && outputBudget.remaining(gameTime) > 0; i++) {
                                if (alloc[i] <= 0) continue;
                                int slot = pending.get(i);
                                ItemStack liveBefore = items.get(slot);
                                boolean unchangedBeforeMove = !liveBefore.isEmpty()
                                        && ItemStack.isSameItemSameComponents(liveBefore, simStacks[i]);
                                var sink = ItemAccess.forHandlerIndexStrict(itemHandler, slot).getCapability(Capabilities.Energy.ITEM);
                                int available = (int) Math.min(energy(), (long) outputBudget.remaining(gameTime));
                                int offer = Math.min(available, alloc[i]);
                                if (sink != null && offer > 0) {
                                    int moved;
                                    try (var tx = Transaction.openRoot()) {
                                        moved = EnergyHandlerUtil.move(chargingSource, sink, offer, tx);
                                        if (moved > 0) tx.commit();
                                    }
                                    accepted[i] = moved;
                                    if (moved < alloc[i]) anyShortfall = true;
                                    // Only slots whose pre-move stack matched the simulated item (capacities[i] still valid!)
                                    // and that have remaining simulated capacity (incl. partial packet-aligned accepts like 400 of 600)
                                    // may receive Pass-2 redistribution up to capacities[i] - accepted[i].
                                    if (unchangedBeforeMove && moved < capacities[i]) {
                                        canRedistribute[i] = true;
                                        postPass1Stacks[i] = items.get(slot).copy();
                                    }
                                } else {
                                    anyShortfall = true;
                                }
                            }
                            // P2-02 / P2-03: if any slot rejected a partial/packet-aligned share or vanished during a commit callback,
                            // redistribute leftover FE strictly to unchanged non-saturated slots up to their simulated per-tick capacity.
                            if (anyShortfall && live() && redstoneAllows() && energy() > 0 && outputBudget.remaining(gameTime) > 0) {
                                for (int i = 0; i < pending.size() && live() && redstoneAllows()
                                        && energy() > 0 && outputBudget.remaining(gameTime) > 0; i++) {
                                    if (!canRedistribute[i]) continue;
                                    int remainingCap = capacities[i] - accepted[i];
                                    if (remainingCap <= 0) continue;
                                    int slot = pending.get(i);
                                    ItemStack liveNow = items.get(slot);
                                    if (liveNow.isEmpty() || postPass1Stacks[i] == null
                                            || !ItemStack.isSameItemSameComponents(liveNow, postPass1Stacks[i])) {
                                        continue;
                                    }
                                    var sink = ItemAccess.forHandlerIndexStrict(itemHandler, slot).getCapability(Capabilities.Energy.ITEM);
                                    int available = (int) Math.min(Math.min(energy(), (long) outputBudget.remaining(gameTime)), remainingCap);
                                    if (sink != null && available > 0) {
                                        try (var tx = Transaction.openRoot()) {
                                            if (EnergyHandlerUtil.move(chargingSource, sink, available, tx) > 0) tx.commit();
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Push remaining surplus power out to neighbors from the remaining output allowance.
                if (live() && redstoneAllows() && energy() > 0 && outputBudget.remaining(gameTime) > 0) {
                    for (var side : Direction.values()) {
                        if (!live() || !redstoneAllows() || energy() <= 0 || outputBudget.remaining(gameTime) <= 0) break;
                        var mode = sideMode(side);
                        if (!mode.allowsOutput()) continue;
                        if (mode == EnergyCubeSideMode.INPUT_OUTPUT && lastDirectInputTick[side.ordinal()] >= 0
                                && gameTime - lastDirectInputTick[side.ordinal()] <= 1) continue;
                        BlockPos target = worldPosition.relative(side);
                        if (level.getChunkSource().getChunkNow(target.getX() >> 4, target.getZ() >> 4) == null) continue;
                        if (level.getBlockEntity(target) instanceof EnergyCubeBlockEntity cube
                                && !MachineAccess.canConnect(level, owner, securityMode, cube.owner, cube.securityMode)) continue;
                        var sink = level.getCapability(Capabilities.Energy.BLOCK, target, side.getOpposite());
                        if (sink != null) {
                            MatterCablePower.energizeIfCable(sink);
                            if (mode == EnergyCubeSideMode.INPUT_OUTPUT) bidirectionalPushDepth++;
                            try (var tx = Transaction.openRoot()) {
                                if (EnergyHandlerUtil.move(chargingSource, sink, tier.transferRate(), tx) > 0) tx.commit();
                            } finally {
                                if (mode == EnergyCubeSideMode.INPUT_OUTPUT) bidirectionalPushDepth--;
                            }
                        }
                    }
                }
            }

            publishCharge();
            BlockState flowState = installedCubeState();
            if (flowState == null || locked()) return;
            var shownFlow = flow.sample(gameTime, energy());
            if (flowState.getValue(EnergyCubeBlock.FLOW) != shownFlow) {
                level.setBlock(worldPosition, flowState.setValue(EnergyCubeBlock.FLOW, shownFlow), 2);
            }
        } finally {
            ticking = false;
        }
    }

    private void publishCharge() {
        BlockState state = installedCubeState();
        if (state == null) return;
        long current = energy();
        int charge = locked() || current <= 0L ? 0 : Math.min(8, 1 + (int) ((7L * current) / tier.capacity()));
        if (state.getValue(EnergyCubeBlock.CHARGE) != charge) {
            level.setBlock(worldPosition, state.setValue(EnergyCubeBlock.CHARGE, charge), 2);
        }
        state = installedCubeState();
        if (state == null) return;
        int nextSignal = dev.latrox.rematter.content.MachineComparators.energyCube(this);
        if (nextSignal != lastComparatorSignal) {
            lastComparatorSignal = nextSignal;
            level.updateNeighbourForOutputSignal(worldPosition, state.getBlock());
        }
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {}

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (locked()) { output.store(unsupportedData.copy()); return; }
        output.putInt("schema", EnergyCubeData.SCHEMA);
        output.putLong("energy", energy());
        output.putInt("side_modes", sideModes);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (redstoneMode != RedstoneMode.IGNORED) output.putString("redstone_mode", redstoneMode.getSerializedName());
        if (!automationAllowed) output.putBoolean("automation", false);
        int chargeCount = tier.chargingSlots();
        output.store("items", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(items.subList(0, chargeCount)));
        var dischargeSubList = items.subList(chargeCount, tier.totalSlots());
        if (dischargeSubList.stream().anyMatch(stack -> !stack.isEmpty())) {
            output.store("discharge_items", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(dischargeSubList));
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        var storedData = BlockEntityRawData.read(input);
        var raw = storedData.tag();
        var decodedCharge = EnergyCubeData.items(raw, storedData.ops());
        var decodedDischarge = EnergyCubeData.dischargeItems(raw, storedData.ops());
        boolean hasDischargeTag = raw.contains("discharge_items");
        String rejection = EnergyCubeData.rejection(
                raw, tier,
                decodedCharge.isPresent(), decodedCharge.map(List::size).orElse(-1),
                decodedDischarge.isPresent(), hasDischargeTag ? decodedDischarge.map(List::size).orElse(-1) : tier.dischargingSlots());
        unsupportedData = rejection == null ? null : raw;
        owner = raw.getString("owner").map(EnergyCubeData::owner).orElse(null);
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        redstoneMode = RedstoneMode.IGNORED;
        automationAllowed = true;
        if (!locked()) {
            securityMode = raw.getString("security").filter(SecurityMode::validName).map(SecurityMode::load).orElse(SecurityMode.PUBLIC);
            customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
            redstoneMode = raw.getString("redstone_mode").map(RedstoneMode::loadSimple).orElse(RedstoneMode.IGNORED);
            automationAllowed = raw.getBooleanOr("automation", true);
            energy.set(EnergyCubeData.readEnergy(raw));
            sideModes = raw.getIntOr("side_modes", 0);
            items.replaceAll(stack -> ItemStack.EMPTY);
            var chargeStacks = decodedCharge.orElseThrow();
            for (int i = 0; i < chargeStacks.size(); i++) items.set(i, chargeStacks.get(i));
            var dischargeStacks = decodedDischarge.orElse(List.of());
            for (int i = 0; i < dischargeStacks.size(); i++) items.set(tier.chargingSlots() + i, dischargeStacks.get(i));
        } else {
            energy.set(0);
            items.replaceAll(stack -> ItemStack.EMPTY);
        }
        if (level instanceof ServerLevel) touchTopology();
    }

    public boolean hasStoredContents() {
        return locked() || energy() > 0 || items.stream().anyMatch(stack -> !stack.isEmpty());
    }

    @Override public void setRemoved() {
        if (level instanceof ServerLevel server) ChunkRevisions.touchLoaded(server, worldPosition);
        super.setRemoved();
    }

    @Override public Component getDisplayName() { return CustomNames.displayName(customName, "block.rematter." + tier.id()); }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new EnergyCubeMenu(id, inventory, this) : null;
    }

    @Override public int getContainerSize() { return items.size(); }
    @Override public boolean isEmpty() { return items.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return items.get(slot); }

    @Override public ItemStack removeItem(int slot, int amount) {
        if (locked() || TransferState.hasOpenTransaction()) return ItemStack.EMPTY;
        var result = ContainerHelper.removeItem(items, slot, amount);
        if (!result.isEmpty()) setChanged();
        return result;
    }

    @Override public ItemStack removeItemNoUpdate(int slot) {
        return locked() || TransferState.hasOpenTransaction() ? ItemStack.EMPTY : ContainerHelper.takeItem(items, slot);
    }

    @Override public void setItem(int slot, ItemStack stack) {
        if (locked() || TransferState.hasOpenTransaction()) return;
        if (!stack.isEmpty() && (stack.getCount() != 1 || !canPlaceItem(slot, stack))) return;
        items.set(slot, stack);
        setChanged();
    }

    @Override public void setItem(int slot, ItemStack stack, boolean insideTransaction) {
        if (insideTransaction && !locked()) items.set(slot, stack);
        else setItem(slot, stack);
    }

    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        if (locked() || slot < 0 || slot >= items.size()) return false;
        return isDischargeSlot(slot) ? dischargeable(stack) : chargeable(stack);
    }

    /** Vanilla hoppers reach WorldlyContainer directly, without the NeoForge capability gate. */
    @Override public int[] getSlotsForFace(Direction side) {
        if (!live() || !automationAllowed || securityMode != SecurityMode.PUBLIC || sideMode(side) == EnergyCubeSideMode.DISABLED) return new int[0];
        return java.util.stream.IntStream.range(0, items.size()).toArray();
    }

    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, Direction side) {
        if (!live() || !automationAllowed || !sideMode(side).allowsInput() || !canPlaceItem(slot, stack)) return false;
        if (isDischargeSlot(slot)) return canDischargeStack(stack);
        return sideMode(side) != EnergyCubeSideMode.INPUT_OUTPUT || !fullyChargedStack(stack);
    }

    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) {
        if (!live() || !automationAllowed || !sideMode(side).allowsOutput()) return false;
        return isDischargeSlot(slot) ? depletedForDischarge(slot, TransferState.containerCallbackParent()) : fullyCharged(slot);
    }

    @Override public int getMaxStackSize() { return 1; }

    @Override public void clearContent() {
        if (!locked() && !TransferState.hasOpenTransaction()) {
            items.replaceAll(stack -> ItemStack.EMPTY);
            setChanged();
        }
    }

    @Override public void setChanged() {
        if (level instanceof ServerLevel server) {
            var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
            if (chunk != null) chunk.markUnsaved();
            if (dev.latrox.rematter.content.FluidPumpBlockEntity.isUpdateRegionLoaded(server, worldPosition)) {
                server.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
            }
        } else if (level != null) {
            super.setChanged();
        }
    }

    @Override public boolean stillValid(Player player) {
        return live() && canAccess(player) && Container.stillValidBlockEntity(this, player);
    }
}
