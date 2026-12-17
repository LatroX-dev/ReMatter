package dev.latrox.rematter.energy;

import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** Server-side preferences travel with the player. Keep only the most recent console selections. */
final class QuantumViewHistory {
    private static final String KEY = "rematter:quantum_views_v1";
    private static final int LIMIT = 128;

    private QuantumViewHistory() {}

    static @Nullable UUID last(ServerPlayer player, @Nullable UUID console) {
        if (console == null) return null;
        var entries = player.getPersistentData().getCompoundOrEmpty(Player.PERSISTED_NBT_TAG).getListOrEmpty(KEY);
        for (var entry : entries) {
            if (entry instanceof CompoundTag row && console.equals(row.read("console", UUIDUtil.CODEC).orElse(null))) {
                return row.read("network", UUIDUtil.CODEC).orElse(null);
            }
        }
        return null;
    }

    static void remember(ServerPlayer player, UUID console, @Nullable UUID network) {
        var data = player.getPersistentData();
        var persisted = data.getCompoundOrEmpty(Player.PERSISTED_NBT_TAG);
        var entries = persisted.getListOrEmpty(KEY);
        entries.removeIf(entry -> entry instanceof CompoundTag row
                && console.equals(row.read("console", UUIDUtil.CODEC).orElse(null)));
        if (network != null) {
            var row = new CompoundTag();
            row.store("console", UUIDUtil.CODEC, console);
            row.store("network", UUIDUtil.CODEC, network);
            entries.add(row);
        }
        while (entries.size() > LIMIT) entries.removeFirst();
        if (entries.isEmpty()) persisted.remove(KEY);
        else persisted.put(KEY, entries);
        data.put(Player.PERSISTED_NBT_TAG, persisted);
    }
}
