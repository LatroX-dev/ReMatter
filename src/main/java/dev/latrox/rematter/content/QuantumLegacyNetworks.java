package dev.latrox.rematter.content;

import dev.latrox.rematter.content.MachinePortMode.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import org.jspecify.annotations.Nullable;

/** Version 1/2 controllers carried energy. Validate every member before importing any of them. */
record QuantumLegacyNetworks(CompoundTag raw, List<CompoundTag> entries, UUID source) {
    static @Nullable QuantumLegacyNetworks parse(CompoundTag raw) {
        var root = raw.read("network_id", UUIDUtil.CODEC).orElse(null);
        if (root == null || !QuantumNetwork.valid(raw)) return null;
        if (raw.getIntOr("schema", 1) == 1) {
            if (raw.contains("extra_networks") || raw.contains("port_networks") || raw.contains("charging_network")) return null;
            return new QuantumLegacyNetworks(raw, List.of(raw), root);
        }
        var extras = raw.getList("extra_networks").orElse(null);
        var faces = raw.getCompound("port_networks").orElse(null);
        if (extras == null || extras.isEmpty() || extras.size() >= 8 || faces == null) return null;
        var entries = new ArrayList<CompoundTag>();
        var ids = new ArrayList<UUID>();
        entries.add(raw);
        ids.add(root);
        for (var tag : extras) {
            if (!(tag instanceof CompoundTag entry) || !entry.contains("energy") || !QuantumNetwork.valid(entry)) return null;
            var id = entry.read("network_id", UUIDUtil.CODEC).orElse(null);
            if (id == null || ids.contains(id)) return null;
            ids.add(id);
            entries.add(entry);
        }
        int count = 0;
        for (var side : Side.values()) {
            if (!faces.contains(side.key())) continue;
            if (side == Side.FRONT || !ids.contains(faces.read(side.key(), UUIDUtil.CODEC).orElse(null))) return null;
            count++;
        }
        var source = raw.read("charging_network", UUIDUtil.CODEC).orElse(null);
        return count == faces.size() && ids.contains(source) ? new QuantumLegacyNetworks(raw, entries, source) : null;
    }

    List<UUID> migrate(QuantumNetworks registry, @Nullable UUID owner) {
        var networks = new ArrayList<QuantumNetwork>();
        for (var entry : entries) {
            var net = new QuantumNetwork(registry, entry.read("network_id", UUIDUtil.CODEC).orElseThrow(), owner);
            if (!net.load(entry)) return List.of();
            networks.add(net);
        }
        if (!registry.migrate(networks)) return List.of();
        return networks.stream().map(QuantumNetwork::id).toList();
    }
}
