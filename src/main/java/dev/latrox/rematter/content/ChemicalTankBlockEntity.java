package dev.latrox.rematter.content;

import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.CellTransferPayload;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.model.data.ModelData;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidUtil;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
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

    private record TankSnapshot(FluidResource fluid, @Nullable SubstanceKey substance,
                                @Nullable Identifier externalChemical, long amount) {}

    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "components", "keepPacked");
    private static final Set<String> FIELDS_V1 = Set.of("schema", "owner", "security", "custom_name", "mode",
            "filter_id", "filter_phase", "sub_id", "sub_phase", "amount");
    private static final Set<String> FIELDS_V2 = Set.of("schema", "owner", "security", "custom_name", "mode",
            "filter_kind", "filter_id", "filter_phase", "sub_id", "sub_phase", "fluid", "ext_chem", "amount", "ports", "slots", "void_excess");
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

    private @Nullable CompoundTag unsupportedData;
    private @Nullable UUID owner;
    private SecurityMode securityMode = SecurityMode.PUBLIC;
    private String customName = "";
    private TransferMode transferMode = TransferMode.BUFFER;
    private boolean voidExcess;
    private TankFilter filter = TankFilter.NONE;
    private FluidResource storedFluid = FluidResource.EMPTY;
    private @Nullable SubstanceKey storedSubstance;
    private @Nullable Identifier storedExternalChemical;
    private long storedAmount;
    private final net.minecraft.core.NonNullList<ItemStack> items = net.minecraft.core.NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
    private final EnumMap<MachinePortMode.Side, MachinePortMode> portModes = defaultPortModes();
    private boolean networkReady;
    private @Nullable MachineMatterNetwork cachedNetwork;
    private long lastSyncedAmount = -1L;
    private @Nullable SubstanceKey lastSyncedSubstance;
    private FluidResource lastSyncedFluid = FluidResource.EMPTY;
    private @Nullable Identifier lastSyncedExternalChemical;
    private int lastSyncedPorts = -1;

    private static EnumMap<MachinePortMode.Side, MachinePortMode> defaultPortModes() {
        var map = new EnumMap<MachinePortMode.Side, MachinePortMode>(MachinePortMode.Side.class);
        for (var side : MachinePortMode.Side.values()) {
            map.put(side, side == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);
        }
        return map;
    }

    private boolean ticking;
    private @Nullable FluidResource cachedDisplaySource;
    private HolderLookup.@Nullable Provider cachedDisplayRegistries;
    private FluidResource cachedDisplayResult = FluidResource.EMPTY;
    private int lastComparatorSignal = -1;
    private boolean comparatorDirty;

    private final SnapshotJournal<TankSnapshot> journal = new SnapshotJournal<>() {
        @Override protected TankSnapshot createSnapshot() {
            return new TankSnapshot(storedFluid, storedSubstance, storedExternalChemical, storedAmount);
        }
        @Override protected void revertToSnapshot(TankSnapshot snapshot) {
            storedFluid = snapshot.fluid();
            storedSubstance = snapshot.substance();
            storedExternalChemical = snapshot.externalChemical();
            storedAmount = snapshot.amount();
        }
        @Override protected void onRootCommit(TankSnapshot originalState) {
            setChanged();
            syncVisuals();
        }
    };

    private final ResourceHandler<FluidResource> fluidBridge = new ResourceHandler<>() {
        @Override public int size() { return 1; }

        @Override public FluidResource getResource(int index) {
            if (index != 0 || storedAmount <= 0L || storedFluid.isEmpty()) return FluidResource.EMPTY;
            return storedFluid;
        }

        @Override public long getAmountAsLong(int index) {
            if (index != 0 || storedAmount <= 0L || storedFluid.isEmpty()) return 0L;
            return storedAmount;
        }

        @Override public long getCapacityAsLong(int index, FluidResource resource) {
            if (index != 0 || locked()) return 0L;
            if (!filter.isNone() && filter.kind() != TankFilter.Kind.FLUID) return 0L;
            if (!resource.isEmpty() && !isValid(0, resource)) return 0L;
            return capacity();
        }

        @Override public boolean isValid(int index, FluidResource resource) {
            if (index != 0 || resource.isEmpty() || locked() || !filter.matchesFluid(resource)) return false;
            return isAcceptableFluid(resource, level != null ? level.registryAccess() : null);
        }

        @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
            if (index != 0 || amount <= 0 || !isValid(0, resource)) return 0;
            if (storedSubstance != null && storedAmount > 0L) return 0;
            if (storedExternalChemical != null && storedAmount > 0L) return 0;
            if (!storedFluid.isEmpty() && storedAmount > 0L && !storedFluid.equals(resource)) return 0;
            long cap = capacity();

            // 1. Already holding a physical FluidResource: exact lossless 1:1 append (optional excess voiding).
            if (!storedFluid.isEmpty() && storedAmount > 0L) {
                long space = Math.max(0L, cap - storedAmount);
                long add = Math.min(amount, space);
                if (add > 0L) {
                    journal.updateSnapshots(tx);
                    storedAmount += add;
                }
                return voidExcess ? amount : (int) add;
            }

            // 2. Empty tank: store ANY vanilla/modded/patched FluidResource strictly as storedFluid
            //    without silently converting physical fluids (Water, Lava, Oil, etc.) into ReMatter Matter.
            long add = Math.min(amount, cap);
            if (add <= 0L) return 0;
            journal.updateSnapshots(tx);
            storedFluid = resource;
            storedSubstance = null;
            storedExternalChemical = null;
            storedAmount = add;
            return voidExcess ? amount : (int) add;
        }

        @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) {
            if (index != 0 || amount <= 0 || resource.isEmpty() || storedAmount <= 0L || locked()) return 0;
            if (storedFluid.isEmpty() || !storedFluid.equals(resource)) return 0;
            int extracted = (int) Math.min(amount, storedAmount);
            if (extracted <= 0) return 0;
            journal.updateSnapshots(tx);
            storedAmount -= extracted;
            if (storedAmount <= 0L) clearStorageFields();
            return extracted;
        }
    };

    private void clearStorageFields() {
        storedAmount = 0L;
        storedFluid = FluidResource.EMPTY;
        storedSubstance = null;
        storedExternalChemical = null;
        cachedDisplaySource = null;
        cachedDisplayRegistries = null;
        cachedDisplayResult = FluidResource.EMPTY;
    }

    public ChemicalTankBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.CHEMICAL_TANK_ENTITY.get(), pos, state);
    }

    public PressurizedTankTier tier() {
        return getBlockState().getBlock() instanceof ChemicalTankBlock block ? block.tier() : PressurizedTankTier.BASIC;
    }

    public long capacity() { return tier().capacity(); }
    public long networkRatePerTick() { return tier().networkRate(); }

    public boolean locked() { return unsupportedData != null; }
    public boolean hasStoredContents() { return locked() || storedAmount > 0L || !isEmpty(); }
    public boolean hasPortableState() {
        return locked() || storedAmount > 0L || !filter.isNone() || voidExcess
                || transferMode != TransferMode.BUFFER || hasCustomPorts() || !customName.isEmpty();
    }
    public int packedPortModes() { return PortSides.pack(this::portMode); }
    public @Nullable UUID owner() { return owner; }
    public SecurityMode securityMode() { return securityMode; }
    public String customName() { return customName; }
    public TransferMode transferMode() { return transferMode; }
    public boolean voidExcess() { return voidExcess; }
    public TankFilter filter() { return filter; }
    public TankFilter currentContentFilter() {
        if (storedAmount <= 0L) return TankFilter.NONE;
        if (!storedFluid.isEmpty()) {
            Identifier fid = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
            TankFilter f = TankFilter.tryFluid(fid);
            return f != null ? f : TankFilter.NONE;
        }
        if (storedSubstance != null) {
            TankFilter f = TankFilter.tryMatter(storedSubstance);
            return f != null ? f : TankFilter.NONE;
        }
        if (storedExternalChemical != null) {
            TankFilter f = TankFilter.tryChemical(storedExternalChemical);
            return f != null ? f : TankFilter.NONE;
        }
        return TankFilter.NONE;
    }
    public FluidResource storedFluid() { return storedFluid; }
    public @Nullable SubstanceKey storedSubstance() { return storedSubstance; }
    public @Nullable Identifier storedExternalChemical() { return storedExternalChemical; }
    public long storedAmount() { return storedAmount; }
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
        if (!networkLive() || key == null || amount <= 0L || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)) return 0L;
        if (!acceptsSubstance(key)) return 0L;
        long space = Math.max(0L, capacity() - storedAmount);
        long add = Math.min(amount, space);
        if (add > 0L) {
            journal.updateSnapshots(tx);
            storedFluid = FluidResource.EMPTY;
            storedExternalChemical = null;
            storedSubstance = key;
            storedAmount += add;
        }
        return voidExcess ? amount : add;
    }

    /** Direct transactional ReMatter substance extraction (Gas Pipes, Mekanism mapped chemicals, Canisters). */
    public long extractSubstance(SubstanceKey key, long amount, TransactionContext tx) {
        if (!networkLive() || key == null || amount <= 0L || storedSubstance == null || !storedSubstance.equals(key) || storedAmount <= 0L) return 0L;
        long extracted = Math.min(amount, storedAmount);
        if (extracted <= 0L) return 0L;
        journal.updateSnapshots(tx);
        storedAmount -= extracted;
        if (storedAmount <= 0L) clearStorageFields();
        return extracted;
    }

    /** Direct transactional insertion of any non-radioactive external Mekanism chemical ID (pass-through storage). */
    public long insertExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        if (!networkLive() || chemicalId == null || amount <= 0L || !acceptsExternalChemical(chemicalId)) return 0L;
        long space = Math.max(0L, capacity() - storedAmount);
        long add = Math.min(amount, space);
        if (add > 0L) {
            journal.updateSnapshots(tx);
            storedFluid = FluidResource.EMPTY;
            storedSubstance = null;
            storedExternalChemical = chemicalId;
            storedAmount += add;
        }
        return voidExcess ? amount : add;
    }

    /** Direct transactional extraction of an external Mekanism chemical ID (requires active non-radioactive resolution). */
    public long extractExternalChemical(Identifier chemicalId, long amount, TransactionContext tx) {
        if (!networkLive() || chemicalId == null || amount <= 0L || storedExternalChemical == null
                || !storedExternalChemical.equals(chemicalId) || storedAmount <= 0L
                || !GasExternalBridge.isValidExternalChemical(chemicalId)) return 0L;
        long extracted = Math.min(amount, storedAmount);
        if (extracted <= 0L) return 0L;
        journal.updateSnapshots(tx);
        storedAmount -= extracted;
        if (storedAmount <= 0L) clearStorageFields();
        return extracted;
    }

    /** Occupancy-independent substance suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    public boolean supportsSubstance(SubstanceKey key) {
        if (locked() || key == null || key.phase() == Phase.SOLID || ReservedSubstances.reserved(key)
                || key.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
        return filter.matchesSubstance(key);
    }

    /** Occupancy-independent external chemical suitability for NeoForge ResourceHandler#isValid and #getCapacityAsLong. */
    public boolean supportsExternalChemical(Identifier chemicalId) {
        if (locked() || chemicalId == null || chemicalId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
        if (!GasExternalBridge.isValidExternalChemical(chemicalId)) return false;
        GasExternalBridge.Adapter adapter = GasExternalBridge.get();
        if (adapter != null && adapter.equivalentMatterId(chemicalId) != null) return false;
        return filter.matchesExternalChemical(chemicalId);
    }

    public boolean acceptsSubstance(SubstanceKey key) {
        if (!supportsSubstance(key)) return false;
        if (!storedFluid.isEmpty() && storedAmount > 0L) return false;
        if (storedExternalChemical != null && storedAmount > 0L) return false;
        return storedSubstance == null || storedAmount <= 0L || storedSubstance.equals(key);
    }

    public boolean acceptsExternalChemical(Identifier chemicalId) {
        if (!supportsExternalChemical(chemicalId)) return false;
        if (!storedFluid.isEmpty() && storedAmount > 0L) return false;
        if (storedSubstance != null && storedAmount > 0L) return false;
        return storedExternalChemical == null || storedAmount <= 0L || storedExternalChemical.equals(chemicalId);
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
                && Transaction.getCurrentOpenedTransaction() == null
                && portableDataFitsWireBudget();
    }

    boolean portableDataFitsWireBudget() {
        if (storedAmount <= 0L || storedFluid.isEmpty() || storedFluid.isComponentsPatchEmpty()) return true;
        if (level == null) return true;
        var registries = level.registryAccess();
        if (!isAcceptableFluid(storedFluid, registries)) return false;
        return fitsNbtLimits(savePortableData(registries), MAX_PORTABLE_TANK_NBT_DEPTH, MAX_PORTABLE_TANK_NBT_BYTES);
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
        if (!networkLive() || player.isSpectator() || !canAccess(player) || stack.getCount() != 1
                || !(stack.getItem() instanceof PressurizedCanisterItem canisterItem)
                || Transaction.getCurrentOpenedTransaction() != null) return false;
        int canCap = canisterItem.capacity();
        PressurizedCanisterData.State state = PressurizedCanisterData.read(stack);

        // 1. Matter Canister: top up when sneaking (never fall through to deposit/void!), otherwise deposit into tank
        if (state instanceof PressurizedCanisterData.State.Matter matter) {
            if (player.isShiftKeyDown()) {
                if (storedSubstance != null && storedSubstance.equals(matter.key())
                        && matter.amount() < canCap && storedAmount > 0L) {
                    try (var tx = Transaction.openRoot()) {
                        long moved = extractSubstance(matter.key(), canCap - matter.amount(), tx);
                        if (moved <= 0L) return false;
                        writeCanisterMatter(stack, matter.key(), matter.amount() + (int) moved, tx);
                        tx.commit();
                    }
                    ModSounds.play(level, worldPosition, ModSounds.CANISTER_FILL);
                    return true;
                }
                return false;
            }
            if (!acceptsSubstance(matter.key())) return false;
            try (var tx = Transaction.openRoot()) {
                long moved = insertSubstance(matter.key(), matter.amount(), tx);
                if (moved <= 0L) return false;
                int rem = matter.amount() - (int) moved;
                writeCanisterMatter(stack, matter.key(), rem, tx);
                tx.commit();
            }
            ModSounds.play(level, worldPosition, ModSounds.CANISTER_EMPTY);
            return true;
        }

        // 2. Physical Fluid Canister: top up when sneaking (never fall through to deposit/void!), otherwise deposit into tank
        if (state instanceof PressurizedCanisterData.State.Fluid fluidState) {
            Fluid fluid = BuiltInRegistries.FLUID.getOptional(fluidState.fluidId()).orElse(Fluids.EMPTY);
            if (fluid == Fluids.EMPTY) return false;
            FluidResource resource = FluidResource.of(fluid);
            if (player.isShiftKeyDown()) {
                if (fluidState.amount() < canCap
                        && resource.equals(fluidBridge.getResource(0)) && fluidBridge.getAmountAsLong(0) > 0L) {
                    try (var tx = Transaction.openRoot()) {
                        int moved = fluidBridge.extract(0, resource, canCap - fluidState.amount(), tx);
                        if (moved <= 0) return false;
                        writeCanisterFluid(stack, fluidState.fluidId(), fluidState.amount() + moved, tx);
                        tx.commit();
                    }
                    ModSounds.play(level, worldPosition, ModSounds.CANISTER_FILL);
                    return true;
                }
                return false;
            }
            try (var tx = Transaction.openRoot()) {
                int moved = fluidBridge.insert(0, resource, fluidState.amount(), tx);
                if (moved <= 0) return false;
                writeCanisterFluid(stack, fluidState.fluidId(), fluidState.amount() - moved, tx);
                tx.commit();
            }
            ModSounds.play(level, worldPosition, ModSounds.CANISTER_EMPTY);
            return true;
        }

        // 3. Empty Canister: extract physical fluid OR ReMatter substance up to canister tier capacity!
        if (state instanceof PressurizedCanisterData.State.Empty && storedAmount > 0L) {
            if (!storedFluid.isEmpty()) {
                if (!storedFluid.isComponentsPatchEmpty()) return false;
                Identifier fluidId = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
                if (fluidId == null || storedFluid.getFluid() == Fluids.EMPTY) return false;
                try (var tx = Transaction.openRoot()) {
                    int moved = fluidBridge.extract(0, storedFluid, canCap, tx);
                    if (moved <= 0) return false;
                    writeCanisterFluid(stack, fluidId, moved, tx);
                    tx.commit();
                }
                ModSounds.play(level, worldPosition, ModSounds.CANISTER_FILL);
                return true;
            }
            if (storedSubstance != null) {
                SubstanceKey key = storedSubstance;
                if (!PressurizedCanisterData.validMatter(key)) return false;
                try (var tx = Transaction.openRoot()) {
                    long moved = extractSubstance(key, canCap, tx);
                    if (moved <= 0L) return false;
                    writeCanisterMatter(stack, key, (int) moved, tx);
                    tx.commit();
                }
                ModSounds.play(level, worldPosition, ModSounds.CANISTER_FILL);
                return true;
            }
        }
        return false;
    }

    private static void writeCanisterMatter(ItemStack stack, SubstanceKey key, int amount, TransactionContext tx) {
        snapshotCanister(stack, tx);
        PressurizedCanisterData.writeMatter(stack, key, amount);
    }

    private static void writeCanisterFluid(ItemStack stack, Identifier fluidId, int amount, TransactionContext tx) {
        snapshotCanister(stack, tx);
        PressurizedCanisterData.writeFluid(stack, fluidId, amount);
    }

    private static void snapshotCanister(ItemStack stack, TransactionContext tx) {
        var type = PressurizedCanisterData.TYPE.get();
        var component = new SnapshotJournal<Optional<PressurizedCanisterData>>() {
            @Override protected Optional<PressurizedCanisterData> createSnapshot() {
                return Optional.ofNullable(stack.get(type));
            }
            @Override protected void revertToSnapshot(Optional<PressurizedCanisterData> previous) {
                if (previous.isPresent()) stack.set(type, previous.get());
                else stack.remove(type);
            }
        };
        component.updateSnapshots(tx);
    }

    private void setSlotInTransaction(int slot, ItemStack updated, TransactionContext tx) {
        var slotJournal = new SnapshotJournal<ItemStack>() {
            @Override protected ItemStack createSnapshot() { return items.get(slot).copy(); }
            @Override protected void revertToSnapshot(ItemStack previous) { items.set(slot, previous); }
            @Override protected void onRootCommit(ItemStack original) { setChanged(); }
        };
        slotJournal.updateSnapshots(tx);
        items.set(slot, updated);
    }

    static java.math.@Nullable BigInteger exactFluidTotal(
            @Nullable ResourceHandler<FluidResource> handler, FluidResource expected) {
        if (handler == null || expected.isEmpty()) return null;
        int slots = handler.size();
        if (slots < 0) return null;
        java.math.BigInteger total = java.math.BigInteger.ZERO;
        for (int i = 0; i < slots; i++) {
            long amt = handler.getAmountAsLong(i);
            if (amt < 0L) return null;
            if (amt > 0L && expected.equals(handler.getResource(i))) {
                total = total.add(java.math.BigInteger.valueOf(amt));
            }
        }
        return total;
    }

    static boolean preservedExactFill(
            java.math.@Nullable BigInteger before, java.math.@Nullable BigInteger after, int inserted) {
        if (before == null || after == null || inserted <= 0) return false;
        return after.subtract(before).compareTo(java.math.BigInteger.valueOf(inserted)) >= 0;
    }

    private boolean handContainerPreservesExactFill(ItemStack held, FluidResource res) {
        if (held.isEmpty() || res.isEmpty()) return false;
        var probeContainer = new net.minecraft.world.SimpleContainer(1);
        probeContainer.setItem(0, held.copyWithCount(1));
        var probeWrapper = net.neoforged.neoforge.transfer.item.VanillaContainerWrapper.of(probeContainer);
        var probeAccess = net.neoforged.neoforge.transfer.access.ItemAccess.forHandlerIndexStrict(probeWrapper, 0);
        var probeCap = probeAccess.getCapability(Capabilities.Fluid.ITEM);
        var before = exactFluidTotal(probeCap, res);
        if (before == null) return false;
        int amount = (int) Math.min(Integer.MAX_VALUE, storedAmount);
        if (amount <= 0) return false;
        try (var sim = Transaction.openRoot()) {
            int inserted = probeCap.insert(res, amount, sim);
            if (inserted <= 0) return false;
            var after = exactFluidTotal(probeAccess.getCapability(Capabilities.Fluid.ITEM), res);
            return preservedExactFill(before, after, inserted);
        }
    }

    private ResourceHandler<FluidResource> insertOnlyFluidBridge() {
        return new ResourceHandler<>() {
            @Override public int size() { return fluidBridge.size(); }
            @Override public FluidResource getResource(int index) { return fluidBridge.getResource(index); }
            @Override public long getAmountAsLong(int index) { return fluidBridge.getAmountAsLong(index); }
            @Override public long getCapacityAsLong(int index, FluidResource resource) { return fluidBridge.getCapacityAsLong(index, resource); }
            @Override public boolean isValid(int index, FluidResource resource) { return fluidBridge.isValid(index, resource); }
            @Override public int insert(int index, FluidResource resource, int amount, TransactionContext tx) {
                return fluidBridge.insert(index, resource, amount, tx);
            }
            @Override public int extract(int index, FluidResource resource, int amount, TransactionContext tx) { return 0; }
        };
    }

    public boolean interactBucket(Player player, InteractionHand hand) {
        if (!networkLive() || player.isSpectator() || !canAccess(player)
                || Transaction.getCurrentOpenedTransaction() != null) return false;
        ResourceHandler<FluidResource> handler = fluidBridge;
        if (!storedFluid.isEmpty()
                && !handContainerPreservesExactFill(player.getItemInHand(hand), storedFluid)) {
            handler = insertOnlyFluidBridge();
        }
        return FluidUtil.interactWithFluidHandler(player, hand, worldPosition, handler, null);
    }

    public boolean setVoidExcess(@Nullable Player actor, boolean next) {
        if (locked() || !networkLive() || Transaction.getCurrentOpenedTransaction() != null) return false;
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
                || Transaction.getCurrentOpenedTransaction() != null) {
            return false;
        }
        boolean applySides = (applyMask & ConfigurationCardData.MASK_SIDES) != 0;
        boolean applyMode = (applyMask & ConfigurationCardData.MASK_MODE) != 0;
        boolean applyFilter = (applyMask & ConfigurationCardData.MASK_FILTER) != 0;
        boolean applyThresholds = (applyMask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        boolean applySecurity = (applyMask & ConfigurationCardData.MASK_SECURITY) != 0;
        boolean anyNonSecurity = applySides || applyMode || applyFilter || applyThresholds;
        boolean canApplySecurity = applySecurity && allowSecurity && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner);
        if (!anyNonSecurity) return canApplySecurity;
        if (applySides && !validPackedTankPorts(setup.packedPortModes())) return false;
        TankFilter nextFilter = applyFilter ? setup.filter() : filter;
        if (applyFilter && !nextFilter.isNone() && !nextFilter.equals(filter)) {
            if (nextFilter.kind() == TankFilter.Kind.FLUID && !nextFilter.isValidInRegistry()) return false;
            if (nextFilter.kind() == TankFilter.Kind.CHEMICAL
                    && !nextFilter.isValidInRegistry()
                    && !Objects.equals(nextFilter.resourceId(), storedExternalChemical)) {
                return false;
            }
        }
        return true;
    }

    public boolean applyCopiedSetup(Player player, ConfigurationCardData.PressurizedTankSetup setup, int applyMask) {
        return applyCopiedSetup(player, setup, applyMask, ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner));
    }

    public boolean applyCopiedSetup(Player player, ConfigurationCardData.PressurizedTankSetup setup, int applyMask, boolean allowSecurity) {
        if (!networkLive() || !canApplyCopiedSetup(player, setup, applyMask, allowSecurity)) {
            return false;
        }
        boolean applySides = (applyMask & ConfigurationCardData.MASK_SIDES) != 0;
        boolean applyMode = (applyMask & ConfigurationCardData.MASK_MODE) != 0;
        boolean applyFilter = (applyMask & ConfigurationCardData.MASK_FILTER) != 0;
        boolean applyThresholds = (applyMask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        boolean applySecurity = (applyMask & ConfigurationCardData.MASK_SECURITY) != 0;
        boolean anyNonSecurity = applySides || applyMode || applyFilter || applyThresholds;
        boolean canApplySecurity = applySecurity && allowSecurity && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner);

        if (!anyNonSecurity) {
            boolean ok = setSecurityMode(player, setup.securityMode());
            if (ok) {
                setChanged();
                syncVisuals();
            }
            return ok;
        }

        TransferMode nextMode = applyMode ? setup.transferMode() : transferMode;
        TankFilter nextFilter = applyFilter ? setup.filter() : filter;

        boolean anyChanged = false;
        if (applySides) {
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
        if (applyMode || applyFilter) {
            configure(player, nextMode, nextFilter, false);
            anyChanged = true;
        }
        if (applyThresholds) {
            if (setVoidExcess(player, setup.voidExcess())) anyChanged = true;
        }
        if (canApplySecurity) {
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
        if (locked() || !networkLive() || Transaction.getCurrentOpenedTransaction() != null) return;
        if (clearContents && (actor == null || actor.isSpectator() || !stillValid(actor))) return;
        if (clearContents && storedExternalChemical != null && !GasExternalBridge.isValidExternalChemical(storedExternalChemical)) {
            return;
        }
        TransferMode resolved = nextMode == null ? TransferMode.BUFFER : nextMode;
        TankFilter resolvedFilter = nextFilter == null ? TankFilter.NONE : nextFilter;
        if (!resolvedFilter.isNone() && !resolvedFilter.equals(filter)) {
            if (resolvedFilter.kind() == TankFilter.Kind.FLUID && !resolvedFilter.isValidInRegistry()) return;
            if (resolvedFilter.kind() == TankFilter.Kind.CHEMICAL
                    && !resolvedFilter.isValidInRegistry()
                    && !Objects.equals(resolvedFilter.resourceId(), storedExternalChemical)) {
                return;
            }
        }
        boolean changed = transferMode != resolved || !Objects.equals(filter, resolvedFilter);
        boolean modeChanged = transferMode != resolved;
        transferMode = resolved;
        filter = resolvedFilter;
        if (clearContents && storedAmount > 0L) {
            clearStorageFields();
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
        if (ticking || !networkLive() || Transaction.getCurrentOpenedTransaction() != null) return;
        ticking = true;
        try {
            if (comparatorDirty) updateComparator();
            var net = matterNetwork(transferMode != TransferMode.BUFFER);
            var inv = net.telemetryInventory(securityMode);
            networkReady = inv != null;
            if (inv != null) {
                if (transferMode == TransferMode.DRAIN_TO_NETWORK && storedSubstance != null && storedAmount > 0L) {
                    net.transferTankMatter(this, storedSubstance, storedAmount, true, moved -> {
                        storedAmount -= moved;
                        if (storedAmount <= 0L) clearStorageFields();
                    });
                } else if (transferMode == TransferMode.FILL_FROM_NETWORK) {
                    SubstanceKey desired = filter.kind() == TankFilter.Kind.MATTER
                            ? filter.matter()
                            : (filter.isNone() ? storedSubstance : null);
                    if (desired != null && desired.phase() != Phase.SOLID && !ReservedSubstances.reserved(desired)
                            && storedAmount < capacity() && acceptsSubstance(desired)) {
                        long available = inv.amount(desired);
                        long reserve = owner == null || !(level instanceof ServerLevel srv)
                                ? 0L
                                : NetworkReservesSavedData.get(srv.getServer()).amount(owner, desired);
                        long usable = Math.max(0L, available - reserve);
                        net.transferTankMatter(this, desired, Math.min(usable, capacity() - storedAmount), false, moved -> {
                            storedFluid = FluidResource.EMPTY;
                            storedExternalChemical = null;
                            storedSubstance = desired;
                            storedAmount += moved;
                        });
                    }
                }
            }
            tickContainerSlots();
            syncVisuals();
        } finally {
            ticking = false;
        }
    }

    /** True iff {@code stack} is a bucket, Pressurized Canister, or modded Fluid/Chemical container item. */
    public static boolean isContainerItem(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.getItem() instanceof PressurizedCanisterItem) return true;
        if (net.neoforged.neoforge.transfer.access.ItemAccess.forStack(stack).getCapability(Capabilities.Fluid.ITEM) != null) return true;
        return GasExternalBridge.isChemicalItem(stack);
    }

    /** True iff {@code stack} currently holds liquid, gas, or chemical contents (used for smart Shift-Click routing). */
    public static boolean hasContainerContents(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            return PressurizedCanisterItem.storedAmount(stack) > 0;
        }
        var fluidCap = net.neoforged.neoforge.transfer.access.ItemAccess.forStack(stack).getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            for (int i = 0; i < fluidCap.size(); i++) {
                if (!fluidCap.getResource(i).isEmpty() && fluidCap.getAmountAsLong(i) > 0L) return true;
            }
        }
        return GasExternalBridge.hasChemicalContents(stack);
    }

    private void tickContainerSlots() {
        if (locked()) return;
        long rate = Math.max(4_000L, networkRatePerTick());
        processDrainSlot(rate);
        processFillSlot(rate);
    }

    private void processDrainSlot(long rate) {
        ItemStack stack = items.get(SLOT_DRAIN);
        if (stack.isEmpty() || stack.getCount() != 1 || (!voidExcess && storedAmount >= capacity())) return;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            var state = PressurizedCanisterData.read(stack);
            if (state instanceof PressurizedCanisterData.State.Matter matter && matter.amount() > 0) {
                long req = voidExcess
                        ? Math.min(matter.amount(), rate)
                        : Math.min(Math.min(matter.amount(), rate), capacity() - storedAmount);
                if (req <= 0L || !acceptsSubstance(matter.key())) return;
                try (var tx = Transaction.openRoot()) {
                    long moved = insertSubstance(matter.key(), req, tx);
                    if (moved > 0L) {
                        ItemStack updated = stack.copy();
                        int rem = matter.amount() - (int) moved;
                        if (rem <= 0) PressurizedCanisterData.writeEmpty(updated);
                        else PressurizedCanisterData.writeMatter(updated, matter.key(), rem);
                        setSlotInTransaction(SLOT_DRAIN, updated, tx);
                        tx.commit();
                    }
                }
            } else if (state instanceof PressurizedCanisterData.State.Fluid fluidState && fluidState.amount() > 0) {
                if (!BuiltInRegistries.FLUID.containsKey(fluidState.fluidId())) return;
                Fluid f = BuiltInRegistries.FLUID.getValue(fluidState.fluidId());
                if (f == Fluids.EMPTY) return;
                FluidResource res = FluidResource.of(f);
                int req = (int) Math.min(Math.min(fluidState.amount(), rate), Integer.MAX_VALUE);
                if (req <= 0) return;
                try (var tx = Transaction.openRoot()) {
                    int moved = fluidBridge.insert(0, res, req, tx);
                    if (moved > 0) {
                        ItemStack updated = stack.copy();
                        int rem = fluidState.amount() - moved;
                        if (rem <= 0) PressurizedCanisterData.writeEmpty(updated);
                        else PressurizedCanisterData.writeFluid(updated, fluidState.fluidId(), rem);
                        setSlotInTransaction(SLOT_DRAIN, updated, tx);
                        tx.commit();
                    }
                }
            }
            return;
        }
        var wrapper = net.neoforged.neoforge.transfer.item.VanillaContainerWrapper.of(this);
        var slotAccess = net.neoforged.neoforge.transfer.access.ItemAccess.forHandlerIndexStrict(wrapper, SLOT_DRAIN);
        var fluidCap = slotAccess.getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            int maxMb = (int) Math.min(Integer.MAX_VALUE, rate);
            for (int i = 0; i < fluidCap.size(); i++) {
                FluidResource res = fluidCap.getResource(i);
                if (res.isEmpty() || fluidCap.getAmountAsLong(i) <= 0L) continue;
                int simPull;
                try (var sim = Transaction.openRoot()) { simPull = fluidCap.extract(res, maxMb, sim); }
                if (simPull <= 0) continue;
                int simPush;
                try (var sim = Transaction.openRoot()) { simPush = fluidBridge.insert(0, res, simPull, sim); }
                if (simPush <= 0) continue;
                try (var tx = Transaction.openRoot()) {
                    int pulled = fluidCap.extract(res, simPush, tx);
                    if (pulled <= 0) continue;
                    int pushed = fluidBridge.insert(0, res, pulled, tx);
                    if (pushed == pulled) {
                        tx.commit();
                        return;
                    }
                }
            }
        }
        if (GasExternalBridge.isChemicalItem(stack)) {
            try (var tx = Transaction.openRoot()) {
                long moved = GasExternalBridge.drainChemicalItem(slotAccess, this, rate, tx);
                if (moved > 0L) tx.commit();
            }
        }
    }

    private void processFillSlot(long rate) {
        ItemStack stack = items.get(SLOT_FILL);
        if (stack.isEmpty() || stack.getCount() != 1 || storedAmount <= 0L) return;
        if (stack.getItem() instanceof PressurizedCanisterItem) {
            int canCap = PressurizedCanisterItem.capacity(stack);
            var state = PressurizedCanisterData.read(stack);
            if (state instanceof PressurizedCanisterData.State.Locked) return;
            SubstanceKey sub = storedSubstance;
            FluidResource curFluid = storedFluid;
            if (sub != null) {
                if (!PressurizedCanisterData.validMatter(sub)) return;
                int curAmt = 0;
                if (state instanceof PressurizedCanisterData.State.Matter m) {
                    if (!sub.equals(m.key())) return;
                    curAmt = m.amount();
                } else if (!(state instanceof PressurizedCanisterData.State.Empty)) {
                    return;
                }
                long req = Math.min(Math.min(canCap - curAmt, rate), storedAmount);
                if (req <= 0L) return;
                try (var tx = Transaction.openRoot()) {
                    long moved = extractSubstance(sub, req, tx);
                    if (moved > 0L) {
                        ItemStack updated = stack.copy();
                        PressurizedCanisterData.writeMatter(updated, sub, curAmt + (int) moved);
                        setSlotInTransaction(SLOT_FILL, updated, tx);
                        tx.commit();
                    }
                }
            } else if (!curFluid.isEmpty() && curFluid.isComponentsPatchEmpty()) {
                Identifier fluidId = BuiltInRegistries.FLUID.getKey(curFluid.getFluid());
                if (fluidId == null) return;
                int curAmt = 0;
                if (state instanceof PressurizedCanisterData.State.Fluid f) {
                    if (!fluidId.equals(f.fluidId())) return;
                    curAmt = f.amount();
                } else if (!(state instanceof PressurizedCanisterData.State.Empty)) {
                    return;
                }
                int req = (int) Math.min(Math.min(canCap - curAmt, rate), storedAmount);
                if (req <= 0) return;
                try (var tx = Transaction.openRoot()) {
                    int moved = fluidBridge.extract(0, curFluid, req, tx);
                    if (moved > 0) {
                        ItemStack updated = stack.copy();
                        PressurizedCanisterData.writeFluid(updated, fluidId, curAmt + moved);
                        setSlotInTransaction(SLOT_FILL, updated, tx);
                        tx.commit();
                    }
                }
            }
            return;
        }
        var wrapper = net.neoforged.neoforge.transfer.item.VanillaContainerWrapper.of(this);
        var slotAccess = net.neoforged.neoforge.transfer.access.ItemAccess.forHandlerIndexStrict(wrapper, SLOT_FILL);
        var fluidCap = slotAccess.getCapability(Capabilities.Fluid.ITEM);
        if (fluidCap != null) {
            FluidResource res = fluidBridge.getResource(0);
            if (!res.isEmpty()) {
                int maxMb = (int) Math.min(Integer.MAX_VALUE, rate);
                int simPull;
                try (var sim = Transaction.openRoot()) { simPull = fluidBridge.extract(0, res, maxMb, sim); }
                if (simPull > 0) {
                    int simPush;
                    try (var sim = Transaction.openRoot()) { simPush = fluidCap.insert(res, simPull, sim); }
                    if (simPush > 0) {
                        var beforeInItem = exactFluidTotal(fluidCap, res);
                        if (beforeInItem != null) {
                            try (var tx = Transaction.openRoot()) {
                                int pulled = fluidBridge.extract(0, res, simPush, tx);
                                if (pulled > 0) {
                                    int pushed = fluidCap.insert(res, pulled, tx);
                                    if (pushed == pulled && preservedExactFill(beforeInItem,
                                            exactFluidTotal(slotAccess.getCapability(Capabilities.Fluid.ITEM), res),
                                            pushed)) {
                                        tx.commit();
                                        return;
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (GasExternalBridge.isChemicalItem(stack)) {
            try (var tx = Transaction.openRoot()) {
                long moved = GasExternalBridge.fillChemicalItem(slotAccess, this, rate, tx);
                if (moved > 0L) tx.commit();
            }
        }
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
                ? MachineComparators.scale(storedAmount, capacity()) : 0;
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
        long visibleAmount = securityMode == SecurityMode.PUBLIC && !locked() ? storedAmount : 0L;
        SubstanceKey visibleKey = visibleAmount > 0L ? storedSubstance : null;
        FluidResource visibleFluid = visibleAmount > 0L ? storedFluid : FluidResource.EMPTY;
        Identifier visibleExtChem = visibleAmount > 0L ? storedExternalChemical : null;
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
    private static final int MAX_DISPLAY_FLUID_NBT_DEPTH = 16;
    /** Strict persistence & portable-item wire limits so portable tank BLOCK_ENTITY_DATA stays << 2 MiB NbtAccounter quota. */
    public static final int MAX_STORED_FLUID_NBT_BYTES = 32_768;
    private static final int MAX_STORED_FLUID_NBT_DEPTH = 64;
    public static final int MAX_PORTABLE_TANK_NBT_BYTES = 40_960;
    private static final int MAX_PORTABLE_TANK_NBT_DEPTH = 72;

    /**
     * Validates that a {@link FluidResource} is lossless across persistence (no transient components stripped by
     * {@link FluidResource#CODEC}) and strictly bounded in NBT depth, byte size, and StreamCodec size so portable
     * tank drops and upgrades always remain safely decodable over the network.
     */
    public static boolean isAcceptableFluid(@Nullable FluidResource resource, HolderLookup.@Nullable Provider registries) {
        if (resource == null || resource.isEmpty()) return false;
        if (resource.isComponentsPatchEmpty()) return true;
        if (hasTransientComponent(resource)) return false;
        var ops = registries != null ? registries.createSerializationContext(NbtOps.INSTANCE) : NbtOps.INSTANCE;
        var encoded = FluidResource.CODEC.encodeStart(ops, resource).result().orElse(null);
        if (encoded == null || !fitsNbtLimits(encoded, MAX_STORED_FLUID_NBT_DEPTH, MAX_STORED_FLUID_NBT_BYTES)) {
            return false;
        }
        var roundTripped = FluidResource.CODEC.parse(ops, encoded).result().orElse(FluidResource.EMPTY);
        if (!resource.equals(roundTripped)) return false;
        if (registries instanceof net.minecraft.core.RegistryAccess regAccess) {
            io.netty.buffer.ByteBuf rawBuf = io.netty.buffer.Unpooled.buffer(64, MAX_STORED_FLUID_NBT_BYTES);
            try {
                var scratch = new RegistryFriendlyByteBuf(rawBuf, regAccess, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
                FluidResource.STREAM_CODEC.encode(scratch, resource);
                if (scratch.readableBytes() > MAX_STORED_FLUID_NBT_BYTES) return false;
            } catch (RuntimeException ignored) {
                return false;
            } finally {
                rawBuf.release();
            }
        }
        return true;
    }

    /** Context-free structural validation for {@code fluid} NBT tags when no RegistryAccess is available (e.g. Recipe.assemble). */
    private static boolean validateFluidTagStructural(net.minecraft.nbt.@Nullable Tag tag) {
        if (!(tag instanceof CompoundTag compound)) return false;
        if (!fitsNbtLimits(compound, MAX_STORED_FLUID_NBT_DEPTH, MAX_STORED_FLUID_NBT_BYTES)) return false;
        for (String key : compound.keySet()) {
            if (!"id".equals(key) && !"components".equals(key)) return false;
        }
        if (!(compound.get("id") instanceof net.minecraft.nbt.StringTag idTag)) return false;
        Identifier fid = Identifier.tryParse(idTag.value());
        if (fid == null || !BuiltInRegistries.FLUID.containsKey(fid)) return false;
        if (BuiltInRegistries.FLUID.getValue(fid) == Fluids.EMPTY) return false;
        if (compound.contains("components") && !(compound.get("components") instanceof CompoundTag)) return false;
        return true;
    }

    /** Strict raw-nibble validation of packed tank ports before any MachinePortMode fallback can hide invalid ordinals. */
    static boolean validPackedTankPorts(int packed) {
        return PortSides.validPackedTankPorts(packed);
    }

    private static boolean isCanonicalBooleanByte(net.minecraft.nbt.@Nullable Tag tag) {
        return tag instanceof ByteTag b && (b.byteValue() == 0 || b.byteValue() == 1);
    }

    private static boolean consumeBytes(int[] remaining, long bytes) {
        if (bytes < 0L || bytes > remaining[0]) return false;
        remaining[0] -= (int) bytes;
        return true;
    }

    private static boolean consumeUtf(int[] remaining, String s) {
        if (2L + s.length() > remaining[0]) return false;
        int len = 2;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            len += (c >= 1 && c <= 0x7F) ? 1 : (c > 0x7FF ? 3 : 2);
            if (len > remaining[0]) return false;
        }
        remaining[0] -= len;
        return true;
    }

    private static boolean measureTag(net.minecraft.nbt.Tag tag, int remainingDepth, int[] remaining) {
        if (remainingDepth < 0) return false;
        if (tag instanceof CompoundTag compound) {
            // Minecraft NbtAccounter.pushDepth() counts every CompoundTag container, including empty ones.
            if (remainingDepth <= 0 || !consumeBytes(remaining, 1)) return false;
            for (String key : compound.keySet()) {
                if (!consumeUtf(remaining, key) || !consumeBytes(remaining, 1)) return false;
                net.minecraft.nbt.Tag child = compound.get(key);
                if (child != null && !measureTag(child, remainingDepth - 1, remaining)) return false;
            }
            return true;
        }
        if (tag instanceof net.minecraft.nbt.ByteArrayTag arr) {
            return consumeBytes(remaining, 4L + arr.size());
        }
        if (tag instanceof net.minecraft.nbt.IntArrayTag arr) {
            return consumeBytes(remaining, 4L + (long) arr.size() * 4L);
        }
        if (tag instanceof net.minecraft.nbt.LongArrayTag arr) {
            return consumeBytes(remaining, 4L + (long) arr.size() * 8L);
        }
        if (tag instanceof net.minecraft.nbt.ListTag list) {
            // Minecraft NbtAccounter.pushDepth() counts every ListTag container, including empty ones.
            if (remainingDepth <= 0 || !consumeBytes(remaining, 5) || list.size() > remaining[0]) return false;
            byte rawType = 0;
            for (int i = 0; i < list.size(); i++) {
                byte elementType = list.get(i).getId();
                if (rawType == 0) {
                    rawType = elementType;
                } else if (rawType != elementType) {
                    rawType = net.minecraft.nbt.Tag.TAG_COMPOUND;
                    break;
                }
            }
            for (int i = 0; i < list.size(); i++) {
                net.minecraft.nbt.Tag element = list.get(i);
                // Mixed ListTags wrap non-compound (and wrapper-shaped compound) elements in CompoundTag("", elem) on wire.
                boolean wrapped = rawType == net.minecraft.nbt.Tag.TAG_COMPOUND
                        && !(element instanceof CompoundTag c && !(c.size() == 1 && c.contains("")));
                if (wrapped && (remainingDepth <= 1 || !consumeBytes(remaining, 4))) return false;
                if (!measureTag(element, remainingDepth - (wrapped ? 2 : 1), remaining)) return false;
            }
            return true;
        }
        if (tag instanceof net.minecraft.nbt.StringTag str) {
            return consumeUtf(remaining, str.value());
        }
        return consumeBytes(remaining, tag.sizeInBytes());
    }

    private static boolean fitsNbtLimits(net.minecraft.nbt.Tag tag, int maxDepth, int maxBytes) {
        int[] remaining = {maxBytes};
        return measureTag(tag, maxDepth, remaining);
    }

    private static boolean hasTransientComponent(FluidResource raw) {
        for (var entry : raw.getComponentsPatch().entrySet()) {
            if (entry.getKey().isTransient()) return true;
        }
        return false;
    }

    private static boolean fitsStreamLimit(FluidResource raw, net.minecraft.core.RegistryAccess registries,
                                           net.neoforged.neoforge.network.connection.ConnectionType connectionType) {
        io.netty.buffer.ByteBuf rawBuf = io.netty.buffer.Unpooled.buffer(64, MAX_DISPLAY_FLUID_NBT_BYTES);
        try {
            var scratch = new RegistryFriendlyByteBuf(rawBuf, registries, connectionType);
            FluidResource.STREAM_CODEC.encode(scratch, raw);
            return scratch.readableBytes() <= MAX_DISPLAY_FLUID_NBT_BYTES;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            rawBuf.release();
        }
    }

    private static FluidResource plainFallbackFluid(FluidResource raw) {
        Component custom = raw.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        if (custom != null) {
            String plain = CustomNames.sanitize(custom.getString());
            if (!plain.isEmpty()) {
                return FluidResource.of(raw.getFluid(), net.minecraft.core.component.DataComponentPatch.builder()
                        .set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal(plain)).build());
            }
        }
        return FluidResource.of(raw.getFluid());
    }

    /**
     * Returns a network-safe display copy of {@code raw} strictly bounded to {@link #MAX_DISPLAY_FLUID_NBT_BYTES}
     * across BOTH persistent NBT ({@link FluidResource#CODEC}, depth <= 16, O(1) array size checks) and actual
     * stream encoding ({@link FluidResource#STREAM_CODEC}, including transient network components). Falls back to
     * the base fluid plus a bounded plain CUSTOM_NAME on any limit violation or codec failure. Never modifies server storage.
     */
    public static FluidResource boundedDisplayFluid(@Nullable FluidResource raw,
                                                    HolderLookup.@Nullable Provider registries) {
        if (raw == null || raw.isEmpty()) return FluidResource.EMPTY;
        if (raw.isComponentsPatchEmpty()) return raw;
        var ops = registries != null ? registries.createSerializationContext(NbtOps.INSTANCE) : NbtOps.INSTANCE;
        var encoded = FluidResource.CODEC.encodeStart(ops, raw).result().orElse(null);
        if (encoded == null || !fitsNbtLimits(encoded, MAX_DISPLAY_FLUID_NBT_DEPTH, MAX_DISPLAY_FLUID_NBT_BYTES)) {
            return plainFallbackFluid(raw);
        }
        if (registries instanceof net.minecraft.core.RegistryAccess regAccess) {
            if (!fitsStreamLimit(raw, regAccess, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE)) {
                return plainFallbackFluid(raw);
            }
        } else if (hasTransientComponent(raw)) {
            return plainFallbackFluid(raw);
        }
        return raw;
    }

    /**
     * Encodes a display {@link FluidResource} into a bounded scratch buffer BEFORE writing to {@code buf},
     * falling back to a safe plain fluid view if any component overflows or throws during stream serialization.
     */
    public static void writeSafeDisplayFluid(RegistryFriendlyByteBuf buf, @Nullable FluidResource displayFluid) {
        FluidResource safe = boundedDisplayFluid(displayFluid, buf.registryAccess());
        if (safe.isEmpty()) {
            buf.writeBoolean(false);
            return;
        }
        if (tryWriteBoundedFluid(buf, safe)) return;
        FluidResource fallback = plainFallbackFluid(safe);
        if (!fallback.equals(safe) && tryWriteBoundedFluid(buf, fallback)) return;
        if (tryWriteBoundedFluid(buf, FluidResource.of(safe.getFluid()))) return;
        buf.writeBoolean(false);
    }

    private static boolean tryWriteBoundedFluid(RegistryFriendlyByteBuf target, FluidResource fluid) {
        io.netty.buffer.ByteBuf rawBuf = io.netty.buffer.Unpooled.buffer(64, MAX_DISPLAY_FLUID_NBT_BYTES);
        try {
            var scratch = new RegistryFriendlyByteBuf(rawBuf, target.registryAccess(), target.getConnectionType());
            FluidResource.STREAM_CODEC.encode(scratch, fluid);
            if (scratch.readableBytes() > MAX_DISPLAY_FLUID_NBT_BYTES) return false;
            target.writeBoolean(true);
            target.writeBytes(scratch);
            return true;
        } catch (RuntimeException ignored) {
            return false;
        } finally {
            rawBuf.release();
        }
    }

    /** Per-instance cached bounded display FluidResource (O(1) reference hit across menu ticks and viewers). */
    public FluidResource cachedDisplayFluid(HolderLookup.@Nullable Provider registries) {
        if (storedAmount <= 0L || storedFluid.isEmpty()) return FluidResource.EMPTY;
        if (storedFluid.isComponentsPatchEmpty()) return storedFluid;
        if (cachedDisplaySource == storedFluid && cachedDisplayRegistries == registries) {
            return cachedDisplayResult;
        }
        FluidResource resolved = boundedDisplayFluid(storedFluid, registries);
        cachedDisplaySource = storedFluid;
        cachedDisplayRegistries = registries;
        cachedDisplayResult = resolved;
        return resolved;
    }

    /** Resolves component-aware display name for a physical fluid (honoring CUSTOM_NAME and FluidType descriptions). */
    public static Component fluidDisplayName(@Nullable FluidResource fluid) {
        if (fluid == null || fluid.isEmpty()) return Component.empty();
        Component custom = fluid.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
        return custom != null ? custom : fluid.getHoverName();
    }

    /** Bounded human-readable ID string of non-SubstanceKey stored content for menu init and S2C sync. */
    public String storedDisplayContentId() {
        if (!storedFluid.isEmpty()) {
            Identifier id = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
            return id == null ? "" : dev.latrox.rematter.network.ChemicalTankPayload.boundedContentId("fluid:" + id);
        }
        if (storedExternalChemical != null) {
            return dev.latrox.rematter.network.ChemicalTankPayload.boundedContentId("chem:" + storedExternalChemical);
        }
        return "";
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeEnum(tier());
        buf.writeEnum(transferMode);
        TankFilter.writeBuf(buf, filter);
        buf.writeBoolean(storedSubstance != null);
        if (storedSubstance != null) CellTransferPayload.writeKey(buf, storedSubstance);
        buf.writeUtf(storedDisplayContentId(), dev.latrox.rematter.network.ChemicalTankPayload.MAX_CONTENT_ID_LENGTH);
        buf.writeVarLong(storedAmount);
        buf.writeBoolean(networkReady);
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
        buf.writeVarInt(packedPortModes());
        writeSafeDisplayFluid(buf, cachedDisplayFluid(buf.registryAccess()));
    }

    @Override public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("ports", PortSides.pack(this::portMode));
        if (locked() || securityMode != SecurityMode.PUBLIC) return tag;
        if (storedAmount > 0L) {
            if (!storedFluid.isEmpty()) {
                Identifier id = BuiltInRegistries.FLUID.getKey(storedFluid.getFluid());
                if (id != null) {
                    tag.putString("fluid_id", id.toString());
                    FluidResource safeFluid = cachedDisplayFluid(registries);
                    if (!safeFluid.isEmpty() && !safeFluid.isComponentsPatchEmpty()) {
                        FluidResource.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), safeFluid)
                                .result().ifPresent(encoded -> tag.put("fluid", encoded));
                    }
                    tag.putLong("amount", storedAmount);
                }
            } else if (storedSubstance != null) {
                tag.putString("sub_id", storedSubstance.id().toString());
                tag.putString("sub_phase", storedSubstance.phase().name().toLowerCase(Locale.ROOT));
                tag.putLong("amount", storedAmount);
            } else if (storedExternalChemical != null) {
                tag.putString("ext_chem", storedExternalChemical.toString());
                tag.putLong("amount", storedAmount);
            }
        }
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
        clearStorageFields();
        long amt = Math.clamp(input.getLongOr("amount", 0L), 0L, capacity());
        if (amt > 0L) {
            var fullFluid = input.read("fluid", FluidResource.CODEC);
            var rawFluid = input.getString("fluid_id");
            var rawExt = input.getString("ext_chem");
            var rawId = input.getString("sub_id");
            var rawPhase = input.getString("sub_phase");
            if (fullFluid.isPresent() && !fullFluid.get().isEmpty()) {
                storedFluid = fullFluid.get();
                storedAmount = amt;
            } else if (rawFluid.isPresent()) {
                Identifier fid = Identifier.tryParse(rawFluid.get());
                if (fid != null && BuiltInRegistries.FLUID.containsKey(fid)) {
                    Fluid fluid = BuiltInRegistries.FLUID.getValue(fid);
                    if (fluid != Fluids.EMPTY) {
                        storedFluid = FluidResource.of(fluid);
                        storedAmount = amt;
                    }
                }
            } else if (rawExt.isPresent() && rawExt.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
                Identifier cid = Identifier.tryParse(rawExt.get());
                if (cid != null) {
                    storedExternalChemical = cid;
                    storedAmount = amt;
                }
            } else if (rawId.isPresent() && rawPhase.isPresent() && rawId.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
                try {
                    storedSubstance = new SubstanceKey(SubstanceId.parse(rawId.get()), Phase.valueOf(rawPhase.get().toUpperCase(Locale.ROOT)));
                    storedAmount = amt;
                } catch (IllegalArgumentException ignored) {
                    clearStorageFields();
                }
            }
        }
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
        if (raw == null || !(raw.get("schema") instanceof IntTag)) return false;
        if (!fitsNbtLimits(raw, MAX_PORTABLE_TANK_NBT_DEPTH, MAX_PORTABLE_TANK_NBT_BYTES)) return false;
        int schema = raw.getIntOr("schema", -1);
        if ((schema != 1 && schema != 2)
                || (schema == 1 && !FIELDS_V1.containsAll(raw.keySet()))
                || (schema == 2 && !FIELDS_V2.containsAll(raw.keySet()))) return false;
        if (raw.contains("owner")) {
            if (!(raw.get("owner") instanceof net.minecraft.nbt.StringTag ownerTag)) return false;
            try { UUID.fromString(ownerTag.value()); }
            catch (IllegalArgumentException invalid) { return false; }
        }
        if (raw.contains("security") && (!(raw.get("security") instanceof net.minecraft.nbt.StringTag secTag)
                || !SecurityMode.validName(secTag.value()))) return false;
        if (raw.contains("mode")) {
            if (!(raw.get("mode") instanceof net.minecraft.nbt.StringTag modeTag)) return false;
            var mode = TransferMode.load(modeTag.value());
            if (!mode.id().equals(modeTag.value())) return false;
        }
        if (raw.contains("void_excess") && !isCanonicalBooleanByte(raw.get("void_excess"))) return false;
        if (raw.contains("custom_name") && (!(raw.get("custom_name") instanceof net.minecraft.nbt.StringTag nameTag)
                || nameTag.value().isEmpty())) return false;
        if (TankFilter.readNbtStrict(raw) == null) return false;
        if (raw.contains("ports")) {
            if (!(raw.get("ports") instanceof IntTag) || !validPackedTankPorts(raw.getIntOr("ports", -1))) return false;
        }
        if (raw.contains("slots")) return false; // Portable tank items must never carry hidden container slot items.

        boolean hasSub = raw.contains("sub_id") || raw.contains("sub_phase");
        boolean hasFluid = raw.contains("fluid");
        boolean hasExt = raw.contains("ext_chem");
        int storageModes = (hasSub ? 1 : 0) + (hasFluid ? 1 : 0) + (hasExt ? 1 : 0);
        if (storageModes > 1) return false;
        if (storageModes > 0 || raw.contains("amount")) {
            if (storageModes == 0 || !(raw.get("amount") instanceof LongTag)) return false;
            long amt = raw.getLongOr("amount", -1L);
            if (amt <= 0L || amt > sourceTier.capacity() || amt > targetCapacity) return false;
            if (hasFluid) {
                if (!validateFluidTagStructural(raw.get("fluid"))) return false;
                if (registries != null) {
                    var ops = registries.createSerializationContext(NbtOps.INSTANCE);
                    var parsed = FluidResource.CODEC.parse(ops, raw.get("fluid")).result().orElse(FluidResource.EMPTY);
                    if (parsed.isEmpty() || !isAcceptableFluid(parsed, registries)) return false;
                }
            } else if (hasSub) {
                if (!(raw.get("sub_id") instanceof net.minecraft.nbt.StringTag sidTag)
                        || !(raw.get("sub_phase") instanceof net.minecraft.nbt.StringTag spTag)) return false;
                if (sidTag.value().length() > CellPartitionData.MAX_ID_LENGTH) return false;
                try {
                    Phase p = Phase.valueOf(spTag.value().toUpperCase(Locale.ROOT));
                    if (p == Phase.SOLID) return false;
                    var key = new SubstanceKey(SubstanceId.parse(sidTag.value()), p);
                    if (ReservedSubstances.reserved(key)) return false;
                } catch (IllegalArgumentException invalid) { return false; }
            } else if (hasExt) {
                if (!(raw.get("ext_chem") instanceof net.minecraft.nbt.StringTag cidTag)) return false;
                String rawCid = cidTag.value();
                if (rawCid.isEmpty() || rawCid.length() > CellPartitionData.MAX_ID_LENGTH) return false;
                Identifier cid = Identifier.tryParse(rawCid);
                if (cid == null || cid.toString().length() > CellPartitionData.MAX_ID_LENGTH
                        || !GasExternalBridge.isValidExternalChemical(cid)) return false;
            }
        }
        return true;
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (unsupportedData != null) { output.store(RAW, unsupportedData); return; }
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
        if (storedAmount > 0L) {
            if (!storedFluid.isEmpty()) {
                output.store("fluid", FluidResource.CODEC, storedFluid);
                output.putLong("amount", storedAmount);
            } else if (storedSubstance != null) {
                output.putString("sub_id", storedSubstance.id().toString());
                output.putString("sub_phase", storedSubstance.phase().name().toLowerCase(Locale.ROOT));
                output.putLong("amount", storedAmount);
            } else if (storedExternalChemical != null) {
                output.putString("ext_chem", storedExternalChemical.toString());
                output.putLong("amount", storedAmount);
            }
        }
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
        clearStorageFields();
        items.replaceAll(s -> ItemStack.EMPTY);
        portModes.clear();
        portModes.putAll(defaultPortModes());
        networkReady = false;

        var raw = input.read(RAW).orElseGet(CompoundTag::new);
        unsupportedData = raw;
        if (!(raw.get("schema") instanceof IntTag)) return;
        int schema = raw.getIntOr("schema", -1);
        if ((schema != 1 && schema != 2)
                || (schema == 1 && !FIELDS_V1.containsAll(raw.keySet()))
                || (schema == 2 && !FIELDS_V2.containsAll(raw.keySet()))) return;

        UUID loadedOwner = null;
        if (raw.contains("owner")) {
            try { loadedOwner = UUID.fromString(raw.getStringOr("owner", "")); }
            catch (IllegalArgumentException invalid) { return; }
        }
        if (raw.contains("security") && !SecurityMode.validName(raw.getStringOr("security", ""))) return;
        var mode = TransferMode.load(raw.getStringOr("mode", "buffer"));
        if (raw.contains("mode") && !mode.id().equals(raw.getStringOr("mode", ""))) return;
        if (raw.contains("void_excess") && !isCanonicalBooleanByte(raw.get("void_excess"))) return;
        boolean loadedVoidExcess = raw.getBooleanOr("void_excess", false);
        if (raw.contains("custom_name") && raw.getString("custom_name").isEmpty()) return;

        TankFilter loadedFilter = TankFilter.readNbtStrict(raw);
        if (loadedFilter == null) return;

        EnumMap<MachinePortMode.Side, MachinePortMode> loadedPorts = defaultPortModes();
        if (raw.contains("ports")) {
            if (!(raw.get("ports") instanceof IntTag) || !validPackedTankPorts(raw.getIntOr("ports", -1))) return;
            int packed = raw.getIntOr("ports", -1);
            for (var side : MachinePortMode.Side.values()) {
                if (side == MachinePortMode.Side.FRONT) continue;
                loadedPorts.put(side, PortSides.unpack(packed, side));
            }
        }

        List<ItemStack> loadedSlots = List.of(ItemStack.EMPTY, ItemStack.EMPTY);
        if (raw.contains("slots")) {
            var decoded = input.read("slots", ItemStack.OPTIONAL_CODEC.listOf());
            if (decoded.isEmpty() || decoded.get().size() != SLOT_COUNT) return;
            for (var st : decoded.get()) {
                if (!st.isEmpty() && st.getCount() != 1) return;
            }
            loadedSlots = decoded.get();
        }

        boolean hasSub = raw.contains("sub_id") || raw.contains("sub_phase");
        boolean hasFluid = raw.contains("fluid");
        boolean hasExt = raw.contains("ext_chem");
        int storageModes = (hasSub ? 1 : 0) + (hasFluid ? 1 : 0) + (hasExt ? 1 : 0);
        if (storageModes > 1) return;

        FluidResource loadedFluid = FluidResource.EMPTY;
        SubstanceKey loadedSub = null;
        Identifier loadedExt = null;
        long loadedAmt = raw.getLongOr("amount", 0L);

        if (storageModes > 0 || raw.contains("amount")) {
            if (storageModes == 0 || !(raw.get("amount") instanceof LongTag) || loadedAmt <= 0L || loadedAmt > capacity()) return;
            if (hasFluid) {
                loadedFluid = input.read("fluid", FluidResource.CODEC).orElse(FluidResource.EMPTY);
                if (loadedFluid.isEmpty()) return;
            } else if (hasSub) {
                loadedSub = readKey(input, "sub_id", "sub_phase");
                if (loadedSub == null) return;
            } else if (hasExt) {
                String rawCid = raw.getStringOr("ext_chem", "");
                if (rawCid.isEmpty() || rawCid.length() > CellPartitionData.MAX_ID_LENGTH) return;
                loadedExt = Identifier.tryParse(rawCid);
                if (loadedExt == null || loadedExt.toString().length() > CellPartitionData.MAX_ID_LENGTH
                        || !GasExternalBridge.isValidExternalChemical(loadedExt)) return;
            }
        }

        unsupportedData = null;
        owner = loadedOwner;
        securityMode = raw.getString("security").map(SecurityMode::load).orElse(SecurityMode.PUBLIC);
        customName = CustomNames.sanitize(raw.getStringOr("custom_name", ""));
        transferMode = mode;
        voidExcess = loadedVoidExcess;
        filter = loadedFilter;
        portModes.clear();
        portModes.putAll(loadedPorts);
        storedFluid = loadedFluid;
        storedSubstance = loadedSub;
        storedExternalChemical = loadedExt;
        storedAmount = loadedAmt;
        for (int i = 0; i < SLOT_COUNT; i++) items.set(i, loadedSlots.get(i));
        if (level instanceof ServerLevel) touchTopology();
    }

    private static @Nullable SubstanceKey readKey(ValueInput input, String idKey, String phaseKey) {
        var rawId = input.getString(idKey);
        var rawPhase = input.getString(phaseKey);
        if (rawId.isPresent() && rawPhase.isPresent() && rawId.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
            try {
                Phase p = Phase.valueOf(rawPhase.get().toUpperCase(Locale.ROOT));
                if (p == Phase.SOLID) return null;
                var key = new SubstanceKey(SubstanceId.parse(rawId.get()), p);
                return ReservedSubstances.reserved(key) ? null : key;
            } catch (IllegalArgumentException ignored) { return null; }
        }
        return null;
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
        if (locked() || Transaction.getCurrentOpenedTransaction() != null) return ItemStack.EMPTY;
        var res = net.minecraft.world.ContainerHelper.removeItem(items, slot, amount);
        if (!res.isEmpty()) setChanged();
        return res;
    }

    @Override public ItemStack removeItemNoUpdate(int slot) {
        return locked() || Transaction.getCurrentOpenedTransaction() != null
                ? ItemStack.EMPTY : net.minecraft.world.ContainerHelper.takeItem(items, slot);
    }

    @Override public void setItem(int slot, ItemStack stack) {
        if (locked() || Transaction.getCurrentOpenedTransaction() != null) return;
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
                && (Transaction.getCurrentOpenedTransaction() != null || isContainerItem(stack));
    }

    /** Manual GUI container slots only; block Vanilla hoppers from pulling/pushing items across security boundaries. */
    @Override public int[] getSlotsForFace(Direction side) { return NO_AUTOMATION_SLOTS; }
    @Override public boolean canPlaceItemThroughFace(int slot, ItemStack stack, @Nullable Direction side) { return false; }
    @Override public boolean canTakeItemThroughFace(int slot, ItemStack stack, Direction side) { return false; }

    @Override public int getMaxStackSize() { return 1; }

    @Override public void clearContent() {
        if (!locked() && Transaction.getCurrentOpenedTransaction() == null) {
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
