package dev.latrox.rematter.content;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/** Last-known display data only. Routing and editing always use the live registry. */
final class QuantumOfflineIndex extends SavedData {
    record Row(Block block, String deviceName, String connectorName, Mode mode, GlobalPos position) {}

    private record Entry(UUID network, UUID owner, GlobalPos position, Direction face, Identifier block,
                         String device, String label, Mode mode) {
        static final Codec<List<Entry>> LIST = RecordCodecBuilder.<Entry>create(i -> i.group(
                UUIDUtil.CODEC.fieldOf("network").forGetter(Entry::network),
                UUIDUtil.CODEC.fieldOf("owner").forGetter(Entry::owner),
                GlobalPos.CODEC.fieldOf("position").forGetter(Entry::position),
                Direction.CODEC.fieldOf("face").forGetter(Entry::face),
                Identifier.CODEC.fieldOf("block").forGetter(Entry::block),
                Codec.string(0, CustomNames.MAX_LENGTH).fieldOf("device").forGetter(Entry::device),
                Codec.string(0, CustomNames.MAX_LENGTH).fieldOf("label").forGetter(Entry::label),
                StringRepresentable.fromEnum(Mode::values).fieldOf("mode").forGetter(Entry::mode)
        ).apply(i, Entry::new)).listOf();
    }

    private static final int SCHEMA = 1;
    private static final SavedDataType<QuantumOfflineIndex> TYPE = new SavedDataType<>(
            Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_connectors"), QuantumOfflineIndex::new,
            CompoundTag.CODEC.xmap(QuantumOfflineIndex::fromTag, QuantumOfflineIndex::toTag));

    private final Map<GlobalPos, Entry> entries = new LinkedHashMap<>();
    private final Map<UUID, Map<GlobalPos, Entry>> networks = new HashMap<>();
    private @Nullable CompoundTag unsupported;

    static QuantumOfflineIndex get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    /** Require the original connector owner, including on public networks. Never resolve a chunk to populate a row. */
    static List<Row> offline(QuantumNetwork network, Player viewer) {
        var level = network.registry.level();
        return get(level).rows(network, viewer, level);
    }

    List<Row> rows(QuantumNetwork network, Player viewer, ServerLevel level) {
        var group = networks.get(network.id());
        if (group == null || !network.canManage(viewer)
                || !network.permits(viewer.getUUID()) || QuantumNetworks.get(level).network(network.id()) != network) {
            return List.of();
        }
        var result = new ArrayList<Row>();
        for (var entry : group.values()) {
            if (!entry.owner.equals(viewer.getUUID())) continue;
            var location = entry.position;
            var world = level.getServer().getLevel(location.dimension());
            if (world == null || CablePowerAccess.loaded(world, location.pos()) != null
                    || !world.mayInteract(viewer, location.pos())) continue;
            var target = location.pos().relative(entry.face.getOpposite());
            var block = ModContent.QUANTUM_CONNECTOR.get();
            if (world.mayInteract(viewer, target)) {
                result.add(new Row(BuiltInRegistries.BLOCK.getOptional(entry.block).orElse(block),
                        CustomNames.sanitize(entry.device), CustomNames.sanitize(entry.label), entry.mode, location));
            } else {
                result.add(new Row(block, "", CustomNames.sanitize(entry.label), entry.mode, location));
            }
        }
        return result;
    }

    static void refresh(QuantumConnectorBlockEntity link, @Nullable QuantumNetwork network, @Nullable LevelChunk unloading) {
        if (!(link.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) return;
        var index = get(level);
        var position = GlobalPos.of(level.dimension(), link.getBlockPos().immutable());
        var previous = index.entries.get(position);
        if (previous != null && (!previous.network.equals(link.networkId()) || !previous.owner.equals(link.owner()))) {
            index.remove(position);
            previous = null;
        }
        // Only refresh an existing association during unload. Never recreate a deleted network.
        if (link.owner() == null || link.networkId() == null || previous == null && network == null) return;
        var target = link.target();
        var chunk = unloading != null && unloading.getPos().contains(target) ? unloading : CablePowerAccess.loaded(level, target);
        var block = BuiltInRegistries.BLOCK.getKey(ModContent.QUANTUM_CONNECTOR.get());
        String name = "";
        if (chunk != null) {
            var state = chunk.getBlockState(target);
            if (!state.isAir()) {
                block = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                name = ownedName(chunk.getBlockEntities().get(target), link.owner());
            }
        } else if (previous != null && previous.face == link.face()) {
            block = previous.block;
            name = previous.device;
        }
        var next = new Entry(link.networkId(), link.owner(), position, link.face(), block,
                CustomNames.sanitize(name), CustomNames.sanitize(link.customName()), link.mode());
        if (!next.equals(previous) && index.unsupported == null) {
            index.add(next);
            index.setDirty();
        }
    }

    /** Never persist a third party's custom label, even if it is presently visible to the viewer. */
    private static String ownedName(@Nullable BlockEntity entity, UUID owner) {
        return switch (entity) {
            case EnergyCubeBlockEntity cube when !cube.locked() && owner.equals(cube.owner()) -> cube.customName();
            case MachineBlockEntity machine when owner.equals(machine.networkOwner()) -> machine.customName();
            case ChargingPadBlockEntity pad when owner.equals(pad.owner()) -> pad.customName();
            case WirelessAccessPointBlockEntity ap when owner.equals(ap.owner()) -> ap.customName();
            case SpatialAnchorBlockEntity anchor when owner.equals(anchor.owner()) -> anchor.customName();
            case FluidPumpBlockEntity pump when owner.equals(pump.owner()) -> pump.customName();
            case null, default -> "";
        };
    }

    /** A controller can be carried as an item while its bound connectors stay in the world. */
    static void removed(QuantumConnectorBlockEntity link) {
        if (link.getLevel() instanceof ServerLevel level && level.getServer().isSameThread()) {
            get(level).remove(GlobalPos.of(level.dimension(), link.getBlockPos()));
        }
    }

    /** Only explicit deletion retires a network ID. Moving its controller preserves the directory. */
    static void forget(QuantumNetwork network) {
        var level = network.registry.level();
        var index = get(level);
        var group = index.networks.remove(network.id());
        if (group != null) {
            group.keySet().forEach(index.entries::remove);
            index.setDirty();
        }
    }

    private void add(Entry entry) {
        entries.put(entry.position, entry);
        networks.computeIfAbsent(entry.network, id -> new LinkedHashMap<>()).put(entry.position, entry);
    }

    private void remove(GlobalPos pos) {
        var old = entries.remove(pos);
        if (old == null) return;
        var group = networks.get(old.network);
        group.remove(pos);
        if (group.isEmpty()) networks.remove(old.network);
        setDirty();
    }

    CompoundTag toTag() {
        if (unsupported != null) return unsupported.copy();
        var tag = new CompoundTag();
        tag.putInt("schema", SCHEMA);
        tag.store("connections", Entry.LIST, List.copyOf(entries.values()));
        return tag;
    }

    static QuantumOfflineIndex fromTag(CompoundTag tag) {
        var result = new QuantumOfflineIndex();
        var list = tag.get("schema") instanceof IntTag version && version.intValue() == SCHEMA
                ? tag.read("connections", Entry.LIST).orElse(null) : null;
        if (list != null && list.stream().map(Entry::position).distinct().count() == list.size()) {
            list.forEach(result::add);
        } else result.unsupported = tag.copy();
        return result;
    }
}
