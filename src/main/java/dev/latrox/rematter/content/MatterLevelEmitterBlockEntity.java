package dev.latrox.rematter.content;

import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.CellTransferPayload;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.Container;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.common.util.FakePlayer;
import org.jspecify.annotations.Nullable;

/** Evaluates Matter Network stock, FE %, Primal reserve, or stalled machines with optional hysteresis and drives directional redstone power. */
public final class MatterLevelEmitterBlockEntity extends BlockEntity implements MenuProvider {
    public static final long MAX_THRESHOLD = 1_000_000_000_000L;
    public static final long DEFAULT_THRESHOLD = 1_000L;
    private static final MapCodec<CompoundTag> RAW = MapCodec.assumeMapUnsafe(CompoundTag.CODEC);

    public enum SensorMode {
        SUBSTANCE("substance"),
        ENERGY_PERCENT("energy_percent"),
        PRIMAL_STOCK("primal_stock"),
        STALLED_MACHINES("stalled_machines"),
        FLUID_LEVEL("fluid_level"),
        GAS_LEVEL("gas_level");

        private final String id;
        SensorMode(String id) { this.id = id; }
        public String id() { return id; }
        public SensorMode next() { var v = values(); return v[(ordinal() + 1) % v.length]; }
        public static @Nullable SensorMode tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            for (var v : values()) {
                if (v.id.equalsIgnoreCase(raw) || v.name().equalsIgnoreCase(raw)) return v;
            }
            return null;
        }
        public static SensorMode load(String raw) {
            SensorMode parsed = tryLoad(raw);
            return parsed != null ? parsed : SUBSTANCE;
        }
        public long maxThreshold() {
            return this == ENERGY_PERCENT ? 100L : MAX_THRESHOLD;
        }

        public static boolean evaluateThreshold(long observed, long threshold, boolean emitWhenBelow,
                                                boolean hysteresisEnabled, long resetThreshold, boolean currentlyEmitting) {
            if (!hysteresisEnabled) {
                return emitWhenBelow ? observed < threshold : observed >= threshold;
            }
            if (emitWhenBelow) {
                long offAt = Math.max(threshold, resetThreshold);
                if (offAt <= threshold) return observed < threshold;
                return currentlyEmitting ? observed < offAt : observed < threshold;
            }
            long offAt = Math.min(threshold, resetThreshold);
            if (offAt >= threshold) return observed >= threshold;
            return currentlyEmitting ? observed >= offAt : observed >= threshold;
        }
    }

    private @Nullable UUID owner;
    private String customName = "";
    private SensorMode sensorMode = SensorMode.SUBSTANCE;
    private @Nullable SubstanceKey target;
    private @Nullable Identifier resourceFilter;
    private @Nullable Tag invalidResourceFilterTag;
    private long threshold = DEFAULT_THRESHOLD;
    private boolean emitWhenBelow;
    private boolean hysteresisEnabled;
    private long resetThreshold;
    private boolean latchedEmit;
    private long observedStock;
    private boolean networkReady;
    private @Nullable MachineMatterNetwork cachedNetwork;
    private @Nullable MatterNetworkInventory.AmountObservation stockObservation;

    public MatterLevelEmitterBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.MATTER_LEVEL_EMITTER_ENTITY.get(), pos, state);
    }

    public @Nullable UUID owner() { return owner; }
    public String customName() { return customName; }
    public void setCustomName(String next) {
        String clean = CustomNames.sanitize(next);
        if (customName.equals(clean)) return;
        customName = clean;
        setChanged();
    }
    public SensorMode sensorMode() { return sensorMode; }
    public @Nullable SubstanceKey target() { return target; }
    public @Nullable Identifier resourceFilter() { return resourceFilter; }
    public boolean hasInvalidResourceFilter() { return invalidResourceFilterTag != null; }
    public long threshold() { return threshold; }
    public boolean emitWhenBelow() { return emitWhenBelow; }
    public boolean hysteresisEnabled() { return hysteresisEnabled; }
    public long resetThreshold() { return resetThreshold; }
    public long observedStock() { return observedStock; }
    public boolean networkReady() { return networkReady; }
    public boolean emitting() { return getBlockState().getValue(MatterLevelEmitterBlock.ACTIVE); }

    boolean networkLive() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved() || owner == null) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    List<Direction> connectionSides() {
        return List.of(Direction.DOWN, getBlockState().getValue(MatterLevelEmitterBlock.FACING).getOpposite());
    }

    void cacheNetwork(@Nullable MachineMatterNetwork network) {
        if (cachedNetwork != network) stockObservation = null;
        cachedNetwork = network;
    }

    MachineMatterNetwork matterNetwork(boolean deep) {
        if (cachedNetwork == null || !cachedNetwork.current(this, deep)) {
            cacheNetwork(MachineMatterNetwork.discover(this));
        }
        return cachedNetwork;
    }

    private SecurityMode securityMode = SecurityMode.PUBLIC;

    public SecurityMode securityMode() { return securityMode; }

    public boolean canManageSecurity(Player player) { return MachineAccess.canManage(owner, player); }

    public boolean setSecurityMode(Player player, SecurityMode next) {
        if (!networkLive() || player.isSpectator() || !canManageSecurity(player) || next == null) return false;
        if (securityMode == next) return true;
        securityMode = next;
        stockObservation = null;
        cacheNetwork(null);
        setChanged();
        touchTopology();
        refreshOutputNow();
        return true;
    }

    public boolean cycleSecurityMode(Player player, boolean forward) {
        return setSecurityMode(player, forward ? securityMode.next() : securityMode.previous());
    }

    public boolean canRemove(Player player) {
        return canAccess(player);
    }

    public boolean canAccess(Player player) {
        return MachineAccess.allows(level, owner, securityMode, player);
    }

    public boolean stillValid(Player player) {
        return canAccess(player) && Container.stillValidBlockEntity(this, player);
    }

    public void placedBy(@Nullable LivingEntity placer) {
        placedBy(placer, net.minecraft.world.item.ItemStack.EMPTY);
    }

    public void placedBy(@Nullable LivingEntity placer, net.minecraft.world.item.ItemStack stack) {
        if (securityMode == SecurityMode.PUBLIC) {
            securityMode = MachineAccess.placementDefault(level, placer);
        }
        String fromItem = CustomNames.fromStack(stack);
        if (!fromItem.isEmpty()) {
            customName = fromItem;
            setChanged();
        }
        assignOwner(placer instanceof Player player && !(player instanceof FakePlayer) ? player.getUUID() : null);
    }

    public boolean interact(Player player) {
        if (owner == null && !(player instanceof FakePlayer) && !player.isSpectator()) assignOwner(player.getUUID());
        boolean allowed = canAccess(player);
        if (!allowed && !player.level().isClientSide()) player.sendSystemMessage(Component.translatable("message.rematter.private_machine"));
        return allowed;
    }

    private void assignOwner(@Nullable UUID next) {
        if (Objects.equals(owner, next)) return;
        owner = next;
        cacheNetwork(null);
        setChanged();
        touchTopology();
    }

    public void afterRotation(ServerLevel server, Direction previousFacing) {
        cacheNetwork(null);
        setChanged();
        touchTopology();
        if (getBlockState().getBlock() instanceof MatterLevelEmitterBlock emitterBlock) {
            emitterBlock.notifySignalTarget(server, worldPosition, previousFacing);
            emitterBlock.notifySignalTarget(server, worldPosition, getBlockState().getValue(MatterLevelEmitterBlock.FACING));
        }
        refreshOutputNow();
    }

    private void touchTopology() {
        if (level instanceof ServerLevel server) {
            ChunkRevisions.touchLoaded(server, worldPosition);
            MatterCableBlock.refreshLoadedAround(server, worldPosition);
            TransportPipeBlock.refreshAround(server, worldPosition);
        }
    }

    public void configure(@Nullable SubstanceKey nextTarget, long nextThreshold, boolean nextEmitBelow) {
        configure(sensorMode, nextTarget, nextThreshold, nextEmitBelow, hysteresisEnabled, resetThreshold, resourceFilter);
    }

    public void configure(SensorMode nextMode, @Nullable SubstanceKey nextTarget, long nextThreshold,
                          boolean nextEmitBelow, boolean nextHysteresis, long nextResetThreshold) {
        configure(nextMode, nextTarget, nextThreshold, nextEmitBelow, nextHysteresis, nextResetThreshold, resourceFilter);
    }

    public void configure(SensorMode nextMode, @Nullable SubstanceKey nextTarget, long nextThreshold,
                          boolean nextEmitBelow, boolean nextHysteresis, long nextResetThreshold,
                          @Nullable Identifier nextResourceFilter) {
        SensorMode resolvedMode = nextMode == null ? SensorMode.SUBSTANCE : nextMode;
        long max = resolvedMode.maxThreshold();
        long clamped = Math.clamp(nextThreshold, 0L, max);
        long clampedReset = Math.clamp(nextResetThreshold, 0L, max);
        if (nextTarget != null && nextTarget.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        if (nextResourceFilter != null && nextResourceFilter.toString().length() > CellPartitionData.MAX_ID_LENGTH) return;
        Identifier cleanFilter = nextResourceFilter;
        if (sensorMode == resolvedMode && Objects.equals(target, nextTarget) && Objects.equals(resourceFilter, cleanFilter)
                && invalidResourceFilterTag == null
                && threshold == clamped && emitWhenBelow == nextEmitBelow && hysteresisEnabled == nextHysteresis
                && resetThreshold == clampedReset) return;
        sensorMode = resolvedMode;
        target = nextTarget;
        resourceFilter = cleanFilter;
        invalidResourceFilterTag = null;
        threshold = clamped;
        emitWhenBelow = nextEmitBelow;
        hysteresisEnabled = nextHysteresis;
        resetThreshold = clampedReset;
        if (!hysteresisEnabled) latchedEmit = false;
        setChanged();
        refreshOutputNow();
    }

    private boolean loadedOnServer() {
        if (!(level instanceof ServerLevel server) || !server.getServer().isSameThread() || isRemoved()) return false;
        var chunk = server.getChunkSource().getChunkNow(worldPosition.getX() >> 4, worldPosition.getZ() >> 4);
        return chunk != null && chunk.getBlockEntity(worldPosition) == this;
    }

    /** Side-effect-free pre-validation so failed card pastes never claim an unowned Level Emitter. */
    public boolean canApplyCopiedSetup(Player player, ConfigurationCardData.EmitterSetup setup, int applyMask, boolean allowSecurity) {
        if (!loadedOnServer() || player.isSpectator() || !canAccess(player) || !stillValid(player)) return false;
        boolean applyMode = (applyMask & ConfigurationCardData.MASK_MODE) != 0;
        boolean applyFilter = (applyMask & ConfigurationCardData.MASK_FILTER) != 0;
        boolean applyRedstone = (applyMask & ConfigurationCardData.MASK_REDSTONE) != 0;
        boolean applyThresholds = (applyMask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        boolean applySecurity = (applyMask & ConfigurationCardData.MASK_SECURITY) != 0;
        boolean anyNonSecurity = applyMode || applyFilter || applyRedstone || applyThresholds;
        boolean canApplySecurity = applySecurity && allowSecurity && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner);
        if (!anyNonSecurity) return canApplySecurity;
        SensorMode nextMode = applyMode ? setup.sensorMode() : sensorMode;
        long nextMax = nextMode.maxThreshold();
        if (!applyThresholds && (threshold > nextMax || resetThreshold > nextMax)) return false;
        if (applyThresholds && !applyMode && (setup.threshold() > nextMax || setup.resetThreshold() > nextMax)) return false;
        if (applyFilter) {
            if (setup.target() != null && setup.target().id().toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
            if (setup.resourceFilter() != null && setup.resourceFilter().toString().length() > CellPartitionData.MAX_ID_LENGTH) return false;
        }
        return true;
    }

    /**
     * Atomically applies a masked Configuration Card setup while preserving all deselected fields
     * (including any preserved {@code invalidResourceFilterTag}) and rejecting incompatible mode/threshold combinations.
     */
    public boolean applyCopiedSetup(Player player, ConfigurationCardData.EmitterSetup setup, int applyMask, boolean allowSecurity) {
        if (!networkLive() || !canApplyCopiedSetup(player, setup, applyMask, allowSecurity)) return false;
        boolean applyMode = (applyMask & ConfigurationCardData.MASK_MODE) != 0;
        boolean applyFilter = (applyMask & ConfigurationCardData.MASK_FILTER) != 0;
        boolean applyRedstone = (applyMask & ConfigurationCardData.MASK_REDSTONE) != 0;
        boolean applyThresholds = (applyMask & ConfigurationCardData.MASK_THRESHOLDS) != 0;
        boolean applySecurity = (applyMask & ConfigurationCardData.MASK_SECURITY) != 0;
        boolean anyNonSecurity = applyMode || applyFilter || applyRedstone || applyThresholds;
        boolean canApplySecurity = applySecurity && allowSecurity && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner);
        if (!anyNonSecurity) {
            return setSecurityMode(player, setup.securityMode());
        }
        SensorMode nextMode = applyMode ? setup.sensorMode() : sensorMode;
        long nextMax = nextMode.maxThreshold();
        SubstanceKey nextTarget = applyFilter ? setup.target() : target;
        Identifier nextResourceFilter = applyFilter ? setup.resourceFilter() : resourceFilter;
        boolean nextEmitBelow = applyMode ? setup.emitWhenBelow() : emitWhenBelow;
        boolean nextHysteresis = applyRedstone ? setup.hysteresisEnabled() : hysteresisEnabled;
        long nextThreshold = applyThresholds ? Math.clamp(setup.threshold(), 0L, nextMax) : threshold;
        long nextReset = applyThresholds ? Math.clamp(setup.resetThreshold(), 0L, nextMax) : resetThreshold;

        sensorMode = nextMode;
        emitWhenBelow = nextEmitBelow;
        if (applyFilter) {
            target = nextTarget;
            resourceFilter = nextResourceFilter;
            invalidResourceFilterTag = null;
        }
        hysteresisEnabled = nextHysteresis;
        if (!hysteresisEnabled) latchedEmit = false;
        threshold = nextThreshold;
        resetThreshold = nextReset;
        if (canApplySecurity) {
            setSecurityMode(player, setup.securityMode());
        }
        setChanged();
        refreshOutputNow();
        return true;
    }

    public void serverTick() {
        if (!networkLive()) {
            networkReady = false;
            observedStock = 0L;
            updateActiveState(false);
            return;
        }
        refreshOutputNow();
    }

    public void refreshOutputNow() {
        if (!(level instanceof ServerLevel)) return;
        boolean shouldEmit = evaluateCondition();
        latchedEmit = shouldEmit;
        updateActiveState(shouldEmit);
    }

    public static boolean evaluateThreshold(long observed, long threshold, boolean emitWhenBelow,
                                            boolean hysteresisEnabled, long resetThreshold, boolean currentlyEmitting) {
        return SensorMode.evaluateThreshold(observed, threshold, emitWhenBelow, hysteresisEnabled, resetThreshold, currentlyEmitting);
    }

    private boolean evaluateCondition() {
        if (!networkLive()) {
            networkReady = false;
            observedStock = 0L;
            return false;
        }
        var network = matterNetwork(false);
        switch (sensorMode) {
            case ENERGY_PERCENT -> {
                networkReady = network.managementAvailable();
                if (!networkReady) {
                    observedStock = 0L;
                    return false;
                }
                var energy = TerminalMonitorCollector.collectEnergy(network, null, securityMode);
                observedStock = MatterMonitorWall.safePercent(energy.stored(), energy.capacity());
            }
            case PRIMAL_STOCK -> {
                networkReady = network.managementAvailable();
                if (!networkReady) {
                    observedStock = 0L;
                    return false;
                }
                observedStock = network.primalAmount(securityMode);
            }
            case STALLED_MACHINES -> {
                networkReady = network.managementAvailable();
                if (!networkReady) {
                    observedStock = 0L;
                    return false;
                }
                long count = 0L;
                for (var worker : network.workers()) {
                    if (!MachineMatterNetwork.visible(securityMode, worker.securityMode())) continue;
                    if (TerminalMonitorCollector.isStalledStatus(worker.work().status)) count++;
                }
                observedStock = count;
            }
            case FLUID_LEVEL -> {
                if (!(level instanceof ServerLevel server) || invalidResourceFilterTag != null) {
                    networkReady = false;
                    observedStock = 0L;
                    return false;
                }
                var ctx = new PipeNetwork.AccessContext(owner, securityMode);
                var m = PipeNetwork.measureFluidFromSides(server, worldPosition, connectionSides(), ctx, resourceFilter);
                networkReady = m.ready();
                if (!networkReady) {
                    observedStock = 0L;
                    return false;
                }
                observedStock = m.amount();
            }
            case GAS_LEVEL -> {
                if (!(level instanceof ServerLevel server) || invalidResourceFilterTag != null) {
                    networkReady = false;
                    observedStock = 0L;
                    return false;
                }
                var ctx = new PipeNetwork.AccessContext(owner, securityMode);
                var m = PipeNetwork.measureGasFromSides(server, worldPosition, connectionSides(), ctx, resourceFilter);
                networkReady = m.ready();
                if (!networkReady) {
                    observedStock = 0L;
                    return false;
                }
                observedStock = m.amount();
            }
            case SUBSTANCE -> {
                if (target == null) {
                    networkReady = network.telemetryInventory(securityMode) != null;
                    observedStock = 0L;
                    return false;
                }
                if (ReservedSubstances.reserved(target)) {
                    networkReady = network.managementAvailable();
                    if (!networkReady) {
                        observedStock = 0L;
                        return false;
                    }
                    observedStock = network.primalAmount(securityMode);
                } else {
                    var inv = network.telemetryInventory(securityMode);
                    networkReady = inv != null;
                    if (inv == null) {
                        observedStock = 0L;
                        return false;
                    }
                    if (stockObservation == null || !stockObservation.matches(inv, target)) {
                        stockObservation = inv.observeAmount(target);
                    }
                    observedStock = stockObservation.amount();
                }
            }
        }
        return evaluateThreshold(observedStock, threshold, emitWhenBelow, hysteresisEnabled, resetThreshold, emitting() || latchedEmit);
    }

    private void updateActiveState(boolean active) {
        if (!(level instanceof ServerLevel server)) return;
        BlockState state = getBlockState();
        if (state.getValue(MatterLevelEmitterBlock.ACTIVE) != active) {
            Direction facing = state.getValue(MatterLevelEmitterBlock.FACING);
            server.setBlock(worldPosition, state.setValue(MatterLevelEmitterBlock.ACTIVE, active), Block.UPDATE_ALL);
            if (state.getBlock() instanceof MatterLevelEmitterBlock emitterBlock) {
                emitterBlock.notifySignalTarget(server, worldPosition, facing);
            }
        }
    }

    public void writeMenuInit(RegistryFriendlyByteBuf buf) {
        buf.writeBlockPos(worldPosition);
        buf.writeEnum(sensorMode);
        buf.writeBoolean(target != null);
        if (target != null) CellTransferPayload.writeKey(buf, target);
        buf.writeVarLong(threshold);
        buf.writeBoolean(emitWhenBelow);
        buf.writeBoolean(hysteresisEnabled);
        buf.writeVarLong(resetThreshold);
        buf.writeVarLong(observedStock);
        buf.writeBoolean(networkReady);
        buf.writeBoolean(emitting());
        buf.writeUtf(customName, CustomNames.MAX_LENGTH);
        buf.writeBoolean(resourceFilter != null);
        if (resourceFilter != null) buf.writeUtf(resourceFilter.toString(), CellPartitionData.MAX_ID_LENGTH);
    }

    @Override public void setRemoved() {
        cacheNetwork(null);
        if (level instanceof ServerLevel server) ChunkRevisions.touchLoaded(server, worldPosition);
        super.setRemoved();
    }

    @Override protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        output.putInt("schema", 1);
        if (owner != null) output.putString("owner", owner.toString());
        if (securityMode != SecurityMode.PUBLIC) output.putString("security", securityMode.getSerializedName());
        if (!customName.isEmpty()) output.putString("custom_name", customName);
        if (sensorMode != SensorMode.SUBSTANCE) output.putString("sensor_mode", sensorMode.id());
        if (target != null) {
            output.putString("target_id", target.id().toString());
            output.putString("target_phase", target.phase().name().toLowerCase(Locale.ROOT));
        }
        if (resourceFilter != null) {
            output.putString("resource_filter", resourceFilter.toString());
        } else if (invalidResourceFilterTag != null) {
            output.store("resource_filter", ExtraCodecs.NBT, invalidResourceFilterTag.copy());
        }
        output.putLong("threshold", threshold);
        output.putBoolean("emit_below", emitWhenBelow);
        if (hysteresisEnabled) {
            output.putBoolean("hysteresis", true);
            output.putLong("reset_threshold", resetThreshold);
            output.putBoolean("latched_emit", latchedEmit);
        } else if (resetThreshold != 0L) {
            output.putLong("reset_threshold", resetThreshold);
        }
    }

    @Override protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        cacheNetwork(null);
        owner = null;
        securityMode = SecurityMode.PUBLIC;
        customName = "";
        sensorMode = SensorMode.SUBSTANCE;
        target = null;
        resourceFilter = null;
        invalidResourceFilterTag = null;
        threshold = DEFAULT_THRESHOLD;
        emitWhenBelow = false;
        hysteresisEnabled = false;
        resetThreshold = 0L;
        latchedEmit = false;
        observedStock = 0L;
        networkReady = false;
        if (input.getIntOr("schema", -1) != 1) return;
        input.getString("owner").ifPresent(raw -> {
            try { owner = UUID.fromString(raw); } catch (IllegalArgumentException ignored) { owner = null; }
        });
        securityMode = input.getString("security").filter(SecurityMode::validName).map(SecurityMode::load).orElse(SecurityMode.PUBLIC);
        customName = CustomNames.sanitize(input.getStringOr("custom_name", ""));
        sensorMode = SensorMode.load(input.getStringOr("sensor_mode", "substance"));
        var rawId = input.getString("target_id");
        var rawPhase = input.getString("target_phase");
        if (rawId.isPresent() && rawPhase.isPresent() && rawId.get().length() <= CellPartitionData.MAX_ID_LENGTH) {
            try {
                var parsedTarget = new SubstanceKey(SubstanceId.parse(rawId.get()), Phase.valueOf(rawPhase.get().toUpperCase(Locale.ROOT)));
                if (parsedTarget.id().toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    target = parsedTarget;
                }
            } catch (IllegalArgumentException ignored) {
                target = null;
            }
        }
        var rawTag = input.read(RAW).orElseGet(CompoundTag::new);
        if (rawTag.contains("resource_filter")) {
            Tag rf = rawTag.get("resource_filter");
            if (rf instanceof StringTag) {
                String raw = rawTag.getStringOr("resource_filter", "");
                Identifier parsed = raw.length() <= CellPartitionData.MAX_ID_LENGTH ? Identifier.tryParse(raw) : null;
                if (parsed != null && parsed.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    resourceFilter = parsed;
                } else {
                    invalidResourceFilterTag = rf.copy();
                }
            } else if (rf != null) {
                invalidResourceFilterTag = rf.copy();
            }
        }
        long max = sensorMode.maxThreshold();
        threshold = Math.clamp(input.getLongOr("threshold", DEFAULT_THRESHOLD), 0L, max);
        emitWhenBelow = input.getBooleanOr("emit_below", false);
        hysteresisEnabled = input.getBooleanOr("hysteresis", false);
        resetThreshold = Math.clamp(input.getLongOr("reset_threshold", 0L), 0L, max);
        latchedEmit = input.getBooleanOr("latched_emit", false);
        if (level instanceof ServerLevel) touchTopology();
    }

    @Override public Component getDisplayName() {
        return CustomNames.displayName(customName, "block.rematter.matter_level_emitter");
    }

    @Override public @Nullable AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
        return canAccess(player) ? new MatterLevelEmitterMenu(id, inventory, this) : null;
    }
}
