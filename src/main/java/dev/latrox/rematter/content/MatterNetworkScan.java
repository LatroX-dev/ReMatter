package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MachineMatterNetwork.FITS;
import static dev.latrox.rematter.content.MachineMatterNetwork.MAX_STORAGES;
import static dev.latrox.rematter.content.MachineMatterNetwork.SCAN_BUDGET;
import static dev.latrox.rematter.content.MachineMatterNetwork.TOO_LARGE;

import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.content.MachineMatterNetwork.ChunkStamp;
import dev.latrox.rematter.content.MachineMatterNetwork.Edge;
import dev.latrox.rematter.content.MachineMatterNetwork.Node;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/** Bounded traversal of loaded network nodes, including ports and linked dimensions. */
final class MatterNetworkScan {
    private record ChunkKey(ResourceKey<Level> dimension, long packed) {}

    private final MinecraftServer server;
    private final UUID owner;
    private final SecurityMode originMode;
    private final Map<ChunkKey, ChunkStamp> chunks = new LinkedHashMap<>();
    private final Map<DimPos, Node> observed = new HashMap<>();
    private final Set<DimPos> unloadedPositions = new HashSet<>();
    private final Map<DimPos, Node> reached = new HashMap<>();
    private final Map<DimPos, DimPos> parents = new HashMap<>();
    private final Map<DimPos, Node> connected = new HashMap<>();
    private final Set<Edge> edges = new HashSet<>();
    private @Nullable DimPos originPos;
    private boolean unloaded;
    private boolean truncated;

    MatterNetworkScan(MinecraftServer server, UUID owner, SecurityMode originMode) {
        this.server = server;
        this.owner = owner;
        this.originMode = originMode;
    }

    MachineMatterNetwork run(DimPos originPos) {
        this.originPos = originPos;
        Node root = read(originPos);
        if (root == null) return result("network_invalid");
        int stage = 0;
        while (stage < TOO_LARGE) {
            explore(root, stage);
            int weakest = connected.values().stream().filter(Node::cable).mapToInt(Node::cableTier).min().orElse(-1);
            int next = MachineMatterNetwork.nextStage(stage, connected.size(), truncated, weakest);
            if (next == FITS) return result(unloaded ? "network_unloaded" : "ready");
            stage = next;
        }
        return result("network_too_large");
    }

    private void explore(Node root, int stage) {
        reached.clear(); parents.clear(); connected.clear(); edges.clear(); unloaded = false; truncated = false;
        ArrayDeque<Node> pending = new ArrayDeque<>();
        reached.put(root.key(), root);
        pending.add(root);
        while (!pending.isEmpty() && !truncated) {
            Node node = pending.removeFirst();
            for (DimPos position : neighbors(node)) {
                Node next = read(position);
                if (unloadedPositions.contains(position)) unloaded = true;
                if (next == null || next.cable() && next.cableTier() < stage
                        || !acceptsFrom(next, node) || !acceptsFrom(node, next)
                        || !canLinkNeighbors(node, next)) continue;
                edges.add(Edge.of(node.key(), next.key()));
                if (reached.containsKey(position)) continue;
                if (reached.size() == SCAN_BUDGET) { truncated = true; break; }
                reached.put(position, next);
                parents.put(position, node.key());
                pending.addLast(next);
            }
        }
        var devices = reached.values().stream().filter(node -> !node.cable()).map(Node::key).toList();
        for (var position : MachineMatterNetwork.routed(parents, devices)) connected.put(position, reached.get(position));
        edges.removeIf(edge -> !connected.containsKey(edge.first()) || !connected.containsKey(edge.second()));
    }

    private MachineMatterNetwork result(String diagnostic) {
        List<Node> nodes = connected.values().stream().sorted(Comparator.comparing(Node::key)).toList();
        List<Node> storageNodes = nodes.stream().filter(node -> node.entity() instanceof MachineBlockEntity machine && machine.kind().isStorage()).toList();
        List<MachineBlockEntity> stores = storageNodes.stream()
                .filter(node -> !node.inventories().isEmpty() || node.voidPolicy().present())
                .map(node -> (MachineBlockEntity) node.entity()).toList();
        if (storageNodes.size() > MAX_STORAGES) diagnostic = "network_too_large";
        if (diagnostic.equals("ready") && storageNodes.stream().anyMatch(node -> node.localStatus().equals("unknown_schema"))) diagnostic = "unknown_schema";
        if (diagnostic.equals("ready") && stores.isEmpty()) diagnostic = storageNodes.isEmpty() ? "no_storage" : "missing_cell";
        if (diagnostic.equals("ready") && !chunks.values().stream().allMatch(ChunkStamp::matches)) diagnostic = "network_invalid";

        var perspective = MatterRelayPolicy.resolve(nodes, storageNodes, edges, originPos);
        var storePolicies = perspective.stores();

        MatterNetworkInventory inventory = null;
        if (diagnostic.equals("ready")) {
            try {
                inventory = MatterRelayPolicy.buildInventory(storageNodes, storePolicies);
            } catch (IllegalArgumentException | ArithmeticException invalid) { diagnostic = "network_invalid"; }
        }
        List<MachineBlockEntity> exposedStores = stores.size() <= MAX_STORAGES ? stores : List.of();
        return new MachineMatterNetwork(owner, originMode, nodes, edges, new ArrayList<>(chunks.values()), diagnostic,
                Math.min(MAX_STORAGES, storageNodes.size()), exposedStores, inventory, perspective.members(), storePolicies);
    }

    private @Nullable Node read(DimPos key) {
        if (observed.containsKey(key)) return observed.get(key);
        ServerLevel level = key.resolveLevel(server);
        if (level == null) { observed.put(key, null); return null; }
        BlockPos position = key.pos();
        int x = position.getX() >> 4, z = position.getZ() >> 4;
        ChunkKey chunkKey = new ChunkKey(key.dimension(), (long) x << 32 ^ (z & 0xffffffffL));
        LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
        chunks.computeIfAbsent(chunkKey, ignored -> new ChunkStamp(level, ChunkRevisions.Stamp.of(x, z, chunk)));
        if (chunk == null) { unloadedPositions.add(key); observed.put(key, null); return null; }
        var state = level.getBlockState(position);
        BlockEntity entity = level.getBlockEntity(position);
        Node result = null;
        var noVoid = dev.latrox.rematter.chemistry.VoidPolicy.NONE;
        if (state.getBlock() instanceof MatterCableBlock cable
                && MachineAccess.canLinkCable(level, owner, originMode, CableOwners.owner(level, position), CableOwners.mode(level, position)))
            result = new Node(level, key, position, cable, cable.tier().ordinal(), entity, null, null, "", "", List.of(), noVoid, 0L, null);
        else if (entity instanceof MachineBlockEntity machine && machine.networkLive()
                && MachineAccess.canConnect(level, owner, originMode, machine.networkOwner(), machine.securityMode())) {
            String structure = "";
            if (IndustrialStructure.isIndustrial(machine.kind())) {
                var formation = IndustrialStructure.inspect(machine);
                if (!formation.formed()) { observed.put(key, null); return null; }
                structure = formation.layoutFingerprint();
            }
            String status = machine.kind().isStorage() ? machine.networkStorageStatus() : "";
            result = new Node(level, key, position, state.getBlock(), -1, machine, null, null, structure, status,
                    machine.localMatterMembers(), machine.localVoidPolicy(), 0L, null);
        } else if (entity instanceof WirelessAccessPointBlockEntity ap && ap.networkLive()
                && MachineAccess.canConnect(level, owner, originMode, ap.owner(), ap.securityMode())) {
            result = new Node(level, key, position, state.getBlock(), -1, ap, null, null, "", "", List.of(), noVoid, 0L, null);
        } else if (entity instanceof MatterLevelEmitterBlockEntity emitter && emitter.networkLive()
                && MachineAccess.canConnect(level, owner, originMode, emitter.owner(), emitter.securityMode())) {
            result = new Node(level, key, position, state.getBlock(), -1, emitter, null, null, "", "", List.of(), noVoid, 0L, null);
        } else if (entity instanceof MatterMonitorBlockEntity monitor && monitor.networkLive()
                && MachineAccess.canConnect(level, owner, originMode, monitor.owner(), monitor.securityMode())) {
            result = new Node(level, key, position, state.getBlock(), -1, monitor, null, null, "", "", List.of(), noVoid, 0L, null);
        } else if (entity instanceof ChemicalTankBlockEntity tank && tank.networkLive()
                && MachineAccess.canConnect(level, owner, originMode, tank.owner(), tank.securityMode())) {
            result = new Node(level, key, position, state.getBlock(), -1, tank, null, null, "", "", List.of(), noVoid, 0L, null);
        } else if (entity instanceof MatterCableRelayBlockEntity relay && relay.allowsMatter()
                && MachineAccess.canLinkCable(level, owner, originMode, relay.owner(), relay.securityMode())) {
            result = new Node(level, key, position, state.getBlock(), -1, relay, null, null, "", relay.revisionToken(), List.of(), noVoid, relay.stateRevision(), null);
        } else if (entity instanceof EntangledLinkBlockEntity link
                && MachineAccess.canLinkCable(level, owner, originMode, link.owner(), link.securityMode())) {
            DimPos peer = EntangledLinks.peer(level, position, owner, originMode)
                    .map(pos -> new DimPos(level.dimension(), pos)).orElse(null);
            result = new Node(level, key, position, state.getBlock(), -1, link, null, null, "", "",
                    List.of(), noVoid, link.stateRevision(), peer);
        } else if (entity instanceof DimensionalEntangledLinkBlockEntity dlink
                && !dlink.isRemoved()
                && MachineAccess.canLinkCable(level, owner, originMode, dlink.owner(), dlink.securityMode())) {
            DimPos peer = EntangledLinks.dimensionalPeer(level, position, owner, originMode).orElse(null);
            String statusStr = peer == null ? "" : peer.dimension().identifier() + "@" + peer.pos().asLong();
            result = new Node(level, key, position, state.getBlock(), -1, dlink, null, null, "", statusStr, List.of(), noVoid, dlink.stateRevision(), peer);
        } else if (entity instanceof MachinePortBlockEntity port && port.acceptsMatter()) {
            var controller = port.controller(null);
            Direction outward = port.outward();
            if (controller != null && outward != null
                    && MachineAccess.canConnect(level, owner, originMode, controller.networkOwner(), controller.securityMode()))
                result = new Node(level, key, position, state.getBlock(), -1, port, controller, outward, "", "", List.of(), noVoid, 0L, null);
        }
        observed.put(key, result);
        return result;
    }

    private List<DimPos> neighbors(Node node) {
        ResourceKey<Level> dim = node.level().dimension();
        if (node.entity() instanceof EntangledLinkBlockEntity link) {
            var result = new ArrayList<DimPos>(5);
            for (Direction d : Direction.values()) {
                if (link.allowsMatter(d)) result.add(new DimPos(dim, node.position().relative(d)));
            }
            if (node.expectedPeer() != null) result.add(node.expectedPeer());
            return result;
        }
        if (node.entity() instanceof DimensionalEntangledLinkBlockEntity dlink) {
            var result = new ArrayList<DimPos>(5);
            for (Direction d : Direction.values()) {
                if (dlink.allowsMatter(d)) result.add(new DimPos(dim, node.position().relative(d)));
            }
            if (node.expectedPeer() != null) result.add(node.expectedPeer());
            return result;
        }
        if (node.entity() instanceof MachinePortBlockEntity) {
            return List.of(new DimPos(dim, node.controller().getBlockPos()), new DimPos(dim, node.position().relative(node.outward())));
        }
        if (node.entity() instanceof WirelessAccessPointBlockEntity ap) {
            return ap.connectionSides().stream().map(side -> new DimPos(dim, node.position().relative(side))).toList();
        }
        if (node.entity() instanceof MatterLevelEmitterBlockEntity emitter) {
            return emitter.connectionSides().stream().map(side -> new DimPos(dim, node.position().relative(side))).toList();
        }
        if (node.entity() instanceof MatterMonitorBlockEntity monitor) {
            return monitor.connectionSides().stream().map(side -> new DimPos(dim, node.position().relative(side))).toList();
        }
        if (node.entity() instanceof ChemicalTankBlockEntity tank) {
            return tank.connectionSides().stream().map(side -> new DimPos(dim, node.position().relative(side))).toList();
        }
        if (node.entity() instanceof MatterCableRelayBlockEntity valve) {
            return valve.connectionSides().stream().map(side -> new DimPos(dim, node.position().relative(side))).toList();
        }
        if (node.entity() instanceof MachineBlockEntity machine) {
            if (IndustrialStructure.isIndustrial(machine.kind()))
                return IndustrialStructure.inspect(machine).ports().stream().map(p -> new DimPos(dim, p.position())).toList();
            var result = new ArrayList<DimPos>();
            for (Direction side : Direction.values()) {
                if (machine.acceptsMatter(side)) result.add(new DimPos(dim, node.position().relative(side)));
            }
            return result;
        }
        var result = new ArrayList<DimPos>(6);
        int blocked = node.cable() ? CableOwners.blockedSides(node.level(), node.position()) : 0;
        for (Direction d : Direction.values()) {
            if ((blocked & (1 << d.get3DDataValue())) == 0) result.add(new DimPos(dim, node.position().relative(d)));
        }
        return result;
    }

    private boolean acceptsFrom(Node target, Node source) {
        if (target.entity() instanceof DimensionalEntangledLinkBlockEntity dlink) {
            if (target.level() == source.level() && target.position().distManhattan(source.position()) == 1) {
                for (Direction d : Direction.values()) {
                    if (target.position().relative(d).equals(source.position())) {
                        return dlink.allowsMatter(d);
                    }
                }
                return false;
            }
            return target.expectedPeer() != null && target.expectedPeer().equals(source.key());
        }
        if (target.level() != source.level()) return false;
        if (target.entity() instanceof EntangledLinkBlockEntity link) {
            if (target.position().distManhattan(source.position()) == 1) {
                for (Direction d : Direction.values()) {
                    if (target.position().relative(d).equals(source.position())) {
                        return link.allowsMatter(d);
                    }
                }
                return false;
            }
            return source.key().equals(target.expectedPeer());
        }
        if (target.entity() instanceof MachinePortBlockEntity)
            return source.position().equals(target.controller().getBlockPos()) || source.position().equals(target.position().relative(target.outward()));
        if (target.entity() instanceof WirelessAccessPointBlockEntity ap) {
            for (Direction side : ap.connectionSides()) if (target.position().relative(side).equals(source.position())) return true;
            return false;
        }
        if (target.entity() instanceof MatterLevelEmitterBlockEntity emitter) {
            for (Direction side : emitter.connectionSides()) if (target.position().relative(side).equals(source.position())) return true;
            return false;
        }
        if (target.entity() instanceof MatterMonitorBlockEntity monitor) {
            for (Direction side : monitor.connectionSides()) if (target.position().relative(side).equals(source.position())) return true;
            return false;
        }
        if (target.entity() instanceof ChemicalTankBlockEntity tank) {
            for (Direction side : tank.connectionSides()) if (target.position().relative(side).equals(source.position())) return true;
            return false;
        }
        if (target.entity() instanceof MatterCableRelayBlockEntity valve) {
            for (Direction side : valve.connectionSides()) if (target.position().relative(side).equals(source.position())) return true;
            return false;
        }
        if (target.entity() instanceof MachineBlockEntity machine) {
            if (IndustrialStructure.isIndustrial(machine.kind()))
                return source.entity() instanceof MachinePortBlockEntity && source.controller() == machine;
            for (Direction side : Direction.values()) if (target.position().relative(side).equals(source.position()))
                return machine.acceptsMatter(side);
            return false;
        }
        if (target.cable() && target.level() == source.level() && target.position().distManhattan(source.position()) == 1) {
            int blocked = CableOwners.blockedSides(target.level(), target.position());
            if (blocked != 0) {
                for (Direction d : Direction.values()) {
                    if (target.position().relative(d).equals(source.position())) {
                        return (blocked & (1 << d.get3DDataValue())) == 0;
                    }
                }
            }
        }
        return true;
    }

    private static boolean isCableLike(Node node) {
        return node.cable()
                || node.entity() instanceof MatterCableRelayBlockEntity
                || node.entity() instanceof EntangledLinkBlockEntity
                || node.entity() instanceof DimensionalEntangledLinkBlockEntity;
    }

    private static @Nullable UUID nodeOwner(Node node) {
        if (node.cable()) return CableOwners.owner(node.level(), node.position());
        if (node.entity() instanceof MachineBlockEntity m) return m.networkOwner();
        if (node.entity() instanceof MachinePortBlockEntity) return node.controller() != null ? node.controller().networkOwner() : null;
        if (node.entity() instanceof WirelessAccessPointBlockEntity ap) return ap.owner();
        if (node.entity() instanceof MatterLevelEmitterBlockEntity em) return em.owner();
        if (node.entity() instanceof MatterMonitorBlockEntity mon) return mon.owner();
        if (node.entity() instanceof ChemicalTankBlockEntity tank) return tank.owner();
        if (node.entity() instanceof MatterCableRelayBlockEntity relay) return relay.owner();
        if (node.entity() instanceof EntangledLinkBlockEntity link) return link.owner();
        if (node.entity() instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.owner();
        return null;
    }

    private static SecurityMode nodeSecurityMode(Node node) {
        if (node.cable()) return CableOwners.mode(node.level(), node.position());
        if (node.entity() instanceof MachineBlockEntity m) return m.securityMode();
        if (node.entity() instanceof MachinePortBlockEntity) return node.controller() != null ? node.controller().securityMode() : SecurityMode.PUBLIC;
        if (node.entity() instanceof WirelessAccessPointBlockEntity ap) return ap.securityMode();
        if (node.entity() instanceof MatterLevelEmitterBlockEntity em) return em.securityMode();
        if (node.entity() instanceof MatterMonitorBlockEntity mon) return mon.securityMode();
        if (node.entity() instanceof ChemicalTankBlockEntity tank) return tank.securityMode();
        if (node.entity() instanceof MatterCableRelayBlockEntity relay) return relay.securityMode();
        if (node.entity() instanceof EntangledLinkBlockEntity link) return link.securityMode();
        if (node.entity() instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.securityMode();
        return SecurityMode.PUBLIC;
    }

    /** Enforces pairwise cable/device edge ACL matching MatterCableBlock.connects so a public cable never bridges into a foreign private device. */
    static boolean canLinkNeighbors(Node a, Node b) {
        // Internal industrial controller <-> its own formed port edge always shares the same controller ACL.
        if (a.entity() instanceof MachinePortBlockEntity && a.controller() == b.entity()
                || b.entity() instanceof MachinePortBlockEntity && b.controller() == a.entity()) {
            return true;
        }
        boolean aCable = isCableLike(a);
        boolean bCable = isCableLike(b);
        UUID aOwner = nodeOwner(a);
        SecurityMode aMode = nodeSecurityMode(a);
        UUID bOwner = nodeOwner(b);
        SecurityMode bMode = nodeSecurityMode(b);
        if (aCable && bCable) {
            return MachineAccess.canLinkCable(a.level(), aOwner, aMode, bOwner, bMode);
        }
        if (aCable) {
            return MachineAccess.canConnectCableToDevice(a.level(), aOwner, aMode, bOwner, bMode);
        }
        if (bCable) {
            return MachineAccess.canConnectCableToDevice(b.level(), bOwner, bMode, aOwner, aMode);
        }
        return MachineAccess.canConnect(a.level(), aOwner, aMode, bOwner, bMode);
    }
}
