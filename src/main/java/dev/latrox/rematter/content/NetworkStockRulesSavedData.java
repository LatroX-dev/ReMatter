package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Overworld-owned per-owner central auto-stocking Standing Rules and saved Terminal Batch Presets.
 * Unknown schemas remain preserved across reloads.
 */
public final class NetworkStockRulesSavedData extends SavedData {
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_RULES_PER_OWNER = 64;
    public static final int MAX_PRESETS_PER_OWNER = 32;
    public static final long MAX_MIN_STOCK = 1_000_000_000_000L;
    public static final int MAX_BATCH_SIZE = 64;
    public static final int MAX_NAME_LENGTH = 48;
    // Must fit the full canonical key ("substance|" + MAX_SUBSTANCE_ID_LENGTH + "|liquid") without truncation.
    public static final int MAX_ID_LENGTH = MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH + 32;
    public static final int MAX_PHASE_LENGTH = 8;

    private static String normalizePhase(@Nullable String raw) {
        if (raw == null) return "";
        return switch (raw.strip().toLowerCase(Locale.ROOT)) {
            case "solid" -> "solid";
            case "liquid" -> "liquid";
            case "gas" -> "gas";
            default -> "";
        };
    }

    public record StandingRule(
            String id,
            TargetKind targetKind,
            String targetId,
            String phase,
            long minStock,
            int batchSize,
            boolean enabled) {
        public StandingRule {
            targetKind = Objects.requireNonNull(targetKind);
            targetId = targetId == null ? "" : targetId.strip();
            phase = targetKind == TargetKind.SUBSTANCE ? normalizePhase(phase) : "";
            // Derive canonical rule ID strictly from the normalized target without silent truncation so keys never collide.
            String canonical = keyFor(targetKind, targetId, phase);
            id = canonical.length() <= MAX_ID_LENGTH ? canonical : "";
            minStock = Math.clamp(minStock, 1L, MAX_MIN_STOCK);
            batchSize = Math.clamp(batchSize, 1, MAX_BATCH_SIZE);
        }

        public static String keyFor(TargetKind kind, String targetId, String phase) {
            String cleanTarget = targetId == null ? "" : targetId.strip();
            String cleanPhase = kind == TargetKind.SUBSTANCE ? normalizePhase(phase) : "";
            return kind.name().toLowerCase(Locale.ROOT) + "|" + cleanTarget + "|" + cleanPhase;
        }

        public boolean valid() {
            if (targetKind != TargetKind.SUBSTANCE) return false;
            String canonical = keyFor(targetKind, targetId, phase);
            if (id.isEmpty() || id.length() > MAX_ID_LENGTH || !id.equals(canonical)
                    || targetId.isEmpty() || targetId.length() > MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH
                    || phase.length() > MAX_PHASE_LENGTH
                    || !StockQuery.PHASES.contains(phase)) {
                return false;
            }
            try {
                SubstanceId.parse(targetId);
                return true;
            } catch (RuntimeException invalid) {
                return false;
            }
        }
    }

    public record BatchPreset(
            String name,
            TargetKind targetKind,
            String targetId,
            String phase,
            int batches) {
        public BatchPreset {
            name = sanitizeName(name);
            targetKind = Objects.requireNonNull(targetKind);
            targetId = targetId == null ? "" : targetId.strip();
            phase = targetKind == TargetKind.SUBSTANCE ? normalizePhase(phase) : "";
            batches = Math.clamp(batches, 1, TerminalBatchPlanner.MAX_REQUEST_BATCHES);
        }

        public boolean valid() {
            if (name.isEmpty() || name.length() > MAX_NAME_LENGTH
                    || targetId.isEmpty() || targetId.length() > MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH
                    || phase.length() > MAX_PHASE_LENGTH) {
                return false;
            }
            if (targetKind == TargetKind.SUBSTANCE && !StockQuery.PHASES.contains(phase)) return false;
            if (targetKind != TargetKind.SUBSTANCE && !phase.isEmpty()) return false;
            try {
                SubstanceId.parse(targetId);
                return true;
            } catch (RuntimeException invalid) {
                return false;
            }
        }
    }

    private static final Codec<NetworkStockRulesSavedData> CODEC = CompoundTag.CODEC.xmap(
            NetworkStockRulesSavedData::fromTag,
            NetworkStockRulesSavedData::toTag);
    private static final SavedDataType<NetworkStockRulesSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "network_stock_rules"),
            NetworkStockRulesSavedData::new,
            CODEC);

    private final Map<UUID, Map<String, StandingRule>> rulesByOwner;
    private final Map<UUID, Map<String, BatchPreset>> presetsByOwner;
    private final CompoundTag preservedUnknownRaw;

    public NetworkStockRulesSavedData() {
        this(new HashMap<>(), new HashMap<>(), null);
    }

    private NetworkStockRulesSavedData(
            Map<UUID, Map<String, StandingRule>> rulesByOwner,
            Map<UUID, Map<String, BatchPreset>> presetsByOwner,
            CompoundTag preservedUnknownRaw) {
        this.rulesByOwner = rulesByOwner;
        this.presetsByOwner = presetsByOwner;
        this.preservedUnknownRaw = preservedUnknownRaw;
    }

    public static NetworkStockRulesSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public List<StandingRule> rules(UUID owner) {
        if (owner == null) return List.of();
        var map = rulesByOwner.get(owner);
        return map == null ? List.of() : List.copyOf(map.values());
    }

    public List<BatchPreset> presets(UUID owner) {
        if (owner == null) return List.of();
        var map = presetsByOwner.get(owner);
        return map == null ? List.of() : List.copyOf(map.values());
    }

    public boolean upsertRule(UUID owner, StandingRule rule) {
        if (preservedUnknownRaw != null || owner == null || rule == null || !rule.valid()) return false;
        var own = rulesByOwner.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
        if (!own.containsKey(rule.id()) && own.size() >= MAX_RULES_PER_OWNER) return false;
        StandingRule prev = own.put(rule.id(), rule);
        if (rule.equals(prev)) return false;
        setDirty();
        return true;
    }

    public boolean removeRule(UUID owner, String ruleId) {
        if (preservedUnknownRaw != null || owner == null || ruleId == null || ruleId.isEmpty()) return false;
        var own = rulesByOwner.get(owner);
        if (own == null || own.remove(ruleId) == null) return false;
        if (own.isEmpty()) rulesByOwner.remove(owner);
        setDirty();
        return true;
    }

    public boolean savePreset(UUID owner, BatchPreset preset) {
        if (preservedUnknownRaw != null || owner == null || preset == null || !preset.valid()) return false;
        var own = presetsByOwner.computeIfAbsent(owner, ignored -> new LinkedHashMap<>());
        if (!own.containsKey(preset.name()) && own.size() >= MAX_PRESETS_PER_OWNER) return false;
        BatchPreset prev = own.put(preset.name(), preset);
        if (preset.equals(prev)) return false;
        setDirty();
        return true;
    }

    public boolean deletePreset(UUID owner, String name) {
        if (preservedUnknownRaw != null || owner == null || name == null || name.isEmpty()) return false;
        var own = presetsByOwner.get(owner);
        if (own == null || own.remove(name) == null) return false;
        if (own.isEmpty()) presetsByOwner.remove(owner);
        setDirty();
        return true;
    }

    public static String sanitizeName(String raw) {
        if (raw == null) return "";
        String clean = raw.replace('\n', ' ').replace('\r', ' ').strip();
        if (clean.length() > MAX_NAME_LENGTH) clean = clean.substring(0, MAX_NAME_LENGTH).strip();
        return clean;
    }

    public static String sanitizeId(String raw) {
        if (raw == null) return "";
        String clean = raw.strip();
        return clean.length() > MAX_ID_LENGTH ? "" : clean;
    }

    public CompoundTag toTag() {
        if (preservedUnknownRaw != null) return preservedUnknownRaw.copy();
        var root = new CompoundTag();
        root.putInt("schema", SCHEMA_VERSION);
        var rulesTag = new CompoundTag();
        new TreeMap<>(rulesByOwner).forEach((uuid, map) -> {
            if (map.isEmpty()) return;
            var list = new ListTag();
            for (StandingRule r : map.values()) {
                var row = new CompoundTag();
                row.putString("id", r.id());
                row.putString("kind", r.targetKind().name());
                row.putString("target", r.targetId());
                row.putString("phase", r.phase());
                row.putLong("min_stock", r.minStock());
                row.putInt("batch_size", r.batchSize());
                row.putBoolean("enabled", r.enabled());
                list.add(row);
            }
            if (!list.isEmpty()) rulesTag.put(uuid.toString(), list);
        });
        root.put("rules", rulesTag);

        var presetsTag = new CompoundTag();
        new TreeMap<>(presetsByOwner).forEach((uuid, map) -> {
            if (map.isEmpty()) return;
            var list = new ListTag();
            for (BatchPreset p : map.values()) {
                var row = new CompoundTag();
                row.putString("name", p.name());
                row.putString("kind", p.targetKind().name());
                row.putString("target", p.targetId());
                row.putString("phase", p.phase());
                row.putInt("batches", p.batches());
                list.add(row);
            }
            if (!list.isEmpty()) presetsTag.put(uuid.toString(), list);
        });
        root.put("presets", presetsTag);
        return root;
    }

    public static NetworkStockRulesSavedData fromTag(CompoundTag raw) {
        if (raw == null || raw.isEmpty()) return new NetworkStockRulesSavedData();
        if (!(raw.get("schema") instanceof IntTag) || raw.getIntOr("schema", -1) != SCHEMA_VERSION) {
            ReMatter.LOGGER.warn("Preserving unreadable NetworkStockRulesSavedData schema");
            return new NetworkStockRulesSavedData(new HashMap<>(), new HashMap<>(), raw.copy());
        }
        try {
            var rulesMap = new HashMap<UUID, Map<String, StandingRule>>();
            var rulesTag = raw.getCompound("rules").orElseGet(CompoundTag::new);
            for (String uuidStr : rulesTag.keySet()) {
                UUID uuid = UUID.fromString(uuidStr);
                var list = rulesTag.getList(uuidStr).orElseGet(ListTag::new);
                var own = new LinkedHashMap<String, StandingRule>();
                for (int i = 0; i < Math.min(MAX_RULES_PER_OWNER, list.size()); i++) {
                    var row = list.getCompound(i).orElse(null);
                    if (row == null) continue;
                    var kind = parseKind(row.getStringOr("kind", "SUBSTANCE"));
                    var rule = new StandingRule(
                            row.getStringOr("id", ""),
                            kind,
                            row.getStringOr("target", ""),
                            row.getStringOr("phase", ""),
                            row.getLongOr("min_stock", 1_000L),
                            row.getIntOr("batch_size", 1),
                            row.getBooleanOr("enabled", true));
                    if (rule.valid()) own.put(rule.id(), rule);
                }
                if (!own.isEmpty()) rulesMap.put(uuid, own);
            }

            var presetsMap = new HashMap<UUID, Map<String, BatchPreset>>();
            var presetsTag = raw.getCompound("presets").orElseGet(CompoundTag::new);
            for (String uuidStr : presetsTag.keySet()) {
                UUID uuid = UUID.fromString(uuidStr);
                var list = presetsTag.getList(uuidStr).orElseGet(ListTag::new);
                var own = new LinkedHashMap<String, BatchPreset>();
                for (int i = 0; i < Math.min(MAX_PRESETS_PER_OWNER, list.size()); i++) {
                    var row = list.getCompound(i).orElse(null);
                    if (row == null) continue;
                    var kind = parseKind(row.getStringOr("kind", "SYNTHESIS_ITEM"));
                    var preset = new BatchPreset(
                            row.getStringOr("name", ""),
                            kind,
                            row.getStringOr("target", ""),
                            row.getStringOr("phase", ""),
                            row.getIntOr("batches", 1));
                    if (preset.valid()) own.put(preset.name(), preset);
                }
                if (!own.isEmpty()) presetsMap.put(uuid, own);
            }
            return new NetworkStockRulesSavedData(rulesMap, presetsMap, null);
        } catch (RuntimeException invalid) {
            ReMatter.LOGGER.warn("Preserving malformed NetworkStockRulesSavedData tag", invalid);
            return new NetworkStockRulesSavedData(new HashMap<>(), new HashMap<>(), raw.copy());
        }
    }

    private static TargetKind parseKind(String raw) {
        try {
            return TargetKind.valueOf(raw.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return TargetKind.SUBSTANCE;
        }
    }
}
