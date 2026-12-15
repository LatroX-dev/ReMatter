package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeTier;
import io.netty.buffer.ByteBuf;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.jspecify.annotations.Nullable;

/**
 * Portable setup stored on a Configuration Card for copy/paste across compatible ReMatter devices,
 * pipe connectors, cell filters, monitor targets, and Entangled Link pairing.
 * Includes a 6-bit {@code apply_mask} controlling which sections are stamped on paste.
 */
public final class ConfigurationCardData {
    public static final int SCHEMA = 1;
    public static final int MASK_SIDES = 1 << 0;
    public static final int MASK_MODE = 1 << 1;
    public static final int MASK_FILTER = 1 << 2;
    public static final int MASK_REDSTONE = 1 << 3;
    public static final int MASK_SECURITY = 1 << 4;
    public static final int MASK_THRESHOLDS = 1 << 5;
    public static final int MASK_ALL = MASK_SIDES | MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_SECURITY | MASK_THRESHOLDS;

    public static final Codec<ConfigurationCardData> CODEC = CompoundTag.CODEC.xmap(ConfigurationCardData::new, ConfigurationCardData::copyTag);
    public static final StreamCodec<ByteBuf, ConfigurationCardData> STREAM_CODEC = ByteBufCodecs.COMPOUND_TAG.map(ConfigurationCardData::new, ConfigurationCardData::copyTag);
    public static final Supplier<DataComponentType<ConfigurationCardData>> TYPE = () -> Registration.TYPE.get();

    private static final class Registration {
        private static final DeferredRegister.DataComponents COMPONENTS =
                DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, ReMatter.MOD_ID);
        private static final Supplier<DataComponentType<ConfigurationCardData>> TYPE =
                COMPONENTS.registerComponentType("configuration_card",
                        builder -> builder.persistent(CODEC).networkSynchronized(STREAM_CODEC));
    }

    public static void register(IEventBus bus) { Registration.COMPONENTS.register(bus); }

    public record LinkOrigin(ResourceKey<Level> dimension, BlockPos pos, boolean dimensional) {
        public LinkOrigin(ResourceKey<Level> dimension, BlockPos pos) { this(dimension, pos, false); }
        public LinkOrigin {
            Objects.requireNonNull(dimension);
            pos = pos.immutable();
        }
    }

    public record MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                               boolean running, boolean repeat, boolean automation, boolean networkJobs,
                               String selection, MachineSettings settings, MachineSoundLevel soundLevel,
                               @Nullable IndustrialBlueprint blueprint, boolean structurePreview, boolean autoEject,
                               OreProcessing.LeachingMode leachingMode, @Nullable SecurityMode securityMode) {
        public MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                            boolean running, boolean repeat, boolean automation, boolean networkJobs,
                            String selection, MachineSettings settings, MachineSoundLevel soundLevel,
                            @Nullable IndustrialBlueprint blueprint, boolean structurePreview, boolean autoEject,
                            OreProcessing.LeachingMode leachingMode) {
            this(sourceKind, packedPorts, redstoneMode, running, repeat, automation, networkJobs, selection, settings,
                    soundLevel, blueprint, structurePreview, autoEject, leachingMode, null);
        }

        public MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                            boolean running, boolean repeat, boolean automation, boolean networkJobs,
                            String selection, MachineSettings settings, MachineSoundLevel soundLevel,
                            @Nullable IndustrialBlueprint blueprint, boolean structurePreview, boolean autoEject) {
            this(sourceKind, packedPorts, redstoneMode, running, repeat, automation, networkJobs, selection, settings,
                    soundLevel, blueprint, structurePreview, autoEject, OreProcessing.LeachingMode.OFF, null);
        }

        public MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                            boolean running, boolean repeat, boolean automation, boolean networkJobs,
                            String selection, MachineSettings settings, MachineSoundLevel soundLevel,
                            @Nullable IndustrialBlueprint blueprint, boolean structurePreview) {
            this(sourceKind, packedPorts, redstoneMode, running, repeat, automation, networkJobs, selection, settings,
                    soundLevel, blueprint, structurePreview, false, OreProcessing.LeachingMode.OFF, null);
        }

        public MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                            boolean running, boolean repeat, boolean automation, boolean networkJobs,
                            String selection, MachineSettings settings) {
            this(sourceKind, packedPorts, redstoneMode, running, repeat, automation, networkJobs, selection, settings,
                    MachineSoundLevel.HIGH, null, false, false, OreProcessing.LeachingMode.OFF, null);
        }

        public MachineSetup(MachineKind sourceKind, int packedPorts, RedstoneMode redstoneMode,
                            boolean running, boolean repeat, boolean automation, boolean networkJobs,
                            String selection, MachineSettings settings, boolean soundMuted) {
            this(sourceKind, packedPorts, redstoneMode, running, repeat, automation, networkJobs, selection, settings,
                    soundMuted ? MachineSoundLevel.MUTED : MachineSoundLevel.HIGH, null, false, false, OreProcessing.LeachingMode.OFF, null);
        }

        public MachineSetup {
            Objects.requireNonNull(sourceKind);
            Objects.requireNonNull(redstoneMode);
            Objects.requireNonNull(selection);
            Objects.requireNonNull(settings);
            Objects.requireNonNull(soundLevel);
            leachingMode = Objects.requireNonNullElse(leachingMode, OreProcessing.LeachingMode.OFF);
            if (blueprint != null && blueprint.kind() != sourceKind) {
                blueprint = null;
            }
        }

        public boolean soundMuted() { return soundLevel.muted(); }
    }

    public record EnergyCubeSetup(EnergyCubeTier sourceTier, int packedSideModes, @Nullable SecurityMode securityMode) {
        public EnergyCubeSetup(EnergyCubeTier sourceTier, int packedSideModes) { this(sourceTier, packedSideModes, null); }
        public EnergyCubeSetup { Objects.requireNonNull(sourceTier); }
    }

    public record StorageBinSetup(StorageBinTier sourceTier, boolean voidOverflow, int packedSideModes,
                                  RedstoneMode redstoneMode, boolean automation, @Nullable SecurityMode securityMode) {
        public StorageBinSetup { Objects.requireNonNull(sourceTier); Objects.requireNonNull(redstoneMode); }
    }

    public record FluidPumpSetup(int packedPortModes, RedstoneMode redstoneMode, boolean automation,
                                 boolean replaceDrainedWithCobble, boolean paused, @Nullable SecurityMode securityMode) {
        public FluidPumpSetup { Objects.requireNonNull(redstoneMode); }
        public FluidPumpSetup(int packedPortModes, RedstoneMode redstoneMode, boolean automation,
                              boolean replaceDrainedWithCobble, @Nullable SecurityMode securityMode) {
            this(packedPortModes, redstoneMode, automation, replaceDrainedWithCobble, false, securityMode);
        }
    }

    public record ChargingPadSetup(int packedPortModes, RedstoneMode redstoneMode, boolean automation,
                                   @Nullable SecurityMode securityMode) {
        public ChargingPadSetup { Objects.requireNonNull(redstoneMode); }
    }

    public record MatterVoidSetup(boolean filterWhitelist, List<Identifier> filterIds, int packedPortModes,
                                  RedstoneMode redstoneMode, boolean automation, boolean paused,
                                  @Nullable SecurityMode securityMode) {
        public MatterVoidSetup(boolean filterWhitelist, List<Identifier> filterIds, int packedPortModes,
                               RedstoneMode redstoneMode, boolean automation, @Nullable SecurityMode securityMode) {
            this(filterWhitelist, filterIds, packedPortModes, redstoneMode, automation, true, securityMode);
        }

        public MatterVoidSetup {
            Objects.requireNonNull(redstoneMode);
            if (filterIds == null || filterIds.isEmpty()) {
                filterIds = List.of();
            } else {
                if (filterIds.size() > MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                    throw new IllegalArgumentException("Too many Matter Void filter entries: " + filterIds.size());
                }
                var clean = new LinkedHashSet<Identifier>(filterIds.size());
                for (var id : filterIds) {
                    if (id == null || id.getPath().isEmpty()
                            || id.toString().length() > CellPartitionData.MAX_ID_LENGTH
                            || !clean.add(id)) {
                        throw new IllegalArgumentException("Invalid or duplicate Matter Void filter ID: " + id);
                    }
                }
                filterIds = List.copyOf(clean);
            }
        }
    }

    public record PipeConnectorSetup(PipeMedium medium,
                                     PipeSideOverride sideOverride,
                                     PipeDistributionMode distribution,
                                     int priority,
                                     RedstoneMode redstoneMode,
                                     boolean filterWhitelist,
                                     List<Identifier> filterIds,
                                     @Nullable SecurityMode securityMode) {
        public PipeConnectorSetup {
            medium = medium == null ? PipeMedium.ITEM : medium;
            sideOverride = sideOverride == null ? PipeSideOverride.AUTO : sideOverride;
            distribution = distribution == null ? PipeDistributionMode.ROUND_ROBIN : distribution;
            priority = Math.clamp(priority, PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY);
            redstoneMode = (redstoneMode == null || redstoneMode == RedstoneMode.PULSE)
                    ? RedstoneMode.IGNORED : redstoneMode;
            if (filterIds == null || filterIds.isEmpty()) {
                filterIds = List.of();
            } else {
                var clean = new LinkedHashSet<Identifier>();
                for (var id : filterIds) {
                    if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) continue;
                    clean.add(id);
                    if (clean.size() >= PipeConnectorConfig.MAX_FILTER_ENTRIES) break;
                }
                filterIds = List.copyOf(clean);
            }
        }
    }

    public record EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode sensorMode,
                               @Nullable SubstanceKey target,
                               @Nullable Identifier resourceFilter,
                               long threshold, boolean emitWhenBelow,
                               boolean hysteresisEnabled, long resetThreshold,
                               @Nullable SecurityMode securityMode) {
        public EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode sensorMode,
                            @Nullable SubstanceKey target,
                            long threshold, boolean emitWhenBelow,
                            boolean hysteresisEnabled, long resetThreshold,
                            @Nullable SecurityMode securityMode) {
            this(sensorMode, target, null, threshold, emitWhenBelow, hysteresisEnabled, resetThreshold, securityMode);
        }

        public EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode sensorMode,
                            @Nullable SubstanceKey target,
                            long threshold, boolean emitWhenBelow,
                            boolean hysteresisEnabled, long resetThreshold) {
            this(sensorMode, target, null, threshold, emitWhenBelow, hysteresisEnabled, resetThreshold, null);
        }

        public EmitterSetup(@Nullable SubstanceKey target, long threshold, boolean emitWhenBelow) {
            this(MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE, target, null, threshold, emitWhenBelow, false, 0L, null);
        }

        public EmitterSetup {
            sensorMode = sensorMode == null ? MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE : sensorMode;
            long max = sensorMode.maxThreshold();
            threshold = Math.clamp(threshold, 0L, max);
            resetThreshold = Math.clamp(resetThreshold, 0L, max);
        }
    }

    public record PressurizedTankSetup(PressurizedTankTier sourceTier,
                                       ChemicalTankBlockEntity.TransferMode transferMode,
                                       TankFilter filter,
                                       boolean voidExcess,
                                       int packedPortModes,
                                       @Nullable SecurityMode securityMode) {
        public PressurizedTankSetup {
            sourceTier = sourceTier == null ? PressurizedTankTier.BASIC : sourceTier;
            transferMode = transferMode == null ? ChemicalTankBlockEntity.TransferMode.BUFFER : transferMode;
            filter = filter == null ? TankFilter.NONE : filter;
        }
    }

    public record PipeValveSetup(PipeValveBlockEntity.GateMode gateMode,
                                 PipeValveBlockEntity.DirectionMode directionMode,
                                 int rateLimit,
                                 boolean filterWhitelist,
                                 List<Identifier> filterIds,
                                 @Nullable SecurityMode securityMode) {
        public PipeValveSetup {
            gateMode = gateMode == null ? PipeValveBlockEntity.GateMode.ALWAYS_OPEN : gateMode;
            directionMode = directionMode == null ? PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL : directionMode;
            rateLimit = Math.clamp(rateLimit, 0, PipeValveBlockEntity.MAX_RATE_LIMIT);
            if (filterIds == null || filterIds.isEmpty()) {
                filterIds = List.of();
            } else {
                var clean = new LinkedHashSet<Identifier>();
                for (var id : filterIds) {
                    if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) continue;
                    clean.add(id);
                    if (clean.size() >= PipeValveBlockEntity.MAX_FILTER_ENTRIES) break;
                }
                filterIds = List.copyOf(clean);
            }
        }
    }

    public record MonitorTarget(ResourceKey<Level> dimension, BlockPos pos, Direction face, String label) {
        public MonitorTarget {
            Objects.requireNonNull(dimension);
            pos = Objects.requireNonNull(pos).immutable();
            face = face == null ? Direction.UP : face;
            label = label == null ? "" : label.strip();
            if (label.length() > MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH) {
                label = label.substring(0, MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH);
            }
        }
    }

    public record MatterMonitorSetup(MatterMonitorBlockEntity.DisplayMode displayMode,
                                     @Nullable SubstanceKey target,
                                     MatterMonitorBlockEntity.ThresholdMode thresholdMode,
                                     int warnThreshold,
                                     int critThreshold,
                                     @Nullable SecurityMode securityMode,
                                     boolean wallLinked,
                                     boolean showBar,
                                     boolean redstoneAlarm,
                                     MatterMonitorBlockEntity.StorageFilter storageFilter,
                                     int storageSlot,
                                     List<SubstanceKey> watchlist,
                                     @Nullable ResourceKey<Level> remoteDimension,
                                     @Nullable BlockPos remotePos,
                                     Direction remoteFace,
                                     String remoteLabel,
                                     MatterMonitorOptions options) {
        public MatterMonitorSetup(MatterMonitorBlockEntity.DisplayMode displayMode,
                                  @Nullable SubstanceKey target,
                                  MatterMonitorBlockEntity.ThresholdMode thresholdMode,
                                  int warnThreshold,
                                  int critThreshold,
                                  @Nullable SecurityMode securityMode) {
            this(displayMode, target, thresholdMode, warnThreshold, critThreshold, securityMode,
                    true, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                    null, null, Direction.UP, "", MatterMonitorOptions.DEFAULT);
        }

        public MatterMonitorSetup(MatterMonitorBlockEntity.DisplayMode displayMode,
                                  @Nullable SubstanceKey target,
                                  MatterMonitorBlockEntity.ThresholdMode thresholdMode,
                                  int warnThreshold,
                                  int critThreshold,
                                  @Nullable SecurityMode securityMode,
                                  boolean wallLinked,
                                  boolean showBar,
                                  boolean redstoneAlarm,
                                  MatterMonitorBlockEntity.StorageFilter storageFilter,
                                  int storageSlot,
                                  List<SubstanceKey> watchlist,
                                  @Nullable ResourceKey<Level> remoteDimension,
                                  @Nullable BlockPos remotePos,
                                  Direction remoteFace,
                                  String remoteLabel) {
            this(displayMode, target, thresholdMode, warnThreshold, critThreshold, securityMode,
                    wallLinked, showBar, redstoneAlarm, storageFilter, storageSlot, watchlist,
                    remoteDimension, remotePos, remoteFace, remoteLabel, MatterMonitorOptions.DEFAULT);
        }

        public MatterMonitorSetup {
            displayMode = displayMode == null ? MatterMonitorBlockEntity.DisplayMode.SUBSTANCE : displayMode;
            thresholdMode = thresholdMode == null ? MatterMonitorBlockEntity.ThresholdMode.OFF : thresholdMode;
            warnThreshold = Math.clamp(warnThreshold, 0, 100);
            critThreshold = Math.clamp(critThreshold, 0, 100);
            storageFilter = storageFilter == null ? MatterMonitorBlockEntity.StorageFilter.AUTO : storageFilter;
            storageSlot = Math.clamp(storageSlot, 0, MatterMonitorWall.MAX_STORAGE_SLOT);
            watchlist = MatterMonitorWall.sanitizeWatchlist(watchlist);
            options = options == null ? MatterMonitorOptions.DEFAULT : options;
            if (remoteDimension == null || remotePos == null) {
                remoteDimension = null;
                remotePos = null;
                remoteFace = Direction.UP;
                remoteLabel = "";
            } else {
                remotePos = remotePos.immutable();
                remoteFace = remoteFace == null ? Direction.UP : remoteFace;
                remoteLabel = remoteLabel == null ? "" : remoteLabel.strip();
                if (remoteLabel.length() > MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH) {
                    remoteLabel = remoteLabel.substring(0, MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH);
                }
            }
        }
    }

    public record CellFilterSetup(CellPartitionData.Spec spec) {
        public CellFilterSetup { Objects.requireNonNull(spec); }
    }

    private final CompoundTag raw;

    public ConfigurationCardData(CompoundTag raw) { this.raw = Objects.requireNonNull(raw).copy(); }
    public CompoundTag copyTag() { return raw.copy(); }

    public boolean hasValidApplyMask() {
        return ConfigurationCardReader.hasValidApplyMask(raw);
    }

    public int applyMask() {
        if (!raw.contains("apply_mask")) return MASK_ALL;
        if (raw.get("apply_mask") instanceof IntTag maskTag && (maskTag.value() & ~MASK_ALL) == 0) {
            return maskTag.value();
        }
        return 0;
    }

    public boolean hasMask(int bit) {
        return (applyMask() & bit) != 0;
    }

    public ConfigurationCardData withApplyMask(int mask) {
        var copy = copyTag();
        int clean = mask & MASK_ALL;
        if (clean == MASK_ALL) copy.remove("apply_mask");
        else copy.putInt("apply_mask", clean);
        return new ConfigurationCardData(copy);
    }

    /**
     * Produces a minimal, bounded card projection containing ONLY validated typed fields for this card kind,
     * stripping any arbitrary extra NBT keys before syncing to the editor menu over the network.
     * Returns {@code null} if this card is invalid or malformed.
     */
    public @Nullable ConfigurationCardData sanitizedForMenu() {
        String k = kind();
        int mask = applyMask();
        return switch (k) {
            case "machine" -> machineSetup().map(s -> fromMachine(s, mask)).orElse(null);
            case "energy_cube" -> energyCubeSetup().map(s -> fromEnergyCube(s, mask)).orElse(null);
            case "level_emitter" -> levelEmitterSetup().map(s -> fromLevelEmitter(s, mask)).orElse(null);
            case "pressurized_tank" -> pressurizedTankSetup().map(s -> fromPressurizedTank(s, mask)).orElse(null);
            case "pipe_valve" -> pipeValveSetup().map(s -> fromPipeValve(s, mask)).orElse(null);
            case "pipe_connector" -> pipeConnectorSetup().map(s -> fromPipeConnector(s, mask)).orElse(null);
            case "storage_bin" -> storageBinSetup().map(s -> fromStorageBin(s, mask)).orElse(null);
            case "fluid_pump" -> fluidPumpSetup().map(s -> fromFluidPump(s, mask)).orElse(null);
            case "charging_pad" -> chargingPadSetup().map(s -> fromChargingPad(s, mask)).orElse(null);
            case "matter_void" -> matterVoidSetup().map(s -> fromMatterVoid(s, mask)).orElse(null);
            case "matter_monitor" -> matterMonitorSetup().map(s -> fromMatterMonitor(s, mask)).orElse(null);
            case "monitor_target" -> monitorTarget().map(t -> fromMonitorTarget(t.dimension(), t.pos(), t.face(), t.label())).orElse(null);
            case "cell_filter" -> cellFilterSetup().map(s -> fromCellFilter(s.spec()).withApplyMask(mask)).orElse(null);
            case "link" -> linkOrigin().map(l -> fromLink(l.dimension(), l.pos(), l.dimensional())).orElse(null);
            default -> null;
        };
    }

    /** Which ApplyMask bits are meaningful for this stored card kind. */
    public static int applicableMaskForKind(String kind) {
        return switch (kind) {
            case "machine" -> MASK_SIDES | MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_SECURITY;
            case "energy_cube" -> MASK_SIDES | MASK_SECURITY;
            case "level_emitter" -> MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_THRESHOLDS | MASK_SECURITY;
            case "pressurized_tank" -> MASK_SIDES | MASK_MODE | MASK_FILTER | MASK_THRESHOLDS | MASK_SECURITY;
            case "pipe_valve" -> MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_THRESHOLDS | MASK_SECURITY;
            case "pipe_connector" -> MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_THRESHOLDS | MASK_SECURITY;
            case "storage_bin" -> MASK_SIDES | MASK_MODE | MASK_REDSTONE | MASK_SECURITY;
            case "fluid_pump" -> MASK_SIDES | MASK_MODE | MASK_REDSTONE | MASK_SECURITY;
            case "charging_pad" -> MASK_SIDES | MASK_MODE | MASK_REDSTONE | MASK_SECURITY;
            case "matter_void" -> MASK_SIDES | MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_SECURITY;
            case "matter_monitor" -> MASK_MODE | MASK_FILTER | MASK_REDSTONE | MASK_THRESHOLDS | MASK_SECURITY;
            case "cell_filter" -> MASK_FILTER;
            default -> 0;
        };
    }

    public static ConfigurationCardData fromCellFilter(CellPartitionData.Spec spec) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "cell_filter");
        tag.put("partition", CellPartitionData.from(spec).copyTag());
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromLink(ResourceKey<Level> dimension, BlockPos pos) {
        return fromLink(dimension, pos, false);
    }

    public static ConfigurationCardData fromDimensionalLink(ResourceKey<Level> dimension, BlockPos pos) {
        return fromLink(dimension, pos, true);
    }

    private static ConfigurationCardData fromLink(ResourceKey<Level> dimension, BlockPos pos, boolean dimensional) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "link");
        tag.putString("dimension", dimension.identifier().toString());
        tag.putLong("pos", pos.asLong());
        if (dimensional) tag.putBoolean("dimensional", true);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromMachine(MachineSetup setup) {
        return fromMachine(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromMachine(MachineSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "machine");
        tag.putString("source", setup.sourceKind().id());
        tag.putInt("ports", setup.packedPorts());
        tag.putString("redstone", setup.redstoneMode().getSerializedName());
        tag.putBoolean("running", setup.running());
        tag.putBoolean("repeat", setup.repeat());
        tag.putBoolean("automation", setup.automation());
        tag.putBoolean("network_jobs", setup.networkJobs());
        tag.putInt("sound_volume", setup.soundLevel().level());
        tag.putBoolean("sound_muted", setup.soundMuted());
        tag.putString("selection", setup.selection());
        tag.putLong("target", setup.settings().target());
        tag.putString("target_substance", setup.settings().targetSubstance());
        tag.putString("target_phase", setup.settings().targetPhase());
        if (setup.settings().networkReserve() > 0L) tag.putLong("network_reserve", setup.settings().networkReserve());
        var gases = new ListTag();
        setup.settings().ventedGases().stream().sorted().forEach(g -> gases.add(StringTag.valueOf(g)));
        tag.put("vented_gases", gases);
        if (setup.blueprint() != null) tag.put("blueprint", setup.blueprint().save());
        if (setup.structurePreview()) tag.putBoolean("structure_preview", true);
        if (setup.autoEject()) tag.putBoolean("auto_eject", true);
        if (setup.sourceKind() == MachineKind.INDUSTRIAL_DECOMPOSER && setup.leachingMode() != OreProcessing.LeachingMode.OFF) {
            tag.putString("leaching_mode", setup.leachingMode().id());
        }
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromEnergyCube(EnergyCubeTier tier, int packedSideModes) {
        return fromEnergyCube(new EnergyCubeSetup(tier, packedSideModes, null), MASK_ALL);
    }

    public static ConfigurationCardData fromEnergyCube(EnergyCubeSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "energy_cube");
        tag.putString("source", setup.sourceTier().id());
        tag.putInt("sides", setup.packedSideModes());
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromLevelEmitter(EmitterSetup setup) {
        return fromLevelEmitter(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromLevelEmitter(EmitterSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "level_emitter");
        if (setup.sensorMode() != MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE) {
            tag.putString("sensor_mode", setup.sensorMode().id());
        }
        if (setup.target() != null) {
            tag.putString("target_id", setup.target().id().toString());
            tag.putString("target_phase", setup.target().phase().name().toLowerCase(java.util.Locale.ROOT));
        }
        if (setup.resourceFilter() != null) {
            tag.putString("resource_filter", setup.resourceFilter().toString());
        }
        tag.putLong("threshold", setup.threshold());
        tag.putBoolean("emit_below", setup.emitWhenBelow());
        if (setup.hysteresisEnabled()) {
            tag.putBoolean("hysteresis", true);
            tag.putLong("reset_threshold", setup.resetThreshold());
        } else if (setup.resetThreshold() != 0L) {
            tag.putLong("reset_threshold", setup.resetThreshold());
        }
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromPressurizedTank(PressurizedTankSetup setup) {
        return fromPressurizedTank(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromPressurizedTank(PressurizedTankSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "pressurized_tank");
        tag.putString("source", setup.sourceTier().id());
        tag.putString("mode", setup.transferMode().id());
        if (!setup.filter().isNone()) {
            var fTag = new CompoundTag();
            setup.filter().writeNbt(fTag);
            tag.put("filter", fTag);
        }
        if (setup.voidExcess()) tag.putBoolean("void_excess", true);
        tag.putInt("ports", setup.packedPortModes());
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromPipeValve(PipeValveSetup setup) {
        return fromPipeValve(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromPipeValve(PipeValveSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "pipe_valve");
        tag.putString("gate_mode", setup.gateMode().key());
        tag.putString("direction_mode", setup.directionMode().key());
        if (setup.rateLimit() > 0) tag.putInt("rate_limit", setup.rateLimit());
        if (setup.filterWhitelist()) tag.putBoolean("filter_whitelist", true);
        if (!setup.filterIds().isEmpty()) {
            var list = new ListTag();
            for (var id : setup.filterIds()) list.add(StringTag.valueOf(id.toString()));
            tag.put("filters", list);
        }
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromMonitorTarget(ResourceKey<Level> dimension, BlockPos pos, Direction face, String label) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "monitor_target");
        tag.putString("dimension", dimension.identifier().toString());
        tag.putLong("pos", pos.asLong());
        tag.putString("face", (face == null ? Direction.UP : face).getName());
        String clean = label == null ? "" : label.strip();
        if (clean.length() > MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH) {
            clean = clean.substring(0, MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH);
        }
        if (!clean.isEmpty()) tag.putString("label", clean);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromMatterMonitor(MatterMonitorSetup setup) {
        return fromMatterMonitor(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromMatterMonitor(MatterMonitorSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "matter_monitor");
        tag.putString("mode", setup.displayMode().id());
        if (setup.target() != null) {
            tag.putString("target_id", setup.target().id().toString());
            tag.putString("target_phase", setup.target().phase().name().toLowerCase(java.util.Locale.ROOT));
        }
        if (setup.thresholdMode() != MatterMonitorBlockEntity.ThresholdMode.OFF) {
            tag.putString("threshold_mode", setup.thresholdMode().id());
        }
        tag.putInt("warn_threshold", setup.warnThreshold());
        tag.putInt("crit_threshold", setup.critThreshold());
        if (!setup.wallLinked()) tag.putBoolean("wall_linked", false);
        if (!setup.showBar()) tag.putBoolean("show_bar", false);
        if (setup.redstoneAlarm()) tag.putBoolean("redstone_alarm", true);
        setup.options().writeCardNbt(tag);
        if (setup.storageFilter() != MatterMonitorBlockEntity.StorageFilter.AUTO) {
            tag.putString("storage_filter", setup.storageFilter().id());
        }
        if (setup.storageSlot() != 0) tag.putInt("storage_slot", setup.storageSlot());
        if (!setup.watchlist().isEmpty()) {
            var list = new ListTag();
            for (var key : setup.watchlist()) {
                var item = new CompoundTag();
                item.putString("id", key.id().toString());
                item.putString("phase", key.phase().name().toLowerCase(java.util.Locale.ROOT));
                list.add(item);
            }
            tag.put("watchlist", list);
        }
        if (setup.remoteDimension() != null && setup.remotePos() != null) {
            tag.putString("remote_dim", setup.remoteDimension().identifier().toString());
            tag.putLong("remote_pos", setup.remotePos().asLong());
            tag.putString("remote_face", setup.remoteFace().getName());
            if (!setup.remoteLabel().isEmpty()) tag.putString("remote_label", setup.remoteLabel());
        }
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    private static void writeMask(CompoundTag tag, int applyMask) {
        int clean = applyMask & MASK_ALL;
        if (clean != MASK_ALL) tag.putInt("apply_mask", clean);
    }

    public static ConfigurationCardData fromStorageBin(StorageBinSetup setup) { return fromStorageBin(setup, MASK_ALL); }

    public static ConfigurationCardData fromStorageBin(StorageBinSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "storage_bin");
        tag.putString("source", setup.sourceTier().id());
        tag.putBoolean("void_overflow", setup.voidOverflow());
        tag.putInt("side_modes", setup.packedSideModes());
        tag.putString("redstone_mode", setup.redstoneMode().getSerializedName());
        tag.putBoolean("automation", setup.automation());
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        if ((applyMask & MASK_ALL) != MASK_ALL) tag.putInt("apply_mask", applyMask & MASK_ALL);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromFluidPump(FluidPumpSetup setup) { return fromFluidPump(setup, MASK_ALL); }

    public static ConfigurationCardData fromFluidPump(FluidPumpSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "fluid_pump");
        tag.putInt("ports", setup.packedPortModes());
        tag.putString("redstone_mode", setup.redstoneMode().getSerializedName());
        tag.putBoolean("automation", setup.automation());
        tag.putBoolean("replace_drained", setup.replaceDrainedWithCobble());
        if (setup.paused()) tag.putBoolean("paused", true);
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        if ((applyMask & MASK_ALL) != MASK_ALL) tag.putInt("apply_mask", applyMask & MASK_ALL);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromChargingPad(ChargingPadSetup setup) { return fromChargingPad(setup, MASK_ALL); }

    public static ConfigurationCardData fromChargingPad(ChargingPadSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "charging_pad");
        tag.putInt("ports", setup.packedPortModes());
        tag.putString("redstone_mode", setup.redstoneMode().getSerializedName());
        tag.putBoolean("automation", setup.automation());
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        if ((applyMask & MASK_ALL) != MASK_ALL) tag.putInt("apply_mask", applyMask & MASK_ALL);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromMatterVoid(MatterVoidSetup setup) { return fromMatterVoid(setup, MASK_ALL); }

    public static ConfigurationCardData fromMatterVoid(MatterVoidSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "matter_void");
        tag.putBoolean("filter_whitelist", setup.filterWhitelist());
        var list = new ListTag();
        for (var id : setup.filterIds()) list.add(StringTag.valueOf(id.toString()));
        if (!list.isEmpty()) tag.put("filters", list);
        tag.putInt("ports", setup.packedPortModes());
        tag.putString("redstone_mode", setup.redstoneMode().getSerializedName());
        tag.putBoolean("automation", setup.automation());
        tag.putBoolean("paused", setup.paused());
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        if ((applyMask & MASK_ALL) != MASK_ALL) tag.putInt("apply_mask", applyMask & MASK_ALL);
        return new ConfigurationCardData(tag);
    }

    public static ConfigurationCardData fromPipeConnector(PipeConnectorSetup setup) {
        return fromPipeConnector(setup, MASK_ALL);
    }

    public static ConfigurationCardData fromPipeConnector(PipeConnectorSetup setup, int applyMask) {
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.putString("kind", "pipe_connector");
        tag.putString("medium", setup.medium().id());
        tag.putString("side_override", setup.sideOverride().id());
        tag.putString("distribution", setup.distribution().getSerializedName());
        if (setup.priority() != 0) tag.putInt("priority", setup.priority());
        tag.putString("redstone_mode", setup.redstoneMode().getSerializedName());
        if (setup.filterWhitelist()) tag.putBoolean("filter_whitelist", true);
        if (!setup.filterIds().isEmpty()) {
            var list = new ListTag();
            for (var id : setup.filterIds()) list.add(StringTag.valueOf(id.toString()));
            tag.put("filters", list);
        }
        if (setup.securityMode() != null) tag.putString("security", setup.securityMode().getSerializedName());
        writeMask(tag, applyMask);
        return new ConfigurationCardData(tag);
    }

    public String kind() {
        return ConfigurationCardReader.kind(raw);
    }

    public Optional<LinkOrigin> linkOrigin() {
        return ConfigurationCardReader.linkOrigin(raw);
    }

    public Optional<MachineSetup> machineSetup() {
        return ConfigurationCardReader.machineSetup(raw);
    }

    public Optional<EnergyCubeSetup> energyCubeSetup() {
        return ConfigurationCardReader.energyCubeSetup(raw);
    }

    public Optional<EmitterSetup> levelEmitterSetup() {
        return ConfigurationCardReader.levelEmitterSetup(raw);
    }

    public Optional<PressurizedTankSetup> pressurizedTankSetup() {
        return ConfigurationCardReader.pressurizedTankSetup(raw);
    }

    public Optional<PipeValveSetup> pipeValveSetup() {
        return ConfigurationCardReader.pipeValveSetup(raw);
    }

    public Optional<MonitorTarget> monitorTarget() {
        return ConfigurationCardReader.monitorTarget(raw);
    }

    public Optional<MatterMonitorSetup> matterMonitorSetup() {
        return ConfigurationCardReader.matterMonitorSetup(raw);
    }

    public Optional<StorageBinSetup> storageBinSetup() {
        return ConfigurationCardReader.storageBinSetup(raw);
    }

    public Optional<FluidPumpSetup> fluidPumpSetup() {
        return ConfigurationCardReader.fluidPumpSetup(raw);
    }

    public Optional<ChargingPadSetup> chargingPadSetup() {
        return ConfigurationCardReader.chargingPadSetup(raw);
    }

    public Optional<MatterVoidSetup> matterVoidSetup() {
        return ConfigurationCardReader.matterVoidSetup(raw);
    }

    public Optional<PipeConnectorSetup> pipeConnectorSetup() {
        return ConfigurationCardReader.pipeConnectorSetup(raw);
    }

    public Optional<CellFilterSetup> cellFilterSetup() {
        return ConfigurationCardReader.cellFilterSetup(raw);
    }

    public static boolean canPartitionCell(net.minecraft.world.item.ItemStack stack) {
        if (stack.getCount() != 1) return false;
        if (stack.getItem() instanceof VoidMatterCellItem) {
            return CellPartitionData.read(stack).isPresent();
        }
        if (stack.getItem() instanceof MatterCellItem cell) {
            return CellPartitionData.read(stack).isPresent() && cell.open(stack).isPresent();
        }
        return false;
    }

    public static boolean applyCellPartition(net.minecraft.world.item.ItemStack stack, CellPartitionData.Spec spec) {
        if (!canPartitionCell(stack)) return false;
        if (!spec.restricted()) {
            stack.remove(CellPartitionData.TYPE.get());
            return true;
        }
        stack.set(CellPartitionData.TYPE.get(), CellPartitionData.from(spec));
        return true;
    }

    @Override public boolean equals(Object o) { return o instanceof ConfigurationCardData other && raw.equals(other.raw); }
    @Override public int hashCode() { return raw.hashCode(); }
}
