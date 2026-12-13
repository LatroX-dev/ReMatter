package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Per-dimension durable queue of deferred Matter Monitor redstone neighbor-update targets
 * paused at unloaded chunk boundaries so falling edges are never lost across chunk unloads,
 * monitor removal, or server restarts (P1-02 / P2-01).
 */
final class MatterMonitorAlarmSavedData extends SavedData {
    static final int SCHEMA = 1;

    private static final Codec<MatterMonitorAlarmSavedData> CODEC = CompoundTag.CODEC.xmap(
            MatterMonitorAlarmSavedData::fromTag,
            MatterMonitorAlarmSavedData::toTag);
    private static final SavedDataType<MatterMonitorAlarmSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "monitor_alarm_updates"),
            MatterMonitorAlarmSavedData::new,
            CODEC);

    private final LinkedHashSet<BlockPos> pending;
    private final @Nullable CompoundTag preservedUnknown;

    MatterMonitorAlarmSavedData() {
        this(new LinkedHashSet<>(), null);
    }

    private MatterMonitorAlarmSavedData(LinkedHashSet<BlockPos> pending, @Nullable CompoundTag preservedUnknown) {
        this.pending = pending;
        this.preservedUnknown = preservedUnknown;
    }

    static @Nullable MatterMonitorAlarmSavedData getExisting(ServerLevel level) {
        return level.getDataStorage().get(TYPE);
    }

    static MatterMonitorAlarmSavedData getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(TYPE);
    }

    boolean isEmpty() {
        return pending.isEmpty();
    }

    int size() {
        return pending.size();
    }

    void add(BlockPos pos) {
        if (preservedUnknown != null) return;
        BlockPos immutable = pos.immutable();
        if (pending.add(immutable)) {
            setDirty();
        }
    }

    void remove(BlockPos pos) {
        if (preservedUnknown != null) return;
        if (pending.remove(pos)) {
            setDirty();
        }
    }

    List<BlockPos> snapshot() {
        return pending.isEmpty() ? List.of() : new ArrayList<>(pending);
    }

    void removeAll(Set<BlockPos> flushed) {
        if (preservedUnknown != null || flushed.isEmpty()) return;
        if (pending.removeAll(flushed)) {
            setDirty();
        }
    }

    private static MatterMonitorAlarmSavedData fromTag(CompoundTag tag) {
        if (tag.isEmpty()) return new MatterMonitorAlarmSavedData();
        if (!(tag.get("schema") instanceof IntTag) || tag.getIntOr("schema", -1) != SCHEMA) {
            return new MatterMonitorAlarmSavedData(new LinkedHashSet<>(), tag.copy());
        }
        var set = new LinkedHashSet<BlockPos>();
        if (tag.get("targets") instanceof LongArrayTag arr) {
            long[] values = arr.getAsLongArray();
            for (long packed : values) {
                set.add(BlockPos.of(packed));
            }
        }
        return new MatterMonitorAlarmSavedData(set, null);
    }

    private CompoundTag toTag() {
        if (preservedUnknown != null) return preservedUnknown.copy();
        var root = new CompoundTag();
        root.putInt("schema", SCHEMA);
        if (!pending.isEmpty()) {
            long[] packed = new long[pending.size()];
            int i = 0;
            for (BlockPos pos : pending) {
                packed[i++] = pos.asLong();
            }
            root.putLongArray("targets", packed);
        }
        return root;
    }
}
