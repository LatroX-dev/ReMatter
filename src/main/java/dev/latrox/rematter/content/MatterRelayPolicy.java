package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineMatterNetwork.Edge;
import dev.latrox.rematter.content.MachineMatterNetwork.Node;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/** Directional storage access across relay zones, cached per substance for one observed topology. */
final class MatterRelayPolicy implements MatterNetworkInventory.MemberPolicy {
    private record ZoneEdge(int target, MatterCableRelayBlockEntity.FilterRule rule) {}

    /** Directed relay-zone graph supporting O(V+E) reachability per substance key without exponential path enumeration. */
    private static final class ZoneGraph {
        private final Map<Integer, List<ZoneEdge>> adj;
        private final int zoneCount;

        private ZoneGraph(Map<Integer, List<ZoneEdge>> adj, int zoneCount) {
            this.adj = adj;
            this.zoneCount = zoneCount;
        }

        boolean canReach(int start, int goal, Predicate<MatterCableRelayBlockEntity.FilterRule> allowed) {
            if (start == goal) return true;
            if (start < 0 || goal < 0 || start >= zoneCount || goal >= zoneCount) return false;
            boolean[] seen = new boolean[zoneCount];
            var queue = new ArrayDeque<Integer>();
            seen[start] = true;
            queue.add(start);
            while (!queue.isEmpty()) {
                int cur = queue.removeFirst();
                for (var edge : adj.getOrDefault(cur, List.of())) {
                    if (seen[edge.target] || !allowed.test(edge.rule)) continue;
                    if (edge.target == goal) return true;
                    seen[edge.target] = true;
                    queue.addLast(edge.target);
                }
            }
            return false;
        }
    }

    static final MatterRelayPolicy UNRESTRICTED = new MatterRelayPolicy(
            null, -1, -1, true, true, true, true, true, true);

    private final @Nullable ZoneGraph graph;
    private final int originZone;
    private final int storeZone;
    private final boolean anyWithdraw;
    private final boolean anyDeposit;
    private final boolean withdrawUnrestricted;
    private final boolean depositUnrestricted;
    private final boolean withdrawPrimal;
    private final boolean depositPrimal;
    private final Map<SubstanceKey, Boolean> withdrawCache = new HashMap<>();
    private final Map<SubstanceKey, Boolean> depositCache = new HashMap<>();

    private MatterRelayPolicy(@Nullable ZoneGraph graph, int originZone, int storeZone,
                              boolean anyWithdraw, boolean anyDeposit,
                              boolean withdrawUnrestricted, boolean depositUnrestricted,
                              boolean withdrawPrimal, boolean depositPrimal) {
        this.graph = graph;
        this.originZone = originZone;
        this.storeZone = storeZone;
        this.anyWithdraw = anyWithdraw;
        this.anyDeposit = anyDeposit;
        this.withdrawUnrestricted = withdrawUnrestricted;
        this.depositUnrestricted = depositUnrestricted;
        this.withdrawPrimal = withdrawPrimal;
        this.depositPrimal = depositPrimal;
    }

    static MatterRelayPolicy of(ZoneGraph graph, int originZone, int storeZone) {
        boolean wu = graph.canReach(storeZone, originZone, MatterCableRelayBlockEntity.FilterRule::isUnrestricted);
        boolean du = graph.canReach(originZone, storeZone, MatterCableRelayBlockEntity.FilterRule::isUnrestricted);
        if (wu && du) return UNRESTRICTED;
        boolean anyW = wu || graph.canReach(storeZone, originZone, r -> true);
        boolean anyD = du || graph.canReach(originZone, storeZone, r -> true);
        boolean wp = wu || (anyW && graph.canReach(storeZone, originZone, MatterCableRelayBlockEntity.FilterRule::allowsPrimal));
        boolean dp = du || (anyD && graph.canReach(originZone, storeZone, MatterCableRelayBlockEntity.FilterRule::allowsPrimal));
        return new MatterRelayPolicy(graph, originZone, storeZone, anyW, anyD, wu, du, wp, dp);
    }

    boolean isUnrestricted() { return this == UNRESTRICTED; }

    @Override public boolean canWithdraw(SubstanceKey key) {
        if (withdrawUnrestricted) return true;
        if (!anyWithdraw || graph == null) return false;
        return withdrawCache.computeIfAbsent(key, k -> graph.canReach(storeZone, originZone, r -> r.allowsOrdinary(k)));
    }

    @Override public boolean canDeposit(SubstanceKey key) {
        if (depositUnrestricted) return true;
        if (!anyDeposit || graph == null) return false;
        return depositCache.computeIfAbsent(key, k -> graph.canReach(originZone, storeZone, r -> r.allowsOrdinary(k)));
    }

    @Override public boolean allowsAnyWithdraw() { return anyWithdraw; }
    @Override public boolean allowsAnyDeposit() { return anyDeposit; }
    boolean canWithdrawPrimal() { return withdrawPrimal; }
    boolean canDepositPrimal() { return depositPrimal; }

    static MatterNetworkInventory buildInventory(List<Node> storageNodes,
            Map<MachineBlockEntity, MatterRelayPolicy> storePolicies) {
        var mergedVoid = dev.latrox.rematter.chemistry.VoidPolicy.merge(storageNodes.stream().map(Node::voidPolicy).toList());
        if (storePolicies.isEmpty()) {
            return new MatterNetworkInventory(
                    storageNodes.stream().flatMap(node -> node.inventories().stream()).toList(),
                    mergedVoid);
        } else {
            var invList = new ArrayList<MatterInventory>();
            var polList = new ArrayList<MatterNetworkInventory.MemberPolicy>();
            var voidRules = new ArrayList<MatterNetworkInventory.VoidRule>();
            for (var sNode : storageNodes) {
                var store = (MachineBlockEntity) sNode.entity();
                var pol = storePolicies.getOrDefault(store, MatterRelayPolicy.UNRESTRICTED);
                MatterNetworkInventory.MemberPolicy mp = pol.isUnrestricted()
                        ? MatterNetworkInventory.MemberPolicy.UNRESTRICTED : pol;
                for (var inv : sNode.inventories()) {
                    invList.add(inv);
                    polList.add(mp);
                }
                if (sNode.voidPolicy().present()) {
                    voidRules.add(new MatterNetworkInventory.VoidRule(sNode.voidPolicy(), mp));
                }
            }
            return new MatterNetworkInventory(invList, mergedVoid, polList, voidRules);
        }
    }

    record Perspective(@Nullable Set<BlockEntity> members, Map<MachineBlockEntity, MatterRelayPolicy> stores) {}

    /** Only machines in the same zone as the origin may share this observation. */
    static Perspective resolve(List<Node> nodes, List<Node> storageNodes, Set<Edge> edges, @Nullable DimPos originPos) {
        var constrainedRelays = new HashSet<DimPos>();
        var constrainedRelayNodes = new ArrayList<Node>();
        for (var node : nodes) {
            if (node.entity() instanceof MatterCableRelayBlockEntity relay && relay.hasRoutingConstraint()) {
                constrainedRelays.add(node.key());
                constrainedRelayNodes.add(node);
            }
        }

        Set<BlockEntity> perspectiveMembers = null;
        Map<MachineBlockEntity, MatterRelayPolicy> storePolicies = Map.of();
        if (!constrainedRelays.isEmpty() && originPos != null) {
            var fullAdj = new HashMap<DimPos, List<DimPos>>();
            for (var edge : edges) {
                fullAdj.computeIfAbsent(edge.first(), k -> new ArrayList<>()).add(edge.second());
                fullAdj.computeIfAbsent(edge.second(), k -> new ArrayList<>()).add(edge.first());
            }
            var zoneOf = new HashMap<DimPos, Integer>();
            int[] nextZone = {0};
            for (var node : nodes) {
                if (constrainedRelays.contains(node.key()) || zoneOf.containsKey(node.key())) continue;
                int zId = nextZone[0]++;
                var q = new ArrayDeque<DimPos>();
                zoneOf.put(node.key(), zId);
                q.add(node.key());
                while (!q.isEmpty()) {
                    var cur = q.removeFirst();
                    for (var nb : fullAdj.getOrDefault(cur, List.of())) {
                        if (!constrainedRelays.contains(nb) && zoneOf.putIfAbsent(nb, zId) == null) q.addLast(nb);
                    }
                }
            }
            Integer originZone = zoneOf.get(originPos);
            var zoneAdj = new HashMap<Integer, List<ZoneEdge>>();
            var relayJunctions = new HashMap<Edge, Integer>();
            for (var rNode : constrainedRelayNodes) {
                var relay = (MatterCableRelayBlockEntity) rNode.entity();
                var dim = rNode.level().dimension();
                var inPos = new DimPos(dim, rNode.position().relative(relay.inputSide()));
                var outPos = new DimPos(dim, rNode.position().relative(relay.outputSide()));
                if (!edges.contains(Edge.of(rNode.key(), inPos)) || !edges.contains(Edge.of(rNode.key(), outPos))) continue;
                int inV = constrainedRelays.contains(inPos)
                        ? relayJunctions.computeIfAbsent(Edge.of(rNode.key(), inPos), k -> nextZone[0]++)
                        : zoneOf.getOrDefault(inPos, -1);
                int outV = constrainedRelays.contains(outPos)
                        ? relayJunctions.computeIfAbsent(Edge.of(rNode.key(), outPos), k -> nextZone[0]++)
                        : zoneOf.getOrDefault(outPos, -1);
                if (inV < 0 || outV < 0) continue;
                var rule = relay.filterRule();
                zoneAdj.computeIfAbsent(inV, k -> new ArrayList<>()).add(new ZoneEdge(outV, rule));
                if (!relay.isOneWay()) {
                    zoneAdj.computeIfAbsent(outV, k -> new ArrayList<>()).add(new ZoneEdge(inV, rule));
                }
            }
            if (originZone != null) {
                var zoneGraph = new ZoneGraph(zoneAdj, nextZone[0]);
                var sameZone = Collections.newSetFromMap(new IdentityHashMap<BlockEntity, Boolean>());
                for (var node : nodes) {
                    if (node.entity() != null && originZone.equals(zoneOf.get(node.key()))) {
                        sameZone.add(node.entity());
                    }
                }
                perspectiveMembers = sameZone;
                var policies = new IdentityHashMap<MachineBlockEntity, MatterRelayPolicy>();
                for (var sNode : storageNodes) {
                    var store = (MachineBlockEntity) sNode.entity();
                    Integer sZone = zoneOf.get(sNode.key());
                    if (sZone == null || sZone.equals(originZone)) {
                        policies.put(store, MatterRelayPolicy.UNRESTRICTED);
                    } else {
                        policies.put(store, MatterRelayPolicy.of(zoneGraph, originZone, sZone));
                    }
                }
                storePolicies = policies;
            }
        }
        return new Perspective(perspectiveMembers, storePolicies);
    }
}
