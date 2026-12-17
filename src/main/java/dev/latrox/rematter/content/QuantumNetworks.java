package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.jspecify.annotations.Nullable;

/** One world-wide registry. Only loaded connectors and enabled chargers enter the routing schedule. */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class QuantumNetworks extends SavedData {
    private static final SavedDataType<QuantumNetworks> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_networks"), QuantumNetworks::new,
            CompoundTag.CODEC.xmap(QuantumNetworks::fromTag, QuantumNetworks::toTag));
    private final Map<UUID, QuantumNetwork> saved = new LinkedHashMap<>();
    private final Set<UUID> imported = new HashSet<>();
    private final Map<UUID, Group> groups = new HashMap<>();
    private final Map<UUID, QuantumNetwork> active = new LinkedHashMap<>();
    private List<List<QuantumNetwork>> schedule = List.of();
    private boolean changed;
    private ServerLevel level;
    private @Nullable CompoundTag unsupported;
    private long lastTick = Long.MIN_VALUE;

    private static final class Group {
        final LinkedHashSet<QuantumConnectorBlockEntity> links = new LinkedHashSet<>();
        final LinkedHashSet<QuantumControllerBlockEntity> chargers = new LinkedHashSet<>();
        List<QuantumConnectorBlockEntity> ordered = List.of();
        boolean sort;

        List<QuantumConnectorBlockEntity> ordered() {
            if (sort) {
                ordered = links.stream().sorted(Comparator.comparingInt(QuantumConnectorBlockEntity::priority).reversed()).toList();
                sort = false;
            }
            return ordered;
        }
    }

    private QuantumNetworks() {}
    static QuantumNetworks get(ServerLevel level) {
        var world = level.getServer().overworld();
        var data = world.getDataStorage().computeIfAbsent(TYPE);
        data.level = world;
        return data;
    }

    ServerLevel level() { return level; }
    long time() { return level.getServer().getTickCount(); }

    @SubscribeEvent public static void afterTick(ServerTickEvent.Post event) {
        get(event.getServer().overworld()).tick();
    }

    void tick() {
        long now = time();
        if (now == lastTick) return;
        lastTick = now;
        if (changed) {
            var owners = new LinkedHashMap<UUID, List<QuantumNetwork>>();
            for (var net : active.values()) owners.computeIfAbsent(net.owner(), ignored -> new ArrayList<>()).add(net);
            schedule = List.copyOf(owners.values());
            changed = false;
        }
        // A callback can change membership during transfer. Do not iterate the live map.
        for (var networks : schedule) {
            int remaining = QuantumRouter.MAX_ATTEMPTS;
            int size = networks.size();
            int first = Math.floorMod(now, size);
            for (int i = 0; i < size; i++) {
                var net = networks.get((first + i) % size);
                if (active.get(net.id()) != net) continue;
                // Rotate the first network each tick and share unused work with the remaining networks.
                remaining -= net.router.tick(level, null, remaining / (size - i));
                net.statistics.record(net.router.input, net.router.output, net.router.charging);
            }
        }
    }

    void ownerChanged() { changed = true; }

    int activeCount() { return active.size(); }

    // Last chance to see renamed targets in this chunk. The chunk source can already be empty at this stage.
    @SubscribeEvent public static void unload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel && event.getChunk() instanceof LevelChunk chunk) {
            for (var entity : chunk.getBlockEntities().values()) {
                if (entity instanceof QuantumConnectorBlockEntity link) QuantumOfflineIndex.refresh(link, null, chunk);
            }
        }
    }

    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        for (var group : get(event.getServer().overworld()).groups.values()) {
            for (var link : group.links) QuantumOfflineIndex.refresh(link, null, null);
        }
    }

    private void update(UUID id) {
        var group = groups.get(id);
        var net = saved.get(id);
        if (group != null && group.links.isEmpty() && group.chargers.isEmpty()) {
            groups.remove(id);
            group = null;
        }
        if (net != null && group != null) {
            if (active.put(id, net) == null) changed = true;
        } else if (active.remove(id) != null) {
            changed = true;
            if (net != null) net.router.reset();
        }
    }

    void add(UUID id, QuantumDeviceBlockEntity device) {
        if (device instanceof QuantumConnectorBlockEntity link) {
            var group = groups.computeIfAbsent(id, ignored -> new Group());
            if (group.links.add(link)) group.sort = true;
        } else if (device instanceof QuantumControllerBlockEntity hub && hub.chargingMask() != 0) {
            groups.computeIfAbsent(id, ignored -> new Group()).chargers.add(hub);
        }
        update(id);
    }

    void remove(UUID id, QuantumDeviceBlockEntity device) {
        var group = groups.get(id);
        if (group == null) return;
        if (group.links.remove(device)) group.sort = true;
        group.chargers.remove(device);
        update(id);
    }

    void priorityChanged(@Nullable UUID id) {
        var group = groups.get(id);
        if (group != null) group.sort = true;
    }

    List<QuantumControllerBlockEntity> chargers(UUID id) {
        var group = groups.get(id);
        return group == null || group.chargers.isEmpty() ? List.of() : List.copyOf(group.chargers);
    }

    void refreshColors(@Nullable UUID id) {
        var group = groups.get(id);
        if (group != null) for (var link : List.copyOf(group.links)) link.refreshNetworkColor();
    }

    @Nullable QuantumNetwork network(@Nullable UUID id) { return saved.get(id); }
    List<QuantumNetwork> networks() { return List.copyOf(saved.values()); }

    List<QuantumConnectorBlockEntity> links(QuantumNetwork net) {
        var group = groups.get(net.id());
        return group == null || saved.get(net.id()) != net ? List.of() : group.ordered();
    }

    boolean canCreate(UUID owner) {
        if (unsupported != null) return false;
        int count = 0;
        for (var net : saved.values()) {
            if (owner.equals(net.owner()) && ++count >= QuantumControllerBlockEntity.MAX_NETWORKS) return false;
        }
        return true;
    }

    @Nullable QuantumNetwork create(UUID owner, String name, int color, SecurityMode policy) {
        if (!canCreate(owner) || !QuantumColor.valid(color)) return null;
        var net = new QuantumNetwork(this, UUID.randomUUID(), owner);
        net.configure(name, color, policy);
        saved.put(net.id(), net);
        setDirty();
        return net;
    }

    boolean removable(@Nullable QuantumNetwork net) {
        return net != null && net.online() && !net.router.transferring() && net.buffer.getAmountAsLong() == 0
                && !groups.containsKey(net.id());
    }

    boolean remove(QuantumNetwork net) {
        if (!removable(net)) return false;
        QuantumOfflineIndex.forget(net);
        saved.remove(net.id());
        setDirty();
        return true;
    }

    boolean migrate(List<QuantumNetwork> networks) {
        if (unsupported != null) return false;
        for (var net : networks) {
            if (!imported.add(net.id())) continue;
            setDirty();
            if (saved.putIfAbsent(net.id(), net) == null) {
                update(net.id());
                refreshColors(net.id());
            }
        }
        return true;
    }

    CompoundTag toTag() {
        if (unsupported != null) return unsupported.copy();
        var data = new CompoundTag();
        data.putInt("schema", 1);
        var entries = new ListTag();
        for (var net : saved.values()) entries.add(net.save());
        data.put("networks", entries);
        data.store("imported", UUIDUtil.CODEC.listOf(), new ArrayList<>(imported));
        return data;
    }

    static QuantumNetworks fromTag(CompoundTag raw) {
        var data = new QuantumNetworks();
        if (!data.read(raw)) {
            data.saved.clear();
            data.unsupported = raw.copy();
        }
        return data;
    }

    private boolean read(CompoundTag raw) {
        var entries = raw.getList("networks").orElse(null);
        var legacy = raw.read("imported", UUIDUtil.CODEC.listOf()).orElse(null);
        if (raw.getIntOr("schema", -1) != 1 || entries == null || legacy == null) return false;
        imported.addAll(legacy);
        for (var entry : entries) {
            if (!(entry instanceof CompoundTag tag)) return false;
            var id = tag.read("network_id", UUIDUtil.CODEC).orElse(null);
            if (id == null || saved.containsKey(id) || !tag.contains("energy")) return false;
            UUID owner;
            try {
                owner = tag.contains("owner") ? UUID.fromString(tag.getStringOr("owner", "")) : null;
            } catch (IllegalArgumentException invalid) { return false; }
            var net = new QuantumNetwork(this, id, owner);
            if (!net.load(tag)) return false;
            saved.put(id, net);
        }
        return true;
    }
}
