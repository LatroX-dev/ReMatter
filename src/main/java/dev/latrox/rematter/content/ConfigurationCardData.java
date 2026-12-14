package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeTier;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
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
        if (!raw.contains("apply_mask")) return true;
        return raw.get("apply_mask") instanceof IntTag maskTag && (maskTag.value() & ~MASK_ALL) == 0;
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

    private static @Nullable Boolean readOptionalBooleanStrict(CompoundTag tag, String key, boolean defaultValue) {
        if (!tag.contains(key)) return defaultValue;
        if (tag.get(key) instanceof ByteTag b && (b.value() == 0 || b.value() == 1)) return b.value() == 1;
        return null;
    }

    private static @Nullable Integer readOptionalIntStrict(CompoundTag tag, String key, int defaultValue, int min, int max) {
        if (!tag.contains(key)) return defaultValue;
        if (tag.get(key) instanceof IntTag i && i.value() >= min && i.value() <= max) return i.value();
        return null;
    }

    private static @Nullable Long readOptionalLongStrict(CompoundTag tag, String key, long defaultValue, long min, long max) {
        if (!tag.contains(key)) return defaultValue;
        if (tag.get(key) instanceof LongTag l && l.value() >= min && l.value() <= max) return l.value();
        return null;
    }

    private static @Nullable String readOptionalStringStrict(CompoundTag tag, String key, String defaultValue, int maxLen) {
        if (!tag.contains(key)) return defaultValue;
        if (tag.get(key) instanceof StringTag s && s.value().length() <= maxLen) return s.value();
        return null;
    }

    private static boolean validPackedMachinePorts(int packed) {
        if ((packed >>> 24) != 0) return false;
        int count = MachinePortMode.values().length;
        for (var side : MachinePortMode.Side.values()) {
            int rawMode = (packed >>> (side.ordinal() * 4)) & 0xF;
            if (rawMode >= count) return false;
        }
        return true;
    }

    /** Returns {@code Optional.empty()} when absent, {@code Optional.of(mode)} when valid, or {@code null} when malformed. */
    private @Nullable Optional<SecurityMode> readOptionalSecurityStrict() {
        if (!raw.contains("security")) return Optional.empty();
        if (raw.get("security") instanceof StringTag s && SecurityMode.validName(s.value())) {
            return Optional.of(SecurityMode.load(s.value()));
        }
        return null;
    }

    public String kind() {
        if (!(raw.get("schema") instanceof IntTag schemaTag) || schemaTag.value() != SCHEMA) return "invalid";
        if (!hasValidApplyMask()) return "invalid";
        return raw.get("kind") instanceof StringTag kindTag ? kindTag.value() : "invalid";
    }

    public Optional<LinkOrigin> linkOrigin() {
        if (!kind().equals("link")) return Optional.empty();
        try {
            if (!(raw.get("dimension") instanceof StringTag dimTag)
                    || dimTag.value().isEmpty() || dimTag.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                return Optional.empty();
            }
            if (!(raw.get("pos") instanceof LongTag posTag)) return Optional.empty();
            Boolean dimensional = readOptionalBooleanStrict(raw, "dimensional", false);
            if (dimensional == null) return Optional.empty();
            Identifier dimId = Identifier.tryParse(dimTag.value());
            if (dimId == null || dimId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return Optional.empty();
            var key = ResourceKey.create(Registries.DIMENSION, dimId);
            return Optional.of(new LinkOrigin(key, BlockPos.of(posTag.value()), dimensional));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<MachineSetup> machineSetup() {
        if (!kind().equals("machine")) return Optional.empty();
        try {
            if (!(raw.get("source") instanceof StringTag sourceTag)) return Optional.empty();
            String sourceId = sourceTag.value();
            MachineKind kind = null;
            for (var candidate : MachineKind.values()) if (candidate.id().equals(sourceId)) { kind = candidate; break; }
            if (kind == null) return Optional.empty();

            int ports = 0;
            if (raw.contains("ports")) {
                if (!(raw.get("ports") instanceof IntTag portsTag) || !validPackedMachinePorts(portsTag.value())) {
                    return Optional.empty();
                }
                ports = portsTag.value();
            }
            String redstoneRaw = readOptionalStringStrict(raw, "redstone", "ignored", 32);
            if (redstoneRaw == null) return Optional.empty();
            RedstoneMode redstone = RedstoneMode.load(redstoneRaw);

            Boolean running = readOptionalBooleanStrict(raw, "running", false);
            Boolean repeat = readOptionalBooleanStrict(raw, "repeat", false);
            Boolean automation = readOptionalBooleanStrict(raw, "automation", false);
            Boolean networkJobs = readOptionalBooleanStrict(raw, "network_jobs", false);
            Boolean soundMuted = readOptionalBooleanStrict(raw, "sound_muted", false);
            Boolean structurePreview = readOptionalBooleanStrict(raw, "structure_preview", false);
            Boolean autoEject = readOptionalBooleanStrict(raw, "auto_eject", false);
            if (running == null || repeat == null || automation == null || networkJobs == null
                    || soundMuted == null || structurePreview == null || autoEject == null) {
                return Optional.empty();
            }

            Long target = readOptionalLongStrict(raw, "target", 0L, 0L, MachineSettings.MAX_TARGET);
            Long networkReserve = readOptionalLongStrict(raw, "network_reserve", 0L, 0L, MachineSettings.MAX_TARGET);
            String targetSubstance = readOptionalStringStrict(raw, "target_substance", "", CellPartitionData.MAX_ID_LENGTH);
            String targetPhase = readOptionalStringStrict(raw, "target_phase", "", 16);
            String selectionRaw = readOptionalStringStrict(raw, "selection", "", MachineSnapshot.MAX_CHOICE_ID_LENGTH);
            if (target == null || networkReserve == null || targetSubstance == null || targetPhase == null || selectionRaw == null) {
                return Optional.empty();
            }
            String selection = MachineSchema.selection(selectionRaw);
            if (!selectionRaw.isEmpty() && selection.isEmpty()) return Optional.empty();

            Set<String> gases;
            if (!raw.contains("vented_gases")) {
                gases = Set.of();
            } else {
                if (!(raw.get("vented_gases") instanceof ListTag gasList) || gasList.size() > 32) return Optional.empty();
                var parsedGases = new LinkedHashSet<String>();
                for (var entry : gasList) {
                    if (!(entry instanceof StringTag s) || s.value().isEmpty() || s.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                        return Optional.empty();
                    }
                    parsedGases.add(s.value());
                }
                gases = Set.copyOf(parsedGases);
            }
            var settings = new MachineSettings(target, targetSubstance, targetPhase, gases, networkReserve);

            int fallbackVolume = soundMuted ? 0 : MachineSoundLevel.HIGH.level();
            Integer soundVol = readOptionalIntStrict(raw, "sound_volume", fallbackVolume, 0, MachineSoundLevel.HIGH.level());
            if (soundVol == null) return Optional.empty();
            MachineSoundLevel soundLevel = MachineSoundLevel.byLevel(soundVol);

            IndustrialBlueprint blueprint = null;
            if (raw.contains("blueprint")) {
                if (!(raw.get("blueprint") instanceof CompoundTag bpTag)) return Optional.empty();
                blueprint = IndustrialBlueprint.restore(kind, bpTag).orElse(null);
                if (blueprint == null) return Optional.empty();
            }

            String leachingRaw = readOptionalStringStrict(raw, "leaching_mode", "off", 32);
            if (leachingRaw == null) return Optional.empty();
            OreProcessing.LeachingMode leaching = OreProcessing.LeachingMode.tryLoad(leachingRaw);
            if (leaching == null) return Optional.empty();

            var securityOpt = readOptionalSecurityStrict();
            if (securityOpt == null) return Optional.empty();

            return Optional.of(new MachineSetup(
                    kind, ports, redstone, running, repeat, automation, networkJobs,
                    selection, settings, soundLevel, blueprint, structurePreview, autoEject,
                    leaching.clamp(kind == MachineKind.INDUSTRIAL_DECOMPOSER),
                    securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<EnergyCubeSetup> energyCubeSetup() {
        if (!kind().equals("energy_cube")) return Optional.empty();
        try {
            if (!(raw.get("source") instanceof StringTag sourceTag)) return Optional.empty();
            String sourceId = sourceTag.value();
            EnergyCubeTier tier = null;
            for (var candidate : EnergyCubeTier.values()) if (candidate.id().equals(sourceId)) { tier = candidate; break; }
            if (tier == null) return Optional.empty();
            Integer sides = readOptionalIntStrict(raw, "sides", 0, 0, (1 << 12) - 1);
            if (sides == null) return Optional.empty();
            var securityOpt = readOptionalSecurityStrict();
            if (securityOpt == null) return Optional.empty();
            return Optional.of(new EnergyCubeSetup(tier, sides, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<EmitterSetup> levelEmitterSetup() {
        if (!kind().equals("level_emitter")) return Optional.empty();
        try {
            String modeRaw = readOptionalStringStrict(raw, "sensor_mode", "substance", 32);
            if (modeRaw == null) return Optional.empty();
            var mode = MatterLevelEmitterBlockEntity.SensorMode.tryLoad(modeRaw);
            if (mode == null) return Optional.empty();

            var targetOpt = readSubstanceTargetStrict();
            if (targetOpt == null) return Optional.empty();

            Identifier resourceFilter = null;
            if (raw.contains("resource_filter")) {
                if (!(raw.get("resource_filter") instanceof StringTag rfTag)
                        || rfTag.value().isEmpty() || rfTag.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                    return Optional.empty();
                }
                Identifier parsed = Identifier.tryParse(rfTag.value());
                if (parsed == null || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH) return Optional.empty();
                resourceFilter = parsed;
            }

            long max = mode.maxThreshold();
            long defaultThreshold = Math.min(MatterLevelEmitterBlockEntity.DEFAULT_THRESHOLD, max);
            Long threshold = readOptionalLongStrict(raw, "threshold", defaultThreshold, 0L, max);
            Boolean emitBelow = readOptionalBooleanStrict(raw, "emit_below", false);
            Boolean hysteresis = readOptionalBooleanStrict(raw, "hysteresis", false);
            Long resetThreshold = readOptionalLongStrict(raw, "reset_threshold", 0L, 0L, max);
            var securityOpt = readOptionalSecurityStrict();
            if (threshold == null || emitBelow == null || hysteresis == null || resetThreshold == null || securityOpt == null) {
                return Optional.empty();
            }
            return Optional.of(new EmitterSetup(mode, targetOpt.orElse(null), resourceFilter,
                    threshold, emitBelow, hysteresis, resetThreshold, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<PressurizedTankSetup> pressurizedTankSetup() {
        if (!kind().equals("pressurized_tank")) return Optional.empty();
        try {
            if (!(raw.get("source") instanceof StringTag sourceTag)) return Optional.empty();
            PressurizedTankTier tier = null;
            for (var candidate : PressurizedTankTier.values()) {
                if (candidate.id().equals(sourceTag.value())) { tier = candidate; break; }
            }
            if (tier == null) return Optional.empty();

            String modeRaw = readOptionalStringStrict(raw, "mode", "buffer", 32);
            if (modeRaw == null) return Optional.empty();
            var mode = ChemicalTankBlockEntity.TransferMode.tryLoad(modeRaw);
            if (mode == null) return Optional.empty();

            TankFilter filter = TankFilter.NONE;
            if (raw.contains("filter")) {
                if (!(raw.get("filter") instanceof CompoundTag filterTag)) return Optional.empty();
                TankFilter parsed = TankFilter.readCardNbtStrict(filterTag);
                if (parsed == null) return Optional.empty();
                filter = parsed;
            }

            Boolean voidExcess = readOptionalBooleanStrict(raw, "void_excess", false);
            if (voidExcess == null) return Optional.empty();

            int ports = PortSides.pack(side -> side == MachinePortMode.Side.FRONT
                    ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);
            if (raw.contains("ports")) {
                if (!(raw.get("ports") instanceof IntTag portsTag)
                        || !PortSides.validPackedTankPorts(portsTag.value())) {
                    return Optional.empty();
                }
                ports = portsTag.value();
            }

            var securityOpt = readOptionalSecurityStrict();
            if (securityOpt == null) return Optional.empty();

            return Optional.of(new PressurizedTankSetup(tier, mode, filter, voidExcess, ports, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<PipeValveSetup> pipeValveSetup() {
        if (!kind().equals("pipe_valve")) return Optional.empty();
        try {
            String gateRaw = readOptionalStringStrict(raw, "gate_mode", "always_open", 32);
            String dirRaw = readOptionalStringStrict(raw, "direction_mode", "bidirectional", 32);
            if (gateRaw == null || dirRaw == null) return Optional.empty();
            var gate = PipeValveBlockEntity.GateMode.tryLoad(gateRaw);
            var dir = PipeValveBlockEntity.DirectionMode.tryLoad(dirRaw);
            if (gate == null || dir == null) return Optional.empty();

            Integer rate = readOptionalIntStrict(raw, "rate_limit", 0, 0, PipeValveBlockEntity.MAX_RATE_LIMIT);
            Boolean whitelist = readOptionalBooleanStrict(raw, "filter_whitelist", false);
            if (rate == null || whitelist == null) return Optional.empty();

            var ids = new ArrayList<Identifier>();
            if (raw.contains("filters")) {
                if (!(raw.get("filters") instanceof ListTag listTag)
                        || listTag.size() > PipeValveBlockEntity.MAX_FILTER_ENTRIES) {
                    return Optional.empty();
                }
                for (var entry : listTag) {
                    if (!(entry instanceof StringTag s) || s.value().isEmpty() || s.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                        return Optional.empty();
                    }
                    Identifier parsed = Identifier.tryParse(s.value());
                    if (parsed == null || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                        return Optional.empty();
                    }
                    ids.add(parsed);
                }
            }

            var securityOpt = readOptionalSecurityStrict();
            if (securityOpt == null) return Optional.empty();

            return Optional.of(new PipeValveSetup(gate, dir, rate, whitelist, ids, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<MonitorTarget> monitorTarget() {
        if (!kind().equals("monitor_target")) return Optional.empty();
        try {
            if (!(raw.get("dimension") instanceof StringTag dimTag)
                    || dimTag.value().isEmpty() || dimTag.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                return Optional.empty();
            }
            if (!(raw.get("pos") instanceof LongTag posTag)) return Optional.empty();
            String faceRaw = readOptionalStringStrict(raw, "face", "up", 16);
            if (faceRaw == null) return Optional.empty();
            Direction face = Direction.byName(faceRaw);
            if (face == null) return Optional.empty();
            String label = readOptionalStringStrict(raw, "label", "", MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH);
            if (label == null) return Optional.empty();
            Identifier dimId = Identifier.tryParse(dimTag.value());
            if (dimId == null || dimId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return Optional.empty();
            var key = ResourceKey.create(Registries.DIMENSION, dimId);
            return Optional.of(new MonitorTarget(key, BlockPos.of(posTag.value()), face, label));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<MatterMonitorSetup> matterMonitorSetup() {
        if (!kind().equals("matter_monitor")) return Optional.empty();
        try {
            String modeRaw = readOptionalStringStrict(raw, "mode", "substance", 32);
            String tModeRaw = readOptionalStringStrict(raw, "threshold_mode", "off", 32);
            String sfRaw = readOptionalStringStrict(raw, "storage_filter", "auto", 32);
            if (modeRaw == null || tModeRaw == null || sfRaw == null) return Optional.empty();
            var mode = MatterMonitorBlockEntity.DisplayMode.tryLoad(modeRaw);
            var tMode = MatterMonitorBlockEntity.ThresholdMode.tryLoad(tModeRaw);
            var sf = MatterMonitorBlockEntity.StorageFilter.tryLoad(sfRaw);
            if (mode == null || tMode == null || sf == null) return Optional.empty();

            var targetOpt = readSubstanceTargetStrict();
            if (targetOpt == null) return Optional.empty();

            Integer warn = readOptionalIntStrict(raw, "warn_threshold", 30, 0, 100);
            Integer crit = readOptionalIntStrict(raw, "crit_threshold", 10, 0, 100);
            Boolean wallLinked = readOptionalBooleanStrict(raw, "wall_linked", true);
            Boolean showBar = readOptionalBooleanStrict(raw, "show_bar", true);
            Boolean redstoneAlarm = readOptionalBooleanStrict(raw, "redstone_alarm", false);
            Integer storageSlot = readOptionalIntStrict(raw, "storage_slot", 0, 0, MatterMonitorWall.MAX_STORAGE_SLOT);
            var securityOpt = readOptionalSecurityStrict();
            if (warn == null || crit == null || wallLinked == null || showBar == null
                    || redstoneAlarm == null || storageSlot == null || securityOpt == null) {
                return Optional.empty();
            }

            List<SubstanceKey> watchlist = List.of();
            if (raw.contains("watchlist")) {
                if (!(raw.get("watchlist") instanceof ListTag listTag)
                        || listTag.size() > MatterMonitorWall.MAX_WATCHLIST) {
                    return Optional.empty();
                }
                var parsed = new ArrayList<SubstanceKey>(listTag.size());
                for (var entry : listTag) {
                    if (!(entry instanceof CompoundTag item)) return Optional.empty();
                    if (!(item.get("id") instanceof StringTag idTag) || !(item.get("phase") instanceof StringTag phaseTag)) {
                        return Optional.empty();
                    }
                    String rid = idTag.value();
                    String rph = phaseTag.value();
                    if (rid.isEmpty() || rid.length() > CellPartitionData.MAX_ID_LENGTH || rph.isEmpty() || rph.length() > 16) {
                        return Optional.empty();
                    }
                    var parsedId = dev.latrox.rematter.chemistry.SubstanceId.parse(rid);
                    if (parsedId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return Optional.empty();
                    var parsedPhase = dev.latrox.rematter.chemistry.Phase.valueOf(rph.toUpperCase(java.util.Locale.ROOT));
                    parsed.add(new SubstanceKey(parsedId, parsedPhase));
                }
                watchlist = MatterMonitorWall.sanitizeWatchlist(parsed);
            }

            ResourceKey<Level> remoteDim = null;
            BlockPos remotePos = null;
            Direction remoteFace = Direction.UP;
            String remoteLabel = "";
            boolean hasRemoteDim = raw.contains("remote_dim");
            boolean hasRemotePos = raw.contains("remote_pos");
            if (hasRemoteDim != hasRemotePos) return Optional.empty();
            if (hasRemoteDim) {
                if (!(raw.get("remote_dim") instanceof StringTag rDimTag)
                        || rDimTag.value().isEmpty() || rDimTag.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                    return Optional.empty();
                }
                if (!(raw.get("remote_pos") instanceof LongTag rPosTag)) return Optional.empty();
                String rFaceRaw = readOptionalStringStrict(raw, "remote_face", "up", 16);
                if (rFaceRaw == null) return Optional.empty();
                Direction parsedFace = Direction.byName(rFaceRaw);
                if (parsedFace == null) return Optional.empty();
                String rLabel = readOptionalStringStrict(raw, "remote_label", "", MatterMonitorWall.MAX_REMOTE_LABEL_LENGTH);
                if (rLabel == null) return Optional.empty();
                Identifier dimId = Identifier.tryParse(rDimTag.value());
                if (dimId == null || dimId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return Optional.empty();
                remoteDim = ResourceKey.create(Registries.DIMENSION, dimId);
                remotePos = BlockPos.of(rPosTag.value());
                remoteFace = parsedFace;
                remoteLabel = rLabel;
            }

            MatterMonitorOptions options = MatterMonitorOptions.readCardNbtStrict(raw);
            if (options == null) return Optional.empty();

            return Optional.of(new MatterMonitorSetup(mode, targetOpt.orElse(null), tMode, warn, crit,
                    securityOpt.orElse(null), wallLinked, showBar, redstoneAlarm, sf, storageSlot, watchlist,
                    remoteDim, remotePos, remoteFace, remoteLabel, options));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    /** Returns {@code Optional.empty()} when absent, {@code Optional.of(key)} when valid, or {@code null} when malformed. */
    private @Nullable Optional<SubstanceKey> readSubstanceTargetStrict() {
        boolean hasId = raw.contains("target_id");
        boolean hasPhase = raw.contains("target_phase");
        if (!hasId && !hasPhase) return Optional.empty();
        if (hasId != hasPhase) return null;
        if (!(raw.get("target_id") instanceof StringTag idTag) || !(raw.get("target_phase") instanceof StringTag phaseTag)) {
            return null;
        }
        String rawId = idTag.value();
        String rawPhase = phaseTag.value();
        if (rawId.isEmpty() || rawId.length() > CellPartitionData.MAX_ID_LENGTH || rawPhase.isEmpty() || rawPhase.length() > 16) {
            return null;
        }
        try {
            var parsedId = dev.latrox.rematter.chemistry.SubstanceId.parse(rawId);
            if (parsedId.toString().length() > CellPartitionData.MAX_ID_LENGTH) return null;
            var parsedPhase = dev.latrox.rematter.chemistry.Phase.valueOf(rawPhase.toUpperCase(java.util.Locale.ROOT));
            return Optional.of(new SubstanceKey(parsedId, parsedPhase));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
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

    private static @Nullable RedstoneMode readSimpleRedstoneStrict(CompoundTag raw) {
        String rsRaw = readOptionalStringStrict(raw, "redstone_mode", "ignored", 32);
        if (rsRaw == null) return null;
        for (var rm : RedstoneMode.values()) {
            if (rm.getSerializedName().equals(rsRaw) && rm != RedstoneMode.PULSE) return rm;
        }
        return null;
    }

    public Optional<StorageBinSetup> storageBinSetup() {
        if (!kind().equals("storage_bin")) return Optional.empty();
        try {
            if (!(raw.get("source") instanceof StringTag srcTag)) return Optional.empty();
            StorageBinTier tier = null;
            for (var t : StorageBinTier.values()) if (t.id().equals(srcTag.value())) { tier = t; break; }
            if (tier == null) return Optional.empty();
            Boolean voidOv = readOptionalBooleanStrict(raw, "void_overflow", false);
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (voidOv == null || auto == null || rs == null) return Optional.empty();
            int sides = StorageBinSideMode.defaultPacked();
            if (raw.contains("side_modes")) {
                if (!(raw.get("side_modes") instanceof IntTag t) || !StorageBinSideMode.validPacked(t.value())) return Optional.empty();
                sides = t.value();
            }
            var sec = readOptionalSecurityStrict();
            if (sec == null) return Optional.empty();
            return Optional.of(new StorageBinSetup(tier, voidOv, sides, rs, auto, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<FluidPumpSetup> fluidPumpSetup() {
        if (!kind().equals("fluid_pump")) return Optional.empty();
        try {
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            Boolean replaceDrained = readOptionalBooleanStrict(raw, "replace_drained", true);
            Boolean paused = readOptionalBooleanStrict(raw, "paused", false);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (auto == null || replaceDrained == null || paused == null || rs == null) return Optional.empty();
            if (!(raw.get("ports") instanceof IntTag pt) || !PortSides.validPackedFluidPumpPorts(pt.value())) return Optional.empty();
            int ports = pt.value();
            var sec = readOptionalSecurityStrict();
            if (sec == null) return Optional.empty();
            return Optional.of(new FluidPumpSetup(ports, rs, auto, replaceDrained, paused, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<ChargingPadSetup> chargingPadSetup() {
        if (!kind().equals("charging_pad")) return Optional.empty();
        try {
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (auto == null || rs == null) return Optional.empty();
            if (!(raw.get("ports") instanceof IntTag pt) || !PortSides.validPackedChargingPadPorts(pt.value())) return Optional.empty();
            int ports = pt.value();
            var sec = readOptionalSecurityStrict();
            if (sec == null) return Optional.empty();
            return Optional.of(new ChargingPadSetup(ports, rs, auto, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<MatterVoidSetup> matterVoidSetup() {
        if (!kind().equals("matter_void")) return Optional.empty();
        try {
            Boolean wl = readOptionalBooleanStrict(raw, "filter_whitelist", false);
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            Boolean paused = readOptionalBooleanStrict(raw, "paused", true);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (wl == null || auto == null || paused == null || rs == null) return Optional.empty();
            if (!(raw.get("ports") instanceof IntTag pt) || !PortSides.validPackedMatterVoidPorts(pt.value())) return Optional.empty();
            int ports = pt.value();
            var ids = new LinkedHashSet<Identifier>();
            if (raw.contains("filters")) {
                if (!(raw.get("filters") instanceof ListTag listTag) || listTag.size() > MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                    return Optional.empty();
                }
                for (var entry : listTag) {
                    if (!(entry instanceof StringTag s) || s.value().isEmpty() || s.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                        return Optional.empty();
                    }
                    Identifier parsed = Identifier.tryParse(s.value());
                    if (parsed == null || parsed.getPath().isEmpty()
                            || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH
                            || !ids.add(parsed)) {
                        return Optional.empty();
                    }
                }
            }
            var sec = readOptionalSecurityStrict();
            if (sec == null) return Optional.empty();
            return Optional.of(new MatterVoidSetup(wl, List.copyOf(ids), ports, rs, auto, paused, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<PipeConnectorSetup> pipeConnectorSetup() {
        if (!kind().equals("pipe_connector")) return Optional.empty();
        try {
            if (!(raw.get("medium") instanceof StringTag medTag)) return Optional.empty();
            PipeMedium medium = null;
            for (var m : PipeMedium.values()) if (m.id().equals(medTag.value())) { medium = m; break; }
            if (medium == null) return Optional.empty();

            String overrideRaw = readOptionalStringStrict(raw, "side_override", "auto", 32);
            if (overrideRaw == null) return Optional.empty();
            PipeSideOverride sideOverride = null;
            for (var o : PipeSideOverride.values()) if (o.id().equals(overrideRaw)) { sideOverride = o; break; }
            if (sideOverride == null) return Optional.empty();

            String distRaw = readOptionalStringStrict(raw, "distribution", "round_robin", 32);
            if (distRaw == null || !PipeDistributionMode.validName(distRaw)) return Optional.empty();
            PipeDistributionMode dist = PipeDistributionMode.load(distRaw);

            Integer priority = readOptionalIntStrict(raw, "priority", 0,
                    PipeConnectorConfig.MIN_PRIORITY, PipeConnectorConfig.MAX_PRIORITY);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            Boolean wl = readOptionalBooleanStrict(raw, "filter_whitelist", false);
            if (priority == null || rs == null || wl == null) return Optional.empty();

            var ids = new LinkedHashSet<Identifier>();
            if (raw.contains("filters")) {
                if (!(raw.get("filters") instanceof ListTag listTag)
                        || listTag.size() > PipeConnectorConfig.MAX_FILTER_ENTRIES) {
                    return Optional.empty();
                }
                for (var entry : listTag) {
                    if (!(entry instanceof StringTag s) || s.value().isEmpty() || s.value().length() > CellPartitionData.MAX_ID_LENGTH) {
                        return Optional.empty();
                    }
                    Identifier parsed = Identifier.tryParse(s.value());
                    if (parsed == null || parsed.getPath().isEmpty()
                            || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH
                            || !ids.add(parsed)) {
                        return Optional.empty();
                    }
                }
            }
            var sec = readOptionalSecurityStrict();
            if (sec == null) return Optional.empty();
            return Optional.of(new PipeConnectorSetup(medium, sideOverride, dist, priority, rs, wl,
                    List.copyOf(ids), sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    public Optional<CellFilterSetup> cellFilterSetup() {
        if (!kind().equals("cell_filter")) return Optional.empty();
        try {
            if (!(raw.get("partition") instanceof CompoundTag partitionTag)) return Optional.empty();
            return new CellPartitionData(partitionTag).open().map(CellFilterSetup::new);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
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
