package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.ConfigurationCardData.CellFilterSetup;
import dev.latrox.rematter.content.ConfigurationCardData.ChargingPadSetup;
import dev.latrox.rematter.content.ConfigurationCardData.EmitterSetup;
import dev.latrox.rematter.content.ConfigurationCardData.EnergyCubeSetup;
import dev.latrox.rematter.content.ConfigurationCardData.FluidPumpSetup;
import dev.latrox.rematter.content.ConfigurationCardData.LinkOrigin;
import dev.latrox.rematter.content.ConfigurationCardData.MachineSetup;
import dev.latrox.rematter.content.ConfigurationCardData.MatterMonitorSetup;
import dev.latrox.rematter.content.ConfigurationCardData.MatterVoidSetup;
import dev.latrox.rematter.content.ConfigurationCardData.MonitorTarget;
import dev.latrox.rematter.content.ConfigurationCardData.PipeConnectorSetup;
import dev.latrox.rematter.content.ConfigurationCardData.PipeValveSetup;
import dev.latrox.rematter.content.ConfigurationCardData.PressurizedTankSetup;
import dev.latrox.rematter.content.ConfigurationCardData.StorageBinSetup;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

/** Reads only validated card fields. Unknown schemas and malformed values cannot be pasted. */
final class ConfigurationCardReader {
    private ConfigurationCardReader() {}

    static boolean hasValidApplyMask(CompoundTag raw) {
        if (!raw.contains("apply_mask")) return true;
        return raw.get("apply_mask") instanceof IntTag maskTag && (maskTag.value() & ~ConfigurationCardData.MASK_ALL) == 0;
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
    private static @Nullable Optional<SecurityMode> readOptionalSecurityStrict(CompoundTag raw) {
        if (!raw.contains("security")) return Optional.empty();
        if (raw.get("security") instanceof StringTag s && SecurityMode.validName(s.value())) {
            return Optional.of(SecurityMode.load(s.value()));
        }
        return null;
    }

    static String kind(CompoundTag raw) {
        if (!(raw.get("schema") instanceof IntTag schemaTag) || schemaTag.value() != ConfigurationCardData.SCHEMA) return "invalid";
        if (!hasValidApplyMask(raw)) return "invalid";
        return raw.get("kind") instanceof StringTag kindTag ? kindTag.value() : "invalid";
    }

    static Optional<LinkOrigin> linkOrigin(CompoundTag raw) {
        if (!kind(raw).equals("link")) return Optional.empty();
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

    static Optional<MachineSetup> machineSetup(CompoundTag raw) {
        if (!kind(raw).equals("machine")) return Optional.empty();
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

            var securityOpt = readOptionalSecurityStrict(raw);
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

    static Optional<EnergyCubeSetup> energyCubeSetup(CompoundTag raw) {
        if (!kind(raw).equals("energy_cube")) return Optional.empty();
        try {
            if (!(raw.get("source") instanceof StringTag sourceTag)) return Optional.empty();
            String sourceId = sourceTag.value();
            EnergyCubeTier tier = null;
            for (var candidate : EnergyCubeTier.values()) if (candidate.id().equals(sourceId)) { tier = candidate; break; }
            if (tier == null) return Optional.empty();
            Integer sides = readOptionalIntStrict(raw, "sides", 0, 0, (1 << 12) - 1);
            if (sides == null) return Optional.empty();
            var securityOpt = readOptionalSecurityStrict(raw);
            if (securityOpt == null) return Optional.empty();
            return Optional.of(new EnergyCubeSetup(tier, sides, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<EmitterSetup> levelEmitterSetup(CompoundTag raw) {
        if (!kind(raw).equals("level_emitter")) return Optional.empty();
        try {
            String modeRaw = readOptionalStringStrict(raw, "sensor_mode", "substance", 32);
            if (modeRaw == null) return Optional.empty();
            var mode = MatterLevelEmitterBlockEntity.SensorMode.tryLoad(modeRaw);
            if (mode == null) return Optional.empty();

            var targetOpt = readSubstanceTargetStrict(raw);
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
            var securityOpt = readOptionalSecurityStrict(raw);
            if (threshold == null || emitBelow == null || hysteresis == null || resetThreshold == null || securityOpt == null) {
                return Optional.empty();
            }
            return Optional.of(new EmitterSetup(mode, targetOpt.orElse(null), resourceFilter,
                    threshold, emitBelow, hysteresis, resetThreshold, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<PressurizedTankSetup> pressurizedTankSetup(CompoundTag raw) {
        if (!kind(raw).equals("pressurized_tank")) return Optional.empty();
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

            var securityOpt = readOptionalSecurityStrict(raw);
            if (securityOpt == null) return Optional.empty();

            return Optional.of(new PressurizedTankSetup(tier, mode, filter, voidExcess, ports, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<PipeValveSetup> pipeValveSetup(CompoundTag raw) {
        if (!kind(raw).equals("pipe_valve")) return Optional.empty();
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

            var securityOpt = readOptionalSecurityStrict(raw);
            if (securityOpt == null) return Optional.empty();

            return Optional.of(new PipeValveSetup(gate, dir, rate, whitelist, ids, securityOpt.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<MonitorTarget> monitorTarget(CompoundTag raw) {
        if (!kind(raw).equals("monitor_target")) return Optional.empty();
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

    static Optional<MatterMonitorSetup> matterMonitorSetup(CompoundTag raw) {
        if (!kind(raw).equals("matter_monitor")) return Optional.empty();
        try {
            String modeRaw = readOptionalStringStrict(raw, "mode", "substance", 32);
            String tModeRaw = readOptionalStringStrict(raw, "threshold_mode", "off", 32);
            String sfRaw = readOptionalStringStrict(raw, "storage_filter", "auto", 32);
            if (modeRaw == null || tModeRaw == null || sfRaw == null) return Optional.empty();
            var mode = MatterMonitorBlockEntity.DisplayMode.tryLoad(modeRaw);
            var tMode = MatterMonitorBlockEntity.ThresholdMode.tryLoad(tModeRaw);
            var sf = MatterMonitorBlockEntity.StorageFilter.tryLoad(sfRaw);
            if (mode == null || tMode == null || sf == null) return Optional.empty();

            var targetOpt = readSubstanceTargetStrict(raw);
            if (targetOpt == null) return Optional.empty();

            Integer warn = readOptionalIntStrict(raw, "warn_threshold", 30, 0, 100);
            Integer crit = readOptionalIntStrict(raw, "crit_threshold", 10, 0, 100);
            Boolean wallLinked = readOptionalBooleanStrict(raw, "wall_linked", true);
            Boolean showBar = readOptionalBooleanStrict(raw, "show_bar", true);
            Boolean redstoneAlarm = readOptionalBooleanStrict(raw, "redstone_alarm", false);
            Integer storageSlot = readOptionalIntStrict(raw, "storage_slot", 0, 0, MatterMonitorWall.MAX_STORAGE_SLOT);
            var securityOpt = readOptionalSecurityStrict(raw);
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
    private static @Nullable Optional<SubstanceKey> readSubstanceTargetStrict(CompoundTag raw) {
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

    private static @Nullable RedstoneMode readSimpleRedstoneStrict(CompoundTag raw) {
        String rsRaw = readOptionalStringStrict(raw, "redstone_mode", "ignored", 32);
        if (rsRaw == null) return null;
        for (var rm : RedstoneMode.values()) {
            if (rm.getSerializedName().equals(rsRaw) && rm != RedstoneMode.PULSE) return rm;
        }
        return null;
    }

    static Optional<StorageBinSetup> storageBinSetup(CompoundTag raw) {
        if (!kind(raw).equals("storage_bin")) return Optional.empty();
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
            var sec = readOptionalSecurityStrict(raw);
            if (sec == null) return Optional.empty();
            return Optional.of(new StorageBinSetup(tier, voidOv, sides, rs, auto, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<FluidPumpSetup> fluidPumpSetup(CompoundTag raw) {
        if (!kind(raw).equals("fluid_pump")) return Optional.empty();
        try {
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            Boolean replaceDrained = readOptionalBooleanStrict(raw, "replace_drained", true);
            Boolean paused = readOptionalBooleanStrict(raw, "paused", false);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (auto == null || replaceDrained == null || paused == null || rs == null) return Optional.empty();
            if (!(raw.get("ports") instanceof IntTag pt) || !PortSides.validPackedFluidPumpPorts(pt.value())) return Optional.empty();
            int ports = pt.value();
            var sec = readOptionalSecurityStrict(raw);
            if (sec == null) return Optional.empty();
            return Optional.of(new FluidPumpSetup(ports, rs, auto, replaceDrained, paused, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<ChargingPadSetup> chargingPadSetup(CompoundTag raw) {
        if (!kind(raw).equals("charging_pad")) return Optional.empty();
        try {
            Boolean auto = readOptionalBooleanStrict(raw, "automation", true);
            RedstoneMode rs = readSimpleRedstoneStrict(raw);
            if (auto == null || rs == null) return Optional.empty();
            if (!(raw.get("ports") instanceof IntTag pt) || !PortSides.validPackedChargingPadPorts(pt.value())) return Optional.empty();
            int ports = pt.value();
            var sec = readOptionalSecurityStrict(raw);
            if (sec == null) return Optional.empty();
            return Optional.of(new ChargingPadSetup(ports, rs, auto, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<MatterVoidSetup> matterVoidSetup(CompoundTag raw) {
        if (!kind(raw).equals("matter_void")) return Optional.empty();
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
            var sec = readOptionalSecurityStrict(raw);
            if (sec == null) return Optional.empty();
            return Optional.of(new MatterVoidSetup(wl, List.copyOf(ids), ports, rs, auto, paused, sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<PipeConnectorSetup> pipeConnectorSetup(CompoundTag raw) {
        if (!kind(raw).equals("pipe_connector")) return Optional.empty();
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
            var sec = readOptionalSecurityStrict(raw);
            if (sec == null) return Optional.empty();
            return Optional.of(new PipeConnectorSetup(medium, sideOverride, dist, priority, rs, wl,
                    List.copyOf(ids), sec.orElse(null)));
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }

    static Optional<CellFilterSetup> cellFilterSetup(CompoundTag raw) {
        if (!kind(raw).equals("cell_filter")) return Optional.empty();
        try {
            if (!(raw.get("partition") instanceof CompoundTag partitionTag)) return Optional.empty();
            return new CellPartitionData(partitionTag).open().map(CellFilterSetup::new);
        } catch (RuntimeException invalid) {
            return Optional.empty();
        }
    }
}
