package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import dev.latrox.rematter.ReMatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Overworld-owned durable index of chunk anchors paused while their owner is offline
 * (when {@code onlyWhileOwnerOnline} is enabled) so anchors reactivate reliably even after a server restart.
 */
final class PausedAnchorsSavedData extends SavedData {
    static final int SCHEMA = 1;

    record SavedAnchor(ResourceKey<Level> dimension, BlockPos pos) {
        SavedAnchor { pos = pos.immutable(); }
    }

    private static final Codec<PausedAnchorsSavedData> CODEC = CompoundTag.CODEC.xmap(
            PausedAnchorsSavedData::fromTag,
            PausedAnchorsSavedData::toTag);
    private static final SavedDataType<PausedAnchorsSavedData> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "paused_chunk_anchors"),
            PausedAnchorsSavedData::new,
            CODEC);

    private final Map<UUID, Set<SavedAnchor>> pausedByOwner;
    /** O(1) reverse index so removeEverywhere avoids scanning all owners on idle/unpowered ticks. */
    private final Map<SavedAnchor, Set<UUID>> ownersByAnchor;
    private final @Nullable CompoundTag preservedUnknown;

    PausedAnchorsSavedData() {
        this(new HashMap<>(), null);
    }

    private PausedAnchorsSavedData(Map<UUID, Set<SavedAnchor>> pausedByOwner, @Nullable CompoundTag preservedUnknown) {
        this.pausedByOwner = pausedByOwner;
        this.ownersByAnchor = new HashMap<>();
        for (var entry : pausedByOwner.entrySet()) {
            for (var anchor : entry.getValue()) {
                this.ownersByAnchor.computeIfAbsent(anchor, ignored -> new HashSet<>()).add(entry.getKey());
            }
        }
        this.preservedUnknown = preservedUnknown;
    }

    static @Nullable PausedAnchorsSavedData get(@Nullable MinecraftServer server) {
        if (server == null) return null;
        var overworld = server.overworld();
        if (overworld == null) return null;
        return overworld.getDataStorage().computeIfAbsent(TYPE);
    }

    synchronized Set<SavedAnchor> entries(UUID owner) {
        var set = pausedByOwner.get(owner);
        return set == null || set.isEmpty() ? Set.of() : Set.copyOf(set);
    }

    synchronized void add(UUID owner, ResourceKey<Level> dimension, BlockPos pos) {
        if (preservedUnknown != null) return;
        var set = pausedByOwner.computeIfAbsent(owner, ignored -> new HashSet<>());
        var anchor = new SavedAnchor(dimension, pos);
        if (set.add(anchor)) {
            ownersByAnchor.computeIfAbsent(anchor, ignored -> new HashSet<>()).add(owner);
            setDirty();
        }
    }

    synchronized void addAll(UUID owner, Set<SavedAnchor> anchors) {
        if (preservedUnknown != null || anchors.isEmpty()) return;
        var set = pausedByOwner.computeIfAbsent(owner, ignored -> new HashSet<>());
        boolean changed = false;
        for (var anchor : anchors) {
            if (set.add(anchor)) {
                ownersByAnchor.computeIfAbsent(anchor, ignored -> new HashSet<>()).add(owner);
                changed = true;
            }
        }
        if (changed) setDirty();
    }

    synchronized void remove(UUID owner, ResourceKey<Level> dimension, BlockPos pos) {
        if (preservedUnknown != null) return;
        var target = new SavedAnchor(dimension, pos);
        var set = pausedByOwner.get(owner);
        if (set != null && set.remove(target)) {
            if (set.isEmpty()) pausedByOwner.remove(owner);
            var owners = ownersByAnchor.get(target);
            if (owners != null && owners.remove(owner) && owners.isEmpty()) ownersByAnchor.remove(target);
            setDirty();
        }
    }

    synchronized void removeEverywhere(ResourceKey<Level> dimension, BlockPos pos) {
        if (preservedUnknown != null) return;
        var target = new SavedAnchor(dimension, pos);
        var owners = ownersByAnchor.remove(target);
        if (owners == null || owners.isEmpty()) return;
        boolean changed = false;
        for (UUID owner : owners) {
            var set = pausedByOwner.get(owner);
            if (set != null && set.remove(target)) {
                changed = true;
                if (set.isEmpty()) pausedByOwner.remove(owner);
            }
        }
        if (changed) setDirty();
    }

    private static PausedAnchorsSavedData fromTag(CompoundTag tag) {
        if (tag.isEmpty()) return new PausedAnchorsSavedData();
        if (!(tag.get("schema") instanceof IntTag) || tag.getIntOr("schema", -1) != SCHEMA) {
            return new PausedAnchorsSavedData(new HashMap<>(), tag.copy());
        }
        var map = new HashMap<UUID, Set<SavedAnchor>>();
        var ownersTag = tag.getCompoundOrEmpty("owners");
        for (String key : ownersTag.keySet()) {
            UUID owner;
            try {
                owner = UUID.fromString(key);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            var list = ownersTag.getListOrEmpty(key);
            var set = new HashSet<SavedAnchor>();
            for (int i = 0; i < list.size(); i++) {
                var row = list.getCompoundOrEmpty(i);
                Identifier dimId = Identifier.tryParse(row.getStringOr("dim", ""));
                if (dimId == null || !row.contains("pos")) continue;
                ResourceKey<Level> dim = ResourceKey.create(Registries.DIMENSION, dimId);
                BlockPos pos = BlockPos.of(row.getLongOr("pos", 0L));
                set.add(new SavedAnchor(dim, pos));
            }
            if (!set.isEmpty()) map.put(owner, set);
        }
        return new PausedAnchorsSavedData(map, null);
    }

    private synchronized CompoundTag toTag() {
        if (preservedUnknown != null) return preservedUnknown.copy();
        var root = new CompoundTag();
        root.putInt("schema", SCHEMA);
        var ownersTag = new CompoundTag();
        for (var entry : pausedByOwner.entrySet()) {
            var list = new ListTag();
            for (var anchor : entry.getValue()) {
                var row = new CompoundTag();
                row.putString("dim", anchor.dimension().identifier().toString());
                row.putLong("pos", anchor.pos().asLong());
                list.add(row);
            }
            ownersTag.put(entry.getKey().toString(), list);
        }
        root.put("owners", ownersTag);
        return root;
    }
}
