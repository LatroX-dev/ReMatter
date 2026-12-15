package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.CellTransferPayload;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * 1x1 Pressurized Tank (4 tiers: 64 B / 256 B / 1,024 B / 4,096 B).
 * Tri-mode lossless storage for:
 * (1) Any vanilla or modded NeoForge {@link FluidResource} (including Lava, Milk, modded fluids, and DataComponents),
 * (2) Any non-reserved ReMatter liquid/gas {@link SubstanceKey} with optional Matter Network bridging,
 * (3) Any non-radioactive external Mekanism chemical (by registry {@link Identifier}).
 * Supports per-side ReMatter port modes rendered via {@link PortSides#PLATES}.
 */
public class ChemicalTankBlockEntity extends BlockEntity implements MenuProvider, net.minecraft.world.WorldlyContainer {
    public static final long CAPACITY = PressurizedTankTier.BASIC.capacity();
    public static final long NETWORK_RATE_PER_TICK = PressurizedTankTier.BASIC.networkRate();
    public static final int SLOT_DRAIN = 0;
    public static final int SLOT_FILL = 1;
    public static final int SLOT_COUNT = 2;
    private static final int[] NO_AUTOMATION_SLOTS = new int[0];

    public static final List<MachinePortMode> TANK_PORT_MODES = PortSides.TANK_PORT_MODES;

    public enum TransferMode {
        BUFFER("buffer"),
        FILL_FROM_NETWORK("fill_from_network"),
        DRAIN_TO_NETWORK("drain_to_network");

        private final String id;
        TransferMode(String id) { this.id = id; }
        public String id() { return id; }
        public TransferMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static @Nullable TransferMode tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static TransferMode load(String raw) {
            TransferMode parsed = tryLoad(raw);
            return parsed != null ? parsed : BUFFER;
        }
    }

    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private TransferMode transferMode = TransferMode.BUFFER;
    private boolean voidExcess;
    private TankFilter filter = TankFilter.NONE;
    private final net.minecraft.core.NonNullList<ItemStack> items = net.minecraft.core.NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
    private final EnumMap<MachinePortMode.Side, MachinePortMode> portModes = TankStorageData.defaultPortModes();
    private boolean networkReady;
    private @Nullable MachineMatterNetwork cachedNetwork;
    private long lastSyncedAmount = -1L;
    private @Nullable SubstanceKey lastSyncedSubstance;
    private FluidResource lastSyncedFluid = FluidResource.EMPTY;
    private @Nullable Identifier lastSyncedExternalChemical;
    private int lastSyncedPorts = -1;

    private boolean ticking;
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;

    private final TankContents contents = new TankContents(this, () -> {
        setChanged();
        syncVisuals();
    });
    private final ResourceHandler<FluidResource> fluidBridge = contents.fluidBridge();
    private final TankContainerSlots containerSlots = new TankContainerSlots(this, items, fluidBridge);

    public ChemicalTankBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.CHEMICAL_TANK_ENTITY.get(), pos, state);
    }

    public PressurizedTankTier tier() {
        return getBlockState().getBlock() instanceof ChemicalTankBlock block ? block.tier() : PressurizedTankTier.BASIC;
    }

    public long capacity() { return tier().capacity(); }
    public long networkRatePerTick() { return tier().networkRate(); }

    public boolean locked() { return unsupportedData != null; }
    public boolean hasStoredContents() { return locked() || contents.storedAmount() > 0L || !isEmpty(); }
    public boolean hasPortableState() {
        return locked() || contents.storedAmount() > 0L || !filter.isNone() || voidExcess
                || transferMode != TransferMode.BUFFER || hasCustomPorts() || !customName.isEmpty();
    }
    public int packedPortModes() { return PortSides.pack(this::portMode); }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public TransferMode transferMode() { return transferMode; }
    public boolean voidExcess() { return voidExcess; }
    public TankFilter filter() { return filter; }
    public TankFilter currentContentFilter() { return contents.currentContentFilter(); }
    public FluidResource storedFluid() { return contents.storedFluid(); }
    public @Nullable SubstanceKey storedSubstance() { return contents.storedSubstance(); }
    public @Nullable Identifier storedExternalChemical() { return contents.storedExternalChemical(); }
    public long storedAmount() { return contents.storedAmount(); }
    public boolean networkReady() { return networkReady; }

    public MachinePortMode portMode(MachinePortMode.Side side) {
        if (side == MachinePortMode.Side.FRONT) return MachinePortMode.DISABLED;
        return portModes.getOrDefault(side, MachinePortMode.AUTOMATIC);
    }

    public MachinePortMode portMode(Direction worldSide) {
        Direction front = getBlockState().getValue(ChemicalTankBlock.FACING);
        return portMode(MachinePortMode.Side.local(front, worldSide));
    }

    public boolean setPortMode(@Nullable Player actor, MachinePortMode.Side side, MachinePortMode next) {
        if (locked() || side == null || side == MachinePortMode.Side.FRONT || !TANK_PORT_MODES.contains(next)) return false;
        if (actor != null && (actor.isSpectator() || !canAccess(actor))) return false;
        if (portModes.get(side) == next) return false;
        portModes.put(side, next);
        cacheNetwork(null);
        setChanged();
        if (level instanceof ServerLevel server) {
            touchTopology();
            server.invalidateCapabilities(worldPosition);
            lastSyncedPorts = -1;
            syncVisuals();
        }
        return true;
    }

    public boolean cyclePortMode(Player player, Direction worldSide, boolean forward) {
        if (!networkLive() || player.isSpectator() || !interact(player)) return false;
        Direction front = getBlockState().getValue(ChemicalTankBlock.FACING);
        MachinePortMode.Side local = MachinePortMode.Side.local(front, worldSide);
        return cyclePortMode(player, local, forward);
    }

    public boolean cyclePortMode(Player player, MachinePortMode.Side local, boolean forward) {
        if (!networkLive() || player.isSpectator() || !canAccess(player) || !stillValid(player)
                || local == null || local == MachinePortMode.Side.FRONT) return false;
        MachinePortMode cur = portMode(local);
        int idx = TANK_PORT_MODES.indexOf(cur);
        if (idx < 0) idx = 0;
        MachinePortMode next = TANK_PORT_MODES.get(Math.floorMod(idx + (forward ? 1 : -1), TANK_PORT_MODES.size()));
        return setPortMode(player, local, next);
    }

    public boolean allowsMatterCable(@Nullable Direction side) {
        if (side == null || !ChemicalTankBlock.connectsSide(getBlockState(), side)) return false;
        MachinePortMode mode = portMode(side);
        return mode == MachinePortMode.AUTOMATIC || mode == MachinePortMode.MATTER;
    }

    public boolean allowsFluidPipe(@Nullable Direction side) {
        if (side == null || !ChemicalTankBlock.connectsSide(getBlockState(), side)) return false;
        MachinePortMode mode = portMode(side);
        return mode == MachinePortMode.AUTOMATIC || mode == MachinePortMode.FLUID_INPUT || mode == MachinePortMode.FLUID_OUTPUT;
    }

    public boolean allowsGasPipe(@Nullable Direction side) {
        if (side == null || !ChemicalTankBlock.connectsSide(getBlockState(), side)) return false;
        MachinePortMode mode = portMode(side);
        return mode == MachinePortMode.AUTOMATIC || mode == MachinePortMode.CHEMICAL;
    }

    public @Nullable ResourceHandler<FluidResource> fluidHandler(@Nullable Direction side) {
        if (!allowsFluidSide(side)) return null;
        return new AutomationResourceHandler<>(fluidBridge, () -> allowsFluidInput(side),
                () -> allowsFluidOutput(side), 1, FluidResource.EMPTY);
    }

    /** Direct FluidResource handler for trusted internal/player interactions (e.g. Level Emitter / Pipe read). */
    public ResourceHandler<FluidResource> internalFluidBridge() { return fluidBridge; }

    public boolean allowsFluidSide(@Nullable Direction side) {
        return allowsFluidSide(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsFluidSide(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        if (side == null || locked() || !networkLive() || !allowsFluidPipe(side)) return false;
        return level instanceof ServerLevel server && ctx.allowsEndpoint(server, owner, securityMode);
    }

    public boolean allowsFluidInput(@Nullable Direction side) {
        return allowsFluidInput(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsFluidInput(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        if (!allowsFluidSide(side, ctx) || transferMode == TransferMode.FILL_FROM_NETWORK) return false;
        MachinePortMode mode = portMode(side);
        return mode == MachinePortMode.AUTOMATIC || mode == MachinePortMode.FLUID_INPUT;
    }

    public boolean allowsFluidOutput(@Nullable Direction side) {
        return allowsFluidOutput(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsFluidOutput(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        if (!allowsFluidSide(side, ctx) || transferMode == TransferMode.DRAIN_TO_NETWORK) return false;
        MachinePortMode mode = portMode(side);
        return mode == MachinePortMode.AUTOMATIC || mode == MachinePortMode.FLUID_OUTPUT;
    }

    public boolean allowsChemicalSide(@Nullable Direction side) {
        return allowsChemicalSide(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsChemicalSide(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        if (side == null || locked() || !networkLive() || !allowsGasPipe(side)) return false;
        return level instanceof ServerLevel server && ctx.allowsEndpoint(server, owner, securityMode);
    }

    public boolean allowsChemicalInput(@Nullable Direction side) {
        return allowsChemicalInput(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsChemicalInput(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        return allowsChemicalSide(side, ctx) && transferMode != TransferMode.FILL_FROM_NETWORK;
    }

    public boolean allowsChemicalOutput(@Nullable Direction side) {
        return allowsChemicalOutput(side, PipeNetwork.AccessContext.ANONYMOUS_PUBLIC);
    }

    public boolean allowsChemicalOutput(@Nullable Direction side, PipeNetwork.AccessContext ctx) {
        return allowsChemicalSide(side, ctx) && transferMode != TransferMode.DRAIN_TO_NETWORK;
    }

    /** Backwards-compatible pipe checks used by existing compat adapters. */
    public boolean allowsPipe(@Nullable Direction side) {
        return allowsChemicalSide(side) || allowsFluidSide(side);
    }

    public boolean allowsPipeInput(@Nullable Direction side) {
        return allowsChemicalInput(side);
    }

    public boolean allowsPipeOutput(@Nullable Direction side) {
        return allowsChemicalOutput(side);
    }

    /** Direct transactional ReMatter substance insertion (Gas Pipes, Mekanism mapped chemicals, Canisters). */
    public long insertSubstance(SubstanceKey key, long amount, TransactionContext tx) {
        return contents.insertSubstance(key, amount, tx);
    }

    /** Direct transactional ReMatter substance extraction (Gas Pipes, Mekanism mapped chemicals, Canisters). */
    public long extractSubstance(SubstanceKey key, long amount, TransactionContext tx) {
        return contents.extractSubstance(key, amount, tx);
    }

    /** Direct transactional insertion of any non-radioactive external Mekanism chemical ID (pass-through storage). */
    public long insertExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        return contents.insertExternalChemical(chemicalId, amount, tx);
    }

    /** Direct transactional extraction of an external Mekanism chemical ID (requires active non-radioactive resolution). */
    public long extractExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        return contents.extractExternalChemical(chemicalId, amount, tx);
    }

    /** Occupancy-independent substance suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    public boolean supportsSubstance(SubstanceKey key) {
        return contents.supportsSubstance(key);
    }

    /** Occupancy-independent external chemical suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    public boolean supportsExternalChemical(Identifier chemicalId) {
        return contents.supportsExternalChemical(chemicalId);
    }

    public boolean acceptsSubstance(SubstanceKey key) {
        return contents.acceptsSubstance(key);
    }

    public boolean acceptsExternalChemical(Identifier chemicalId) {
        return contents.acceptsExternalChemical(chemicalId);
    }

    public void setCustomName(String next) {
        if (locked()) return;
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        setChanged();
    }

    public boolean canManageSecurity(Player player) { return !locked() && MachineAccess.canManage(owner, player); }
    public boolean canAccess(Player player) { return !locked() && MachineAccess.allows(level, owner, securityMode, player); }
    public boolean canRemove(Player player) {
        return !locked() && !player.isSpectator() && canAccess(player)
                && !TransferState.hasOpenTransaction()
                && portableDataFitsWireBudget();
    }

    boolean portableDataFitsWireBudget() {
        if (contents.storedAmount() <= 0L || contents.storedFluid().isEmpty() || contents.storedFluid().isComponentsPatchEmpty()) return true;
        if (level == null) return true;
        var registries = level.registryAccess();
        if (!isAcceptableFluid(contents.storedFluid(), registries)) return false;
        return TankStorageData.fitsPortableBudget(savePortableData(registries));
    }
    void explainRemovalBlock(Player player) {
        if (locked()) player.sendOverlayMessage(Component.translatable("status.rematter.unknown_schema"));
        else if (!canAccess(player)) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
    }

    public boolean stillValid(Player player) { return canAccess(player) && Container.stillValidBlockEntity(this, player); }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        cacheNetwork(null);
        networkReady = false;
        setChanged();
        touchTopology();
        level.invalidateCapabilities(worldPosition);
        lastSyncedAmount = -1L;
        syncVisuals();
        if (level instanceof ServerLevel server) {
            MatterMonitorBlockEntity.refreshAdjacentLoadedMonitors(server, worldPosition);
        }
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    boolean networkLive() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || locked() || owner == null) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    List<Direction> connectionSides() {
        var sides = new ArrayList<Direction>(5);
        for (Direction d : Direction.values()) {
            if (allowsMatterCable(d)) sides.add(d);
        }
        return sides;
    }

    void cacheNetwork(@Nullable MachineMatterNetwork network) { cachedNetwork = network; }

    MachineMatterNetwork matterNetwork(boolean deep) {
        if (cachedNetwork == null || !cachedNetwork.current(this, deep)) {
            cacheNetwork(MachineMatterNetwork.discover(this));
        }
        return cachedNetwork;
    }

    public void placedBy(@Nullable LivingEntity placer, ItemStack stack) {
        if (locked()) return;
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
            cacheNetwork(null);
            setChanged();
            touchTopology();
        }
        lastSyncedAmount = -1L;
        lastSyncedPorts = -1;
        syncVisuals();
    }

    public boolean interact(Player player) {
        if (locked()) return false;
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) {
            owner = player.getUUID();
            cacheNetwork(null);
            setChanged();
            touchTopology();
        }
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) {
            player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        }
        return allowed;
    }

    /** Full bidirectional Pressurized Canister support (Fluid mode, Matter mode, and Empty across all 4 tiers). */
    public boolean interactCanister(Player player, ItemStack stack) {
        return TankHandTransfer.interactCanister(this, fluidBridge, player, stack);
    }

    static @Nullable BigInteger exactFluidTotal(
            @Nullable ResourceHandler<FluidResource> handler, FluidResource expected) {
        if (handler == null || expected.isEmpty()) return null;
        int slots = handler.size();
        if (slots < 0) return null;
        BigInteger total = BigInteger.ZERO;
        for (int i = 0; i < slots; i++) {
            long amt = handler.getAmountAsLong(i);
            if (amt < 0L) return null;
            if (amt > 0L && expected.equals(handler.getResource(i))) {
                total = total.add(BigInteger.valueOf(amt));
            }
        }
        return total;
    }

    static boolean preservedExactFill(
            @Nullable BigInteger before, @Nullable BigInteger after, int inserted) {
        if (before == null || after == null || inserted <= 0) return false;
        return after.subtract(before).compareTo(BigInteger.valueOf(inserted)) >= 0;
    }

    public boolean interactBucket(Player player, InteractionHand hand) {
        return TankHandTransfer.interactBucket(this, fluidBridge, player, hand);
    }

    public boolean setVoidExcess(@Nullable Player actor, boolean next) {
        if (locked() || !networkLive() || TransferState.hasOpenTransaction()) return false;
        if (actor != null && (actor.isSpectator() || !stillValid(actor))) return false;
        if (voidExcess == next) return false;
        voidExcess = next;
        setChanged();
        return true;
    }

    private boolean loadedOnServer() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    /** Side-effect-free pre-validation so failed card pastes never claim an unowned Pressurized Tank. */
    public boolean canApplyCopiedSetup(Player player, ConfigurationCardData.PressurizedTankSetup setup, int applyMask, boolean allowSecurity) {
        if (locked() || !loadedOnServer() || player.isSpectator() || !canAccess(player) || !stillValid(player)
                || TransferState.hasOpenTransaction()) {
            return false;
        }
        return TankCardApplication.resolve(player, owner, setup, applyMask, allowSecurity)
                .accepts(setup, filter, contents.storedExternalChemical());
    }

    public boolean applyCopiedSetup(Player player, ConfigurationCardData.PressurizedTankSetup setup, int applyMask) {
        return applyCopiedSetup(player, setup, applyMask, ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner));
    }

    public boolean applyCopiedSetup(Player player, ConfigurationCardData.PressurizedTankSetup setup, int applyMask, boolean allowSecurity) {
        if (!networkLive() || !canApplyCopiedSetup(player, setup, applyMask, allowSecurity)) {
            return false;
        }
        var application = TankCardApplication.resolve(player, owner, setup, applyMask, allowSecurity);

        if (!application.hasConfiguration()) {
            boolean ok = setSecurityMode(player, setup.securityMode());
            if (ok) {
                setChanged();
                syncVisuals();
            }
            return ok;
        }

        TransferMode nextMode = application.mode() ? setup.transferMode() : transferMode;
        TankFilter nextFilter = application.filter() ? setup.filter() : filter;

        boolean anyChanged = false;
        if (application.sides()) {
            boolean portsChanged = false;
            for (var side : MachinePortMode.Side.values()) {
                if (side == MachinePortMode.Side.FRONT) continue;
                int shift = side.ordinal() * 4;
                MachinePortMode desired = MachinePortMode.byIndex((setup.packedPortModes() >>> shift) & 0xF);
                if (portModes.get(side) != desired) {
                    portModes.put(side, desired);
                    portsChanged = true;
                }
            }
            if (portsChanged) {
                anyChanged = true;
                cacheNetwork(null);
                if (level instanceof ServerLevel server) {
                    touchTopology();
                    server.invalidateCapabilities(worldPosition);
                    lastSyncedPorts = -1;
                }
            }
        }
        if (application.mode() || application.filter()) {
            configure(player, nextMode, nextFilter, false);
            anyChanged = true;
        }
        if (application.thresholds()) {
            if (setVoidExcess(player, setup.voidExcess())) anyChanged = true;
        }
        if (application.security()) {
            if (setSecurityMode(player, setup.securityMode())) anyChanged = true;
        }
        if (anyChanged) {
            setChanged();
            syncVisuals();
        }
        return true;
    }

    public void configure(TransferMode nextMode, @Nullable TankFilter nextFilter, boolean clearContents) {
        if (!clearContents) configure(null, nextMode, nextFilter == null ? TankFilter.NONE : nextFilter, false);
    }

    void configure(@Nullable Player actor, TransferMode nextMode, @Nullable TankFilter nextFilter, boolean clearContents) {
        if (locked() || !networkLive() || TransferState.hasOpenTransaction()) return;
        if (clearContents && (actor == null || actor.isSpectator() || !stillValid(actor))) return;
        if (clearContents && contents.storedExternalChemical() != null && !GasExternalBridge.isValidExternalChemical(contents.storedExternalChemical())) {
            return;
        }
        TransferMode resolved = nextMode == null ? TransferMode.BUFFER : nextMode;
        TankFilter resolvedFilter = nextFilter == null ? TankFilter.NONE : nextFilter;
        if (!TankCardApplication.acceptsFilter(resolvedFilter, filter, contents.storedExternalChemical())) return;
        boolean changed = transferMode != resolved || !Objects.equals(filter, resolvedFilter);
        boolean modeChanged = transferMode != resolved;
        transferMode = resolved;
        filter = resolvedFilter;
        if (clearContents && contents.storedAmount() > 0L) {
            contents.clearStorageFields();
            changed = true;
        }
        if (changed) {
            if (modeChanged) level.invalidateCapabilities(worldPosition);
            setChanged();
            syncVisuals();
            if (level instanceof ServerLevel srv && owner != null) {
                dev.latrox.rematter.guide.GuidanceProgress.award(srv, owner, dev.latrox.rematter.guide.GuidanceEvent.NETWORK_LOGISTICS);
            }
        }
    }

    public void serverTick() {
        if (ticking || !networkLive() || TransferState.hasOpenTransaction()) return;
        ticking = true;
        try {
            if (comparatorDirty) updateComparator();
            var net = matterNetwork(transferMode != TransferMode.BUFFER);
            var inv = net.telemetryInventory(securityMode);
            networkReady = inv != null;
            if (inv != null) contents.transfer(net, inv);
            containerSlots.tick();
            syncVisuals();
        } finally {
            ticking = false;
        }
    }

    /** True iff {@code stack} is a bucket, Pressurized Canister, or modded Fluid/Chemical container item. */
    public static boolean isContainerItem(ItemStack stack) {
        return TankContainerSlots.isContainerItem(stack);
    }

    /** True iff {@code stack} currently holds liquid, gas, or chemical contents (used for smart Shift-Click routing). */
    public static boolean hasContainerContents(ItemStack stack) {
        return TankContainerSlots.hasContainerContents(stack);
    }

    private int packedPortAppearances() {
        return PortSides.packAppearances(side -> PortAppearance.of(portMode(side)));
    }

    @Override public ModelData getModelData() {
        return ModelData.of(PortSides.PLATES, packedPortAppearances());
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

    public int comparatorSignal() {
        return !locked() && securityMode == SecurityMode.PUBLIC
                ? MachineComparators.scale(contents.storedAmount(), capacity()) : 0;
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
        if (!(level instanceof ServerLevel server) || isRemoved()) return;
        long visibleAmount = securityMode == SecurityMode.PUBLIC && !locked() ? contents.storedAmount() : 0L;
        SubstanceKey visibleKey = visibleAmount > 0L ? contents.storedSubstance() : null;
        FluidResource visibleFluid = visibleAmount > 0L ? contents.storedFluid() : FluidResource.EMPTY;
        Identifier visibleExtChem = visibleAmount > 0L ? contents.storedExternalChemical() : null;
        int curPorts = packedPortAppearances();
        boolean active = visibleAmount > 0L;
        BlockState state = getBlockState();
        if (state.getValue(ChemicalTankBlock.ACTIVE) != active
                && FluidPumpBlockEntity.isUpdateRegionLoaded(server, worldPosition)) {
            server.setBlock(worldPosition, state.setValue(ChemicalTankBlock.ACTIVE, active), Block.UPDATE_ALL);
        }
        if (visibleAmount != lastSyncedAmount || !Objects.equals(visibleKey, lastSyncedSubstance)
                || !Objects.equals(visibleFluid, lastSyncedFluid)
                || !Objects.equals(visibleExtChem, lastSyncedExternalChemical)
                || curPorts != lastSyncedPorts) {
            lastSyncedAmount = visibleAmount;
            lastSyncedSubstance = visibleKey;
            lastSyncedFluid = visibleFluid;
            lastSyncedExternalChemical = visibleExtChem;
            lastSyncedPorts = curPorts;
            server.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
            updateComparator();
        }
    }

    private void touchTopology() {
        if (level instanceof ServerLevel server) {
            ChunkRevisions.touchLoaded(server, worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
    }

    public void afterRotation(ServerLevel server) {
        cacheNetwork(null);
        setChanged();
        touchTopology();
        server.invalidateCapabilities(worldPosition);
        lastSyncedPorts = -1;
        syncVisuals();
    }

    /**
     * Maximum wire size for synchronized display FluidResources (both persistent NBT and StreamCodec).
     * 1,536 bytes guarantees worst-case NBT nesting depth <= 384 (< 512) and worst-case NbtAccounter
     * allocation << 2 MiB even for arbitrary transient StreamCodec components.
     */
    public static final int MAX_DISPLAY_FLUID_NBT_BYTES = 1_536;
    /** Strict persistence & portable-item wire limits so portable tank BLOCK_ENTITY_DATA stays << 2 MiB NbtAccounter quota. */
    public static final int MAX_STORED_FLUID_NBT_BYTES = 32_768;
    public static final int MAX_PORTABLE_TANK_NBT_BYTES = 40_960;

    /**
     * Validates that a {@link FluidResource} is lossless across persistence (no transient components stripped by
     * {@link FluidResource#CODEC}) and strictly bounded in NBT depth, byte size, and StreamCodec size so portable
     * tank drops and upgrades always remain safely decodable over the network.
     */
    public static boolean isAcceptableFluid(@Nullable FluidResource resource, HolderLookup.@Nullable Provider registries) {
        return TankFluidCodec.isAcceptableFluid(resource, registries);
    }

    /** Strict raw-nibble validation of packed tank ports before any MachinePortMode fallback can hide invalid ordinals. */
    static boolean validPackedTankPorts(int packed) {
        return PortSides.validPackedTankPorts(packed);
    }

    /**
     * Returns a network-safe display copy of {@code raw} strictly bounded to {@link #MAX_DISPLAY_FLUID_NBT_BYTES}
     * across BOTH persistent NBT ({@link FluidResource#CODEC}, depth <= 16, O(1) array size checks) and actual
     * stream encoding ({@link FluidResource#STREAM_CODEC}, including transient network components). Falls back to
     * the base fluid plus a bounded plain CUSTOM_NAME on any limit violation or codec failure. Never modifies server storage.
     */
    public static FluidResource boundedDisplayFluid(@Nullable FluidResource raw,
                                                    HolderLookup.@Nullable Provider registries) {
        return TankFluidCodec.boundedDisplayFluid(raw, registries);
    }

    /**
     * Encodes a display {@link FluidResource} into a bounded scratch buffer BEFORE writing to {@code buf},
     * falling back to a safe plain fluid view if any component overflows or throws during stream serialization.
     */
    public static void writeSafeDisplayFluid(RegistryFriendlyByteBuf buf, @Nullable FluidResource displayFluid) {
        TankFluidCodec.writeSafeDisplayFluid(buf, displayFluid);
    }

    /** Per-instance cached bounded display FluidResource (O(1) reference hit across menu ticks and viewers). */
    public FluidResource cachedDisplayFluid(HolderLookup.@Nullable Provider registries) {
        return contents.cachedDisplayFluid(registries);
    }

    /** Resolves component-aware display name for a physical fluid (honoring CUSTOM_NAME and FluidType descriptions). */
    public static Component fluidDisplayName(@Nullable FluidResource fluid) {
        if (fluid == null || fluid.isEmpty()) return Component.empty();
        Component custom = fluid.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        return custom != null ? custom : fluid.getHoverName();
    }

    /** Bounded human-readable ID string of non-SubstanceKey stored content for menu init and S2C sync. */
    public String storedDisplayContentId() {
        if (!contents.storedFluid().isEmpty()) {
            Identifier id = BuiltInRegistries.FLUID.getKey(contents.storedFluid().getFluid());
            return id == null ? "" : dev.latrox.rematter.network.ChemicalTankPayload.boundedContentId("fluid:" + id);
        }
        if (contents.storedExternalChemical() != null) {
            return dev.latrox.rematter.network.ChemicalTankPayload.boundedContentId("chem:" + contents.storedExternalChemical());
        }
        return "";
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeEnum(tier());
        buf.writeEnum(transferMode);
        TankFilter.writeBuf(buf, filter);
        buf.writeBoolean(contents.storedSubstance() != null);
        if (contents.storedSubstance() != null) CellTransferPayload.writeKey(buf, contents.storedSubstance());
        buf.writeUtf(storedDisplayContentId(), dev.latrox.rematter.network.ChemicalTankPayload.MAX_CONTENT_ID_LENGTH);
        buf.writeVarLong(contents.storedAmount());
        buf.writeBoolean(networkReady);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
        buf.writeVarInt(packedPortModes());
        writeSafeDisplayFluid(buf, cachedDisplayFluid(buf.registryAccess()));
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("ports", PortSides.pack(this::portMode));
        if (locked() || securityMode != SecurityMode.PUBLIC) return tag;
        contents.writeDisplay(tag, registries);
        return tag;
    }

    @Override public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override public void handleUpdateTag(ValueInput input) {
        int prevPorts = packedPortAppearances();
        int packedPorts = input.getIntOr("ports", -1);
        if (packedPorts >= 0) {
            for (var side : MachinePortMode.Side.values()) {
                if (side == MachinePortMode.Side.FRONT) {
                    portModes.put(side, MachinePortMode.DISABLED);
                } else {
                    var m = PortSides.unpack(packedPorts, side);
                    portModes.put(side, TANK_PORT_MODES.contains(m) ? m : MachinePortMode.AUTOMATIC);
                }
            }
        }
        contents.readDisplay(input);
        if (prevPorts != packedPortAppearances()) {
            requestModelDataUpdate();
            if (level != null && level.isClientSide()) {
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_IMMEDIATE);
            }
        }
    }

    @Override public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

    @Override public void setRemoved() {
        cacheNetwork(null);
        if (level instanceof ServerLevel server) ChunkRevisions.touchLoaded(server, worldPosition);
        super.setRemoved();
    }

    private boolean hasCustomPorts() {
        for (var side : MachinePortMode.Side.values()) {
            MachinePortMode expected = side == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC;
            if (portMode(side) != expected) return true;
        }
        return false;
    }

    /** Produces a clean portable NBT snapshot without owner, security, or GUI container slot items (which drop separately). */
    public CompoundTag savePortableData(HolderLookup.Provider registries) {
        CompoundTag data = saveCustomOnly(registries);
        if (locked()) return data;
        data.remove("owner");
        data.remove("security");
        data.remove("slots");
        return data;
    }

    /**
     * Strictly validates a portable Pressurized Tank {@code BLOCK_ENTITY_DATA} compound for item display and
     * content-preserving tier upgrades. Refuses unknown schemas, extra keys, malformed tags, non-empty GUI slots,
     * unknown external chemicals, and amounts exceeding either source or target capacity.
     */
    public static boolean validatePortableTag(CompoundTag raw, PressurizedTankTier sourceTier, long targetCapacity,
                                              HolderLookup.@Nullable Provider registries) {
        return TankStorageData.validatePortableTag(raw, sourceTier, targetCapacity, registries);
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (unsupportedData != null) { output.store(unsupportedData.copy()); return; }
        output.putInt("schema", 2);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (transferMode != TransferMode.BUFFER) output.putString("mode", transferMode.id());
        if (voidExcess) output.putBoolean("void_excess", true);
        filter.writeNbt(output);
        if (hasCustomPorts()) {
            output.putInt("ports", PortSides.pack(this::portMode));
        }
        if (!isEmpty()) {
            output.store("slots", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(items));
        }
        contents.save(output);
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        cacheNetwork(null);
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        transferMode = TransferMode.BUFFER;
        voidExcess = false;
        filter = TankFilter.NONE;
        contents.clearStorageFields();
        items.replaceAll(s -> ItemStack.EMPTY);
        portModes.clear();
        portModes.putAll(TankStorageData.defaultPortModes());
        networkReady = false;

        var raw = BlockEntityRawData.read(input).tag();
        unsupportedData = raw;
        var loaded = TankStorageData.load(input, raw, capacity());
        if (loaded == null) return;
        unsupportedData = null;
        owner = loaded.owner();
        securityMode = loaded.security();
        customName = loaded.name();
        transferMode = loaded.mode();
        voidExcess = loaded.voidExcess();
        filter = loaded.filter();
        portModes.clear();
        portModes.putAll(loaded.ports());
        contents.restore(loaded);
        for (int i = 0; i < SLOT_COUNT; i++) items.set(i, loaded.slots().get(i));
        if (level instanceof ServerLevel) touchTopology();
    }

    @Override public void preRemoveSideEffects(BlockPos pos, BlockState state) {
        if (!locked()) {
            super.preRemoveSideEffects(pos, state);
        }
    }

    @Override public int getContainerSize() { return SLOT_COUNT; }
    @Override public boolean isEmpty() { return items.stream().allMatch(ItemStack::isEmpty); }
    @Override public ItemStack getItem(int slot) { return slot >= 0 && slot < SLOT_COUNT ? items.get(slot) : ItemStack.EMPTY; }

    @Override public ItemStack removeItem(int slot, int amount) {
        if (locked() || TransferState.hasOpenTransaction()) return ItemStack.EMPTY;
        var res = net.minecraft.world.ContainerHelper.removeItem(items, slot, amount);
        if (!res.isEmpty()) setChanged();
        return res;
    }

    @Override public ItemStack removeItemNoUpdate(int slot) {
        return locked() || TransferState.hasOpenTransaction()
                ? ItemStack.EMPTY : net.minecraft.world.ContainerHelper.takeItem(items, slot);
    }

    @Override public void setItem(int slot, ItemStack stack) {
        if (locked() || TransferState.hasOpenTransaction()) return;
        if (slot < 0 || slot >= SLOT_COUNT) return;
        if (!stack.isEmpty() && (stack.getCount() != 1 || !isContainerItem(stack))) return;
        items.set(slot, stack);
        setChanged();
    }

    @Override public void setItem(int slot, ItemStack stack, boolean insideTransaction) {
        if (insideTransaction && !locked() && slot >= 0 && slot < SLOT_COUNT) {
            items.set(slot, stack);
        } else {
            setItem(slot, stack);
        }
    }

    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return !locked() && slot >= 0 && slot < SLOT_COUNT
                && (TransferState.hasOpenTransaction() || isContainerItem(stack));
    }

    /** Manual GUI container slots only; block Vanilla hoppers from pulling/pushing items across security boundaries. */
    @Override public int[] getSlotsForFace(Direction side) { return NO_AUTOMATION_SLOTS; }
    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) { return false; }
    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) { return false; }

    @Override public int getMaxStackSize() { return 1; }

    @Override public void clearContent() {
        if (!locked() && !TransferState.hasOpenTransaction()) {
            items.replaceAll(s -> ItemStack.EMPTY);
            setChanged();
        }
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, tier().translationKey());
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new ChemicalTankMenu(id, inventory, this) : null;
    }
}
