package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineMatterNetwork.Edge;
import dev.latrox.rematter.content.MachineMatterNetwork.Node;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.minecraft.server.level.ServerLevel;
import org.jspecify.annotations.Nullable;

/** Lazy directed cable graph and per-origin throughput for one topology. Live relay budgets are read on demand. */
final class MatterRoutingGraph {
    private final List<Node> nodes;
    private final Set<Edge> edges;
    private final List<Node> associated;
    private final List<MachineBlockEntity> stores;
    private final Map<MachineBlockEntity, MatterRelayPolicy> storePolicies;
    private final boolean hasThrottlingRelays;

    private final Map<DimPos, MatterCableBlock.Tier> throughputTiers = new HashMap<>();
    private final Map<DimPos, Integer> matterRates = new HashMap<>();
    private @Nullable Map<DimPos, Integer> cachedNodeRates;
    private @Nullable Map<DimPos, MatterCableRelayBlockEntity> cachedThrottlingRelays;
    private @Nullable Map<DimPos, List<DimPos>> cachedForwardAdj;
    private @Nullable Map<DimPos, List<DimPos>> cachedReverseAdj;

    MatterRoutingGraph(List<Node> nodes, Set<Edge> edges, List<Node> associated, List<MachineBlockEntity> stores,
                       Map<MachineBlockEntity, MatterRelayPolicy> storePolicies) {
        this.nodes = nodes;
        this.edges = edges;
        this.associated = associated;
        this.stores = stores;
        this.storePolicies = storePolicies;
        boolean throttled = false;
        for (Node n : this.associated) {
            if (n.entity() instanceof MatterCableRelayBlockEntity r && r.matterLimit() > 0) { throttled = true; break; }
        }
        this.hasThrottlingRelays = throttled;
    }

    boolean constrained() {
        return hasThrottlingRelays || !storePolicies.isEmpty();
    }

    boolean throttled() {
        return hasThrottlingRelays;
    }

    @Nullable MatterCableRelayBlockEntity relayAt(DimPos pos) {
        return cachedThrottlingRelays == null ? null : cachedThrottlingRelays.get(pos);
    }

    ControllerThroughput.Route<DimPos> route(DimPos origin, Set<DimPos> destinations, Map<DimPos, Integer> rates,
                                            boolean deposit, int fallback) {
        ensureRoutingGraph();
        return ControllerThroughput.bestRoute(origin, destinations, rates,
                deposit ? cachedForwardAdj : cachedReverseAdj, fallback);
    }

    ControllerThroughput.Route<DimPos> unfiltered(DimPos origin, Set<DimPos> destinations, boolean deposit, int fallback) {
        ensureRoutingGraph();
        return route(origin, destinations, cachedNodeRates, deposit, fallback);
    }

    static @Nullable DimPos machineKey(MachineBlockEntity machine) {
        return machine.getLevel() instanceof ServerLevel sl ? new DimPos(sl.dimension(), machine.getBlockPos()) : null;
    }

    MatterRelayPolicy policyFor(MachineBlockEntity store) {
        if (storePolicies.isEmpty()) return MatterRelayPolicy.UNRESTRICTED;
        return storePolicies.getOrDefault(store, MatterRelayPolicy.UNRESTRICTED);
    }

    private void ensureRoutingGraph() {
        if (cachedNodeRates != null) return;
        var nodeRates = new HashMap<DimPos, Integer>();
        var throttling = new HashMap<DimPos, MatterCableRelayBlockEntity>();
        var oneWay = new HashMap<DimPos, MatterCableRelayBlockEntity>();
        for (var node : nodes) {
            if (node.cable()) nodeRates.put(node.key(), MatterCableBlock.Tier.values()[node.cableTier()].matterRate());
            else if (node.entity() instanceof EntangledLinkBlockEntity) nodeRates.put(node.key(), MatterCableBlock.Tier.BASIC.matterRate());
            else if (node.entity() instanceof DimensionalEntangledLinkBlockEntity) nodeRates.put(node.key(), MatterCableBlock.Tier.PRIMAL.matterRate());
            else if (node.entity() instanceof MatterCableRelayBlockEntity relay) {
                int lim = relay.effectiveMatterRate();
                if (lim > 0 && lim < Integer.MAX_VALUE) {
                    nodeRates.put(node.key(), lim);
                    throttling.put(node.key(), relay);
                }
                if (relay.isOneWay()) oneWay.put(node.key(), relay);
            }
        }
        var fwd = new HashMap<DimPos, List<DimPos>>();
        var rev = new HashMap<DimPos, List<DimPos>>();
        for (var edge : edges) {
            addDirectedEdge(edge.first(), edge.second(), oneWay, fwd, rev);
            addDirectedEdge(edge.second(), edge.first(), oneWay, fwd, rev);
        }
        cachedNodeRates = nodeRates;
        cachedThrottlingRelays = throttling;
        cachedForwardAdj = fwd;
        cachedReverseAdj = rev;
    }

    private static void addDirectedEdge(DimPos from, DimPos to, Map<DimPos, MatterCableRelayBlockEntity> oneWay,
                                        Map<DimPos, List<DimPos>> fwd, Map<DimPos, List<DimPos>> rev) {
        var fromRelay = oneWay.get(from);
        if (fromRelay != null) {
            DimPos outPos = new DimPos(from.dimension(), from.pos().relative(fromRelay.outputSide()));
            if (!outPos.equals(to)) return;
        }
        var toRelay = oneWay.get(to);
        if (toRelay != null) {
            DimPos inPos = new DimPos(to.dimension(), to.pos().relative(toRelay.inputSide()));
            if (!inPos.equals(from)) return;
        }
        fwd.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
        rev.computeIfAbsent(to, k -> new ArrayList<>()).add(from);
    }

    MatterCableBlock.Tier throughputTier(MachineBlockEntity machine) {
        return throughputTier(machine, null);
    }

    MatterCableBlock.Tier throughputTier(MachineBlockEntity machine,
                                         @Nullable Predicate<MachineBlockEntity> allowStore) {
        DimPos originKey = machineKey(machine);
        if (originKey == null) return MatterCableBlock.Tier.BASIC;
        if (allowStore == null) {
            return throughputTiers.computeIfAbsent(originKey, origin -> computeThroughputTier(origin, null));
        }
        return computeThroughputTier(originKey, allowStore);
    }

    private MatterCableBlock.Tier computeThroughputTier(DimPos origin,
                                                        @Nullable Predicate<MachineBlockEntity> allowStore) {
        var tiers = new HashMap<DimPos, Integer>();
        var neighbors = new HashMap<DimPos, List<DimPos>>();
        for (var node : nodes) {
            if (node.cable()) tiers.put(node.key(), node.cableTier());
            else if (node.entity() instanceof EntangledLinkBlockEntity) tiers.put(node.key(), 0);
            else if (node.entity() instanceof DimensionalEntangledLinkBlockEntity) tiers.put(node.key(), MatterCableBlock.Tier.PRIMAL.ordinal());
        }
        for (var edge : edges) {
            neighbors.computeIfAbsent(edge.first(), k -> new ArrayList<>()).add(edge.second());
            neighbors.computeIfAbsent(edge.second(), k -> new ArrayList<>()).add(edge.first());
        }
        var destinations = stores.stream()
                .filter(store -> allowStore == null || allowStore.test(store))
                .map(MatterRoutingGraph::machineKey)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (destinations.isEmpty()) return MatterCableBlock.Tier.BASIC;
        return MatterCableBlock.Tier.values()[ControllerThroughput.bestTier(origin, destinations, tiers, neighbors)];
    }

    int matterRate(MachineBlockEntity machine) {
        if (!constrained()) return throughputTier(machine).matterRate();
        DimPos originKey = machineKey(machine);
        if (originKey == null) return MatterCableBlock.Tier.BASIC.matterRate();
        return matterRates.computeIfAbsent(originKey, origin -> {
            ensureRoutingGraph();
            int fallback = MatterCableBlock.Tier.BASIC.matterRate();
            var depositDests = new HashSet<DimPos>();
            var withdrawDests = new HashSet<DimPos>();
            for (var store : stores) {
                DimPos sk = machineKey(store);
                if (sk == null) continue;
                var pol = policyFor(store);
                if (pol.allowsAnyDeposit()) depositDests.add(sk);
                if (pol.allowsAnyWithdraw()) withdrawDests.add(sk);
            }
            int best = 0;
            if (!depositDests.isEmpty()) {
                best = Math.max(best, ControllerThroughput.bestRoute(origin, depositDests, cachedNodeRates, cachedForwardAdj, fallback).rate());
            }
            if (!withdrawDests.isEmpty()) {
                best = Math.max(best, ControllerThroughput.bestRoute(origin, withdrawDests, cachedNodeRates, cachedReverseAdj, fallback).rate());
            }
            return best <= 0 ? fallback : best;
        });
    }

    Map<DimPos, Integer> routingRatesFor(SubstanceKey key, long tick, boolean checkBudget,
                                                 Map<MatterCableRelayBlockEntity, Long> alreadySpent) {
        ensureRoutingGraph();
        var rates = cachedNodeRates;
        for (var node : associated) {
            if (!(node.entity() instanceof MatterCableRelayBlockEntity relay)) continue;
            long left;
            if (!relay.filterRule().allowsOrdinary(key)) {
                left = 0L;
            } else if (checkBudget) {
                long spent = alreadySpent.getOrDefault(relay, 0L);
                left = Math.max(0L, relay.remainingMatterBudget(tick) - spent);
            } else {
                continue;
            }
            if (left >= rates.getOrDefault(node.key(), Integer.MAX_VALUE)) continue;
            if (rates == cachedNodeRates) rates = new HashMap<>(cachedNodeRates);
            rates.put(node.key(), (int) Math.min(Integer.MAX_VALUE, left));
        }
        return rates;
    }

    void collectRelays(List<DimPos> path, Set<MatterCableRelayBlockEntity> target) {
        if (cachedThrottlingRelays == null || cachedThrottlingRelays.isEmpty()) return;
        for (var p : path) {
            var relay = cachedThrottlingRelays.get(p);
            if (relay != null) target.add(relay);
        }
    }
}
