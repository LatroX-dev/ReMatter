package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/**
 * Per-side built-in connector configuration for a Transport Pipe arm (Item, Fluid, or Gas).
 * Supports distribution policy (Round-Robin / Nearest First / Farthest First), destination priority (-4..+4),
 * per-arm Redstone gating (Ignored / High / Low), and an 8-entry Whitelist/Blacklist resource filter.
 */
public record PipeConnectorConfig(
        PipeDistributionMode distribution,
        int priority,
        RedstoneMode redstoneMode,
        boolean filterWhitelist,
        List<Identifier> filterIds
) {
    public static final int MIN_PRIORITY = -4;
    public static final int MAX_PRIORITY = 4;
    public static final int MAX_FILTER_ENTRIES = 8;

    public static final PipeConnectorConfig DEFAULT = new PipeConnectorConfig(
            PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.IGNORED, false, List.of());

    private static final Set<String> VALID_KEYS = Set.of("distribution", "priority", "redstone", "whitelist", "filters");

    public PipeConnectorConfig {
        distribution = distribution == null ? PipeDistributionMode.ROUND_ROBIN : distribution;
        priority = Math.clamp(priority, MIN_PRIORITY, MAX_PRIORITY);
        redstoneMode = (redstoneMode == null || redstoneMode == RedstoneMode.PULSE)
                ? RedstoneMode.IGNORED : redstoneMode;
        if (filterIds == null || filterIds.isEmpty()) {
            filterIds = List.of();
        } else {
            var clean = new LinkedHashSet<Identifier>();
            for (Identifier id : filterIds) {
                if (id != null && !id.getPath().isEmpty() && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                    clean.add(id);
                    if (clean.size() >= MAX_FILTER_ENTRIES) break;
                }
            }
            filterIds = List.copyOf(clean);
        }
    }

    public boolean isDefault() {
        return equals(DEFAULT);
    }

    public boolean allowsResource(@Nullable Identifier primaryId, @Nullable Identifier secondaryId) {
        if (filterIds.isEmpty()) {
            return !filterWhitelist;
        }
        boolean listed = (primaryId != null && filterIds.contains(primaryId))
                || (secondaryId != null && filterIds.contains(secondaryId));
        return filterWhitelist ? listed : !listed;
    }

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        if (distribution != PipeDistributionMode.ROUND_ROBIN) tag.putString("distribution", distribution.getSerializedName());
        if (priority != 0) tag.putInt("priority", priority);
        if (redstoneMode != RedstoneMode.IGNORED) tag.putString("redstone", redstoneMode.getSerializedName());
        if (filterWhitelist) tag.putBoolean("whitelist", true);
        if (!filterIds.isEmpty()) {
            ListTag list = new ListTag();
            for (Identifier id : filterIds) list.add(StringTag.valueOf(id.toString()));
            tag.put("filters", list);
        }
        return tag;
    }

    /** Strictly parses a connector compound; returns {@code null} on any malformed, unknown, or out-of-range field. */
    public static @Nullable PipeConnectorConfig fromTagStrict(CompoundTag tag) {
        for (String key : tag.keySet()) {
            if (!VALID_KEYS.contains(key)) return null;
        }
        PipeDistributionMode dist = PipeDistributionMode.ROUND_ROBIN;
        if (tag.contains("distribution")) {
            if (!(tag.get("distribution") instanceof StringTag s) || !PipeDistributionMode.validName(s.value())) return null;
            dist = PipeDistributionMode.load(s.value());
        }
        int prio = 0;
        if (tag.contains("priority")) {
            if (!(tag.get("priority") instanceof IntTag i)) return null;
            prio = i.value();
            if (prio < MIN_PRIORITY || prio > MAX_PRIORITY) return null;
        }
        RedstoneMode rs = RedstoneMode.IGNORED;
        if (tag.contains("redstone")) {
            if (!(tag.get("redstone") instanceof StringTag s) || !RedstoneMode.validSimpleName(s.value())) return null;
            rs = RedstoneMode.loadSimple(s.value());
        }
        boolean wl = false;
        if (tag.contains("whitelist")) {
            if (!(tag.get("whitelist") instanceof ByteTag b) || (b.value() != 0 && b.value() != 1)) return null;
            wl = b.value() == 1;
        }
        List<Identifier> filters = List.of();
        if (tag.contains("filters")) {
            if (!(tag.get("filters") instanceof ListTag listTag) || listTag.size() > MAX_FILTER_ENTRIES) return null;
            var seen = new LinkedHashSet<Identifier>(listTag.size());
            for (var el : listTag) {
                if (!(el instanceof StringTag s)) return null;
                String raw = s.value();
                if (raw.isEmpty() || raw.length() > CellPartitionData.MAX_ID_LENGTH) return null;
                Identifier parsed = Identifier.tryParse(raw);
                if (parsed == null || parsed.getPath().isEmpty()
                        || parsed.toString().length() > CellPartitionData.MAX_ID_LENGTH
                        || !seen.add(parsed)) {
                    return null;
                }
            }
            filters = List.copyOf(seen);
        }
        return new PipeConnectorConfig(dist, prio, rs, wl, filters);
    }

    public void encode(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(distribution.ordinal());
        buf.writeVarInt(priority);
        buf.writeVarInt(redstoneMode.ordinal());
        buf.writeBoolean(filterWhitelist);
        buf.writeVarInt(filterIds.size());
        for (Identifier id : filterIds) {
            buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
        }
    }

    /** Tolerant display decoder for server->client UI snapshots. */
    public static PipeConnectorConfig decode(RegistryFriendlyByteBuf buf) {
        PipeDistributionMode dist = PipeDistributionMode.byIndex(buf.readVarInt());
        int prio = Math.clamp(buf.readVarInt(), MIN_PRIORITY, MAX_PRIORITY);
        RedstoneMode rs = RedstoneMode.byIndex(buf.readVarInt());
        if (rs == RedstoneMode.PULSE) rs = RedstoneMode.IGNORED;
        boolean wl = buf.readBoolean();
        int count = Math.clamp(buf.readVarInt(), 0, MAX_FILTER_ENTRIES);
        var ids = new ArrayList<Identifier>(count);
        for (int i = 0; i < count; i++) {
            Identifier id = Identifier.tryParse(buf.readUtf(CellPartitionData.MAX_ID_LENGTH));
            if (id != null && !id.getPath().isEmpty() && id.toString().length() <= CellPartitionData.MAX_ID_LENGTH) {
                ids.add(id);
            }
        }
        return new PipeConnectorConfig(dist, prio, rs, wl, ids);
    }

    /** Strict client->server write decoder; throws IllegalArgumentException on any invalid, out-of-range, or duplicate field. */
    public static PipeConnectorConfig decodeStrict(RegistryFriendlyByteBuf buf) {
        int distOrd = buf.readVarInt();
        PipeDistributionMode[] distVals = PipeDistributionMode.values();
        if (distOrd < 0 || distOrd >= distVals.length) {
            throw new IllegalArgumentException("Invalid pipe distribution mode: " + distOrd);
        }
        int prio = buf.readVarInt();
        if (prio < MIN_PRIORITY || prio > MAX_PRIORITY) {
            throw new IllegalArgumentException("Invalid pipe priority: " + prio);
        }
        int rsOrd = buf.readVarInt();
        RedstoneMode[] rsVals = RedstoneMode.values();
        if (rsOrd < 0 || rsOrd >= rsVals.length || rsVals[rsOrd] == RedstoneMode.PULSE) {
            throw new IllegalArgumentException("Invalid pipe redstone mode: " + rsOrd);
        }
        boolean wl = buf.readBoolean();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_FILTER_ENTRIES) {
            throw new IllegalArgumentException("Invalid pipe filter count: " + count);
        }
        var seen = new LinkedHashSet<Identifier>(count);
        for (int i = 0; i < count; i++) {
            String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
            Identifier id = raw.isEmpty() ? null : Identifier.tryParse(raw);
            if (id == null || id.getPath().isEmpty()
                    || id.toString().length() > CellPartitionData.MAX_ID_LENGTH
                    || !seen.add(id)) {
                throw new IllegalArgumentException("Invalid or duplicate pipe filter entry: " + raw);
            }
        }
        return new PipeConnectorConfig(distVals[distOrd], prio, rsVals[rsOrd], wl, List.copyOf(seen));
    }
}
