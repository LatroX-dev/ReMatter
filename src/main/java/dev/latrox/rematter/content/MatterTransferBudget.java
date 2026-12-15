package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MatterRoutingGraph.machineKey;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineMatterNetwork.Node;
import dev.latrox.rematter.content.MachineMatterNetwork.TransferProgress;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** Tracks the bottleneck and charges each shared relay once per machine transfer. */
final class MatterTransferBudget {
    private final MatterRoutingGraph routes;
    private final DimPos origin;
    private final List<MachineBlockEntity> stores;
    private final List<Node> endpoints;
    private final Map<MatterInventory, MachineBlockEntity> cellHosts;
    private final Predicate<MachineBlockEntity> storeFilter;
    private final boolean restricted;
    private final long gameTick;
    private final Set<MatterCableRelayBlockEntity> relaysOnRoutes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final int fallback = MatterCableBlock.Tier.BASIC.matterRate();
    private int rate = Integer.MAX_VALUE;

    MatterTransferBudget(MatterRoutingGraph routes, DimPos origin, List<MachineBlockEntity> stores, List<Node> endpoints,
                         Map<MatterInventory, MachineBlockEntity> cellHosts, @Nullable Predicate<MachineBlockEntity> allowStore,
                         long gameTick) {
        this.routes = routes;
        this.origin = origin;
        this.stores = stores;
        this.endpoints = endpoints;
        this.cellHosts = cellHosts;
        this.storeFilter = allowStore == null ? s -> true : allowStore;
        this.restricted = allowStore != null;
        this.gameTick = gameTick;
    }

    private boolean include(Set<DimPos> destinations, Map<DimPos, Integer> rates, boolean deposit) {
        if (destinations.isEmpty()) return false;
        var route = routes.route(origin, destinations, rates, deposit, fallback);
        if (!route.reachable()) return false;
        rate = Math.min(rate, route.rate());
        routes.collectRelays(route.path(), relaysOnRoutes);
        return true;
    }

    private boolean includeCells(List<MatterInventory> cells, Map<DimPos, Integer> rates, boolean deposit) {
        var plannedStores = new LinkedHashSet<DimPos>();
        for (var cell : cells) {
            var host = cellHosts.get(cell);
            if (host == null || !storeFilter.test(host)) continue;
            DimPos sk = machineKey(host);
            if (sk != null) plannedStores.add(sk);
        }
        boolean any = false;
        for (DimPos sk : plannedStores) {
            if (include(Set.of(sk), rates, deposit)) any = true;
        }
        return any;
    }

    private void includeEligible(SubstanceKey key, Map<DimPos, Integer> rates, boolean deposit) {
        var eligible = new HashSet<DimPos>();
        for (var store : stores) {
            if (!storeFilter.test(store)) continue;
            DimPos sk = machineKey(store);
            if (sk == null) continue;
            var policy = routes.policyFor(store);
            if (deposit ? policy.canDeposit(key) : policy.canWithdraw(key)) eligible.add(sk);
        }
        include(eligible, rates, deposit);
    }

    void withdrawal(SubstanceKey key, long perLane, int requestedLanes, MatterNetworkInventory.@Nullable KeyTransferPlan plan) {
        var rates = routes.routingRatesFor(key, gameTick, false, Map.of());
        if (plan != null && includeCells(plan.withdrawnByKey().getOrDefault(key, List.of()), rates, false)) return;

        long remaining = Math.multiplyExact(perLane, (long) requestedLanes);
        boolean any = false;
        var cellSources = new ArrayList<Map.Entry<DimPos, Long>>();
        for (var node : endpoints) {
            if (!(node.entity() instanceof MachineBlockEntity store) || !store.kind().isStorage() || !storeFilter.test(store)) continue;
            DimPos sk = machineKey(store);
            if (sk == null || !routes.policyFor(store).canWithdraw(key)) continue;
            for (var cell : node.inventories()) {
                long avail = cell.amount(key);
                if (avail > 0L) cellSources.add(Map.entry(sk, avail));
            }
        }
        cellSources.sort(Comparator.comparingLong(Map.Entry::getValue));
        for (var src : cellSources) {
            if (remaining <= 0L) break;
            if (include(Set.of(src.getKey()), rates, false)) {
                any = true;
                remaining -= Math.min(remaining, src.getValue());
            }
        }
        if (!any) includeEligible(key, rates, false);
    }

    void deposit(SubstanceKey key, long perLane, int requestedLanes, MatterNetworkInventory.@Nullable KeyTransferPlan plan) {
        var rates = routes.routingRatesFor(key, gameTick, false, Map.of());
        boolean any = false;
        boolean needsVoid;
        if (plan != null) {
            any = includeCells(plan.depositedByKey().getOrDefault(key, List.of()), rates, true);
            needsVoid = plan.voidedKeys().contains(key);
        } else {
            long remaining = Math.multiplyExact(perLane, (long) requestedLanes);
            for (int pass = 0; pass < 2 && remaining > 0L; pass++) {
                boolean wantExisting = pass == 0;
                for (var node : endpoints) {
                    if (remaining <= 0L) break;
                    if (!(node.entity() instanceof MachineBlockEntity store) || !store.kind().isStorage() || !storeFilter.test(store)) continue;
                    DimPos sk = machineKey(store);
                    if (sk == null || !routes.policyFor(store).canDeposit(key)) continue;
                    long passRoom = 0L;
                    for (var cell : node.inventories()) {
                        boolean present = cell.occupiesType(key);
                        if (present != wantExisting || !cell.accepts(key)) continue;
                        long free = cell.freeSpace();
                        if (free <= 0L) continue;
                        if (!present && cell.typeCount() >= cell.maximumTypes()) continue;
                        passRoom = passRoom > Long.MAX_VALUE - free ? Long.MAX_VALUE : passRoom + free;
                    }
                    if (passRoom <= 0L) continue;
                    if (include(Set.of(sk), rates, true)) {
                        any = true;
                        remaining -= Math.min(remaining, passRoom);
                    }
                }
            }
            needsVoid = remaining > 0L;
        }
        if (needsVoid) {
            var voidDests = new HashSet<DimPos>();
            for (var store : stores) {
                if (!storeFilter.test(store)) continue;
                DimPos sk = machineKey(store);
                if (sk == null || !routes.policyFor(store).canDeposit(key)) continue;
                var local = store.matterStore();
                if (local == null || !local.voidsOverflow(key)) continue;
                voidDests.add(sk);
            }
            if (include(voidDests, rates, true)) any = true;
        }
        if (!any) includeEligible(key, rates, true);
    }

    TransferProgress advance(MachineBlockEntity machine, ControllerThroughput work, String scopedSignature,
                             long effectiveUnits, int effectiveLanes) {
        if (rate == Integer.MAX_VALUE) {
            var anyDests = stores.stream().filter(storeFilter).map(MatterRoutingGraph::machineKey).filter(Objects::nonNull).collect(Collectors.toSet());
            if (restricted && anyDests.isEmpty()) return TransferProgress.BLOCKED;
            var fwdRoute = routes.unfiltered(origin, anyDests, true, fallback);
            var revRoute = routes.unfiltered(origin, anyDests, false, fallback);
            if (fwdRoute.rate() >= revRoute.rate() && fwdRoute.reachable()) {
                rate = fwdRoute.rate();
                routes.collectRelays(fwdRoute.path(), relaysOnRoutes);
            } else if (revRoute.reachable()) {
                rate = revRoute.rate();
                routes.collectRelays(revRoute.path(), relaysOnRoutes);
            } else {
                rate = !restricted ? routes.matterRate(machine) : fallback;
            }
        }
        String routeSignature = scopedSignature;
        if (!relaysOnRoutes.isEmpty()) {
            var relayIds = new ArrayList<String>(relaysOnRoutes.size());
            for (var relay : relaysOnRoutes) {
                var rl = relay.getLevel();
                relayIds.add((rl == null ? "" : rl.dimension().identifier()) + "@" + relay.getBlockPos().asLong());
            }
            Collections.sort(relayIds);
            routeSignature = scopedSignature + "|relays:" + String.join(",", relayIds);
        }
        if (relaysOnRoutes.isEmpty()) {
            return new TransferProgress(work.advance(routeSignature, effectiveUnits, gameTick, Math.max(1, rate)), effectiveLanes);
        }
        long sharedAllowance = Long.MAX_VALUE;
        for (var relay : relaysOnRoutes) {
            sharedAllowance = Math.min(sharedAllowance, relay.remainingMatterBudget(gameTick));
        }
        long accepted = work.advanceBounded(routeSignature, effectiveUnits, gameTick, Math.max(1, rate), sharedAllowance);
        if (accepted > 0L) {
            for (var relay : relaysOnRoutes) {
                relay.spendMatterBudget(gameTick, accepted);
            }
        }
        return new TransferProgress(work.isComplete(), effectiveLanes);
    }
}
