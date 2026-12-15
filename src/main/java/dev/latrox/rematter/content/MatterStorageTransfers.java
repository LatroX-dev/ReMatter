package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.MachineMatterNetwork.visible;
import static dev.latrox.rematter.content.MatterRoutingGraph.machineKey;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MachineMatterNetwork.CanisterTransferResult;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Routes canister, storage interface and tank transfers through the same relay graph. */
final class MatterStorageTransfers {
    private MatterStorageTransfers() {}

    private static final class CommitHook extends SnapshotJournal<Boolean> {
        private final Runnable onCommit;
        CommitHook(Runnable onCommit) { this.onCommit = onCommit; }
        @Override protected Boolean createSnapshot() { return Boolean.FALSE; }
        @Override protected void revertToSnapshot(Boolean snapshot) {}
        @Override protected void onRootCommit(Boolean originalState) { onCommit.run(); }
    }

    /**
     * Both canister paths select the same physical destination. A transaction journals each mutation
     * and defers relay spending and activity until the root commit. A terminal notifies immediately.
     */
    static CanisterTransferResult canister(
            MachineMatterNetwork network, MatterRoutingGraph routes,
            @Nullable Player viewer, SecurityMode anchorMode, @Nullable MachineBlockEntity pulseOrigin,
            @Nullable DimPos originKey, SubstanceKey key, int requested, boolean deposit,
            java.util.function.@Nullable IntConsumer beforeNotify, @Nullable TransactionContext tx) {
        if (requested <= 0 || !network.ready()) return CanisterTransferResult.NONE;
        if (tx == null && TransferState.hasOpenTransaction()) return CanisterTransferResult.NONE;
        if (deposit && (!PressurizedCanisterData.validMatter(key) || !dev.latrox.rematter.ReMatter.chemistry().isKnown(key))) {
            return CanisterTransferResult.NONE;
        }
        DimPos effectiveOrigin = originKey != null ? originKey : (pulseOrigin != null ? machineKey(pulseOrigin) : null);
        var stores = network.checkpointStores();
        long tick = !stores.isEmpty() && stores.getFirst().getLevel() != null ? stores.getFirst().getLevel().getGameTime() : 0L;
        boolean routeRelays = effectiveOrigin != null && routes.constrained();
        var touched = tx == null ? new LinkedHashSet<MachineBlockEntity>() : null;
        Map<MatterCableRelayBlockEntity, Long> pendingRelaySpend = tx == null ? Map.of() : new IdentityHashMap<>();
        int remaining = requested;
        int totalMoved = 0;
        int storedMoved = 0;
        int voidedMoved = 0;
        var allActivity = new ArrayList<MatterNetworkInventory.MemberActivity>();

        while (remaining > 0) {
            var candidates = new LinkedHashMap<DimPos, MachineBlockEntity>();
            var overflow = new LinkedHashMap<DimPos, MachineBlockEntity>();
            for (var store : stores) {
                if (!visible(anchorMode, store, viewer)) continue;
                DimPos pos = machineKey(store);
                var policy = routes.policyFor(store);
                if (pos == null || !(deposit ? policy.canDeposit(key) : policy.canWithdraw(key))) continue;
                if (tx != null && (!store.networkLive() || !store.storageStatus().equals("ready"))) continue;
                var local = store.matterStore();
                if (local == null) continue;
                if (deposit ? MachineBlockEntity.insertable(local, key, remaining) > 0L : local.amount(key) > 0L) {
                    candidates.put(pos, store);
                } else if (deposit && local.voidsOverflow(key)) {
                    overflow.put(pos, store);
                }
            }
            if (candidates.isEmpty()) candidates = overflow;
            if (candidates.isEmpty()) break;

            MachineBlockEntity chosenStore;
            List<DimPos> usedPath = List.of();
            long routeCap = remaining;
            if (routeRelays) {
                var rates = routes.routingRatesFor(key, tick, true, pendingRelaySpend);
                var route = routes.route(effectiveOrigin, candidates.keySet(), rates, deposit, Integer.MAX_VALUE);
                if (!route.reachable()) break;
                chosenStore = candidates.get(route.path().getLast());
                usedPath = route.path();
                if (routes.throttled()) {
                    routeCap = remainingBudget(routes, usedPath, tick, remaining, pendingRelaySpend);
                }
            } else {
                chosenStore = candidates.values().iterator().next();
            }
            if (chosenStore == null || routeCap <= 0L) break;
            var local = chosenStore.matterStore();
            if (local == null) break;
            int moved = (int) Math.min(remaining, routeCap);
            if (!deposit) moved = (int) Math.min(moved, local.amount(key));
            else if (candidates != overflow) moved = (int) MachineBlockEntity.insertable(local, key, moved);
            if (moved <= 0) break;
            if (tx != null && chosenStore.matterStoreJournal().prepareForMutation(tx) == null) break;
            var delta = Map.of(key, (long) moved);
            var activity = applyStoreTracked(local, deposit, delta);
            if (activity == null) break;
            spend(routes, usedPath, tick, moved, tx == null ? null : pendingRelaySpend);
            if (touched != null) touched.add(chosenStore);
            remaining -= moved;
            totalMoved += moved;
            if (deposit && candidates == overflow) voidedMoved += moved;
            else storedMoved += moved;
            allActivity.addAll(activity);
        }
        if (totalMoved <= 0) return CanisterTransferResult.NONE;
        if (tx == null) {
            if (beforeNotify != null) beforeNotify.accept(totalMoved);
            for (var store : touched) store.setChanged();
            if (pulseOrigin != null && !allActivity.isEmpty()) pulseOrigin.publishNetworkActivity(network, allActivity);
        } else if (!pendingRelaySpend.isEmpty() || !allActivity.isEmpty()) {
            var relaySnapshot = new ArrayList<>(pendingRelaySpend.entrySet());
            var activitySnapshot = List.copyOf(allActivity);
            new CommitHook(() -> {
                for (var entry : relaySnapshot) {
                    entry.getKey().spendMatterBudget(tick, entry.getValue());
                }
                if (!activitySnapshot.isEmpty()) {
                    pulseOrigin.publishNetworkActivity(network, activitySnapshot);
                }
            }).updateSnapshots(tx);
        }
        return new CanisterTransferResult(totalMoved, storedMoved, voidedMoved);
    }

    private static long remainingBudget(MatterRoutingGraph routes, List<DimPos> path, long tick, long maximum,
                                        Map<MatterCableRelayBlockEntity, Long> pending) {
        long allowed = maximum;
        for (var pos : path) {
            var relay = routes.relayAt(pos);
            if (relay == null) continue;
            long spent = pending.getOrDefault(relay, 0L);
            allowed = Math.min(allowed, Math.max(0L, relay.remainingMatterBudget(tick) - spent));
        }
        return allowed;
    }

    private static void spend(MatterRoutingGraph routes, List<DimPos> path, long tick, long moved,
                              @Nullable Map<MatterCableRelayBlockEntity, Long> pending) {
        for (var pos : path) {
            var relay = routes.relayAt(pos);
            if (relay == null) continue;
            if (pending == null) relay.spendMatterBudget(tick, moved);
            else pending.merge(relay, moved, Long::sum);
        }
    }

    static long host(MachineMatterNetwork network, MatterRoutingGraph routes, MachineBlockEntity host,
                     SubstanceKey key, long requested, boolean deposit, boolean simulate) {
        if (requested <= 0L || !network.ready() || TransferState.hasOpenTransaction()) return 0L;
        if (!routes.constrained()) {
            var inventory = network.inventory();
            long moved = deposit ? MachineBlockEntity.insertable(inventory, key, requested)
                    : Math.min(requested, inventory.amount(key));
            if (moved <= 0L || simulate) return moved;
            var delta = Map.of(key, moved);
            var activity = deposit ? host.commitNetworkMatter(network, Map.of(), delta)
                    : host.commitNetworkMatter(network, delta, Map.of());
            if (activity == null) return 0L;
            network.markChanged(activity);
            host.publishNetworkActivity(network, activity);
            return moved;
        }
        DimPos origin = machineKey(host);
        if (origin == null || !(host.getLevel() instanceof ServerLevel level)) return 0L;
        long tick = level.getGameTime();
        long remaining = requested;
        long totalMoved = 0L;
        var simStoreUsed = simulate ? new IdentityHashMap<MachineBlockEntity, Long>() : null;
        Map<MatterCableRelayBlockEntity, Long> simRelaySpent = simulate ? new IdentityHashMap<>() : Map.of();
        Set<MachineBlockEntity> touched = simulate ? null : new LinkedHashSet<>();
        List<MatterNetworkInventory.MemberActivity> allActivity = simulate ? null : new ArrayList<>();

        while (remaining > 0L) {
            var candidates = new LinkedHashMap<DimPos, MachineBlockEntity>();
            for (var store : network.checkpointStores()) {
                DimPos pos = machineKey(store);
                var policy = routes.policyFor(store);
                if (pos == null || !(deposit ? policy.canDeposit(key) : policy.canWithdraw(key))) continue;
                var local = store.matterStore();
                if (local == null) continue;
                long alreadyUsed = simStoreUsed != null ? simStoreUsed.getOrDefault(store, 0L) : 0L;
                if (deposit) {
                    long room = MachineBlockEntity.insertable(local, key, remaining + alreadyUsed) - alreadyUsed;
                    if (room > 0L) candidates.put(pos, store);
                } else {
                    if (local.amount(key) - alreadyUsed > 0L) candidates.put(pos, store);
                }
            }
            if (candidates.isEmpty()) break;

            var rates = routes.routingRatesFor(key, tick, true, simRelaySpent);
            var route = routes.route(origin, candidates.keySet(), rates, deposit, Integer.MAX_VALUE);
            if (!route.reachable()) break;
            var store = candidates.get(route.path().getLast());
            var local = store.matterStore();
            if (local == null) break;

            long routeCap = remainingBudget(routes, route.path(), tick, remaining, simRelaySpent);
            if (routeCap <= 0L) break;
            long alreadyUsed = simStoreUsed != null ? simStoreUsed.getOrDefault(store, 0L) : 0L;
            long moved = routeCap;
            if (!deposit) moved = Math.min(moved, Math.max(0L, local.amount(key) - alreadyUsed));
            else moved = Math.min(moved, Math.max(0L, MachineBlockEntity.insertable(local, key, moved + alreadyUsed) - alreadyUsed));
            if (moved <= 0L) break;

            if (simulate) {
                simStoreUsed.merge(store, moved, Long::sum);
                spend(routes, route.path(), tick, moved, simRelaySpent);
            } else {
                var delta = Map.of(key, moved);
                var activity = applyStoreTracked(local, deposit, delta);
                if (activity == null) break;
                spend(routes, route.path(), tick, moved, null);
                touched.add(store);
                allActivity.addAll(activity);
            }
            remaining -= moved;
            totalMoved += moved;
        }
        if (!simulate && totalMoved > 0L) {
            for (var store : touched) store.setChanged();
            if (!allActivity.isEmpty()) host.publishNetworkActivity(network, allActivity);
        }
        return totalMoved;
    }

    static long tank(MachineMatterNetwork network, MatterRoutingGraph routes, ChemicalTankBlockEntity tank,
                     SubstanceKey key, long requested, boolean deposit, java.util.function.LongConsumer applyTank) {
        if (requested <= 0L || !network.ready() || !(tank.getLevel() instanceof ServerLevel level)) return 0L;
        long tankRate = tank.networkRatePerTick();
        long maximum = Math.min(requested, tankRate);
        var candidates = new HashMap<DimPos, MachineBlockEntity>();
        var overflow = new HashMap<DimPos, MachineBlockEntity>();
        for (var store : network.checkpointStores()) {
            if (!visible(tank.securityMode(), store.securityMode())) continue;
            DimPos pos = machineKey(store);
            var policy = routes.policyFor(store);
            if (pos == null || !(deposit ? policy.canDeposit(key) : policy.canWithdraw(key))) continue;
            var local = store.matterStore();
            if (local == null) continue;
            if (deposit ? MachineBlockEntity.insertable(local, key, maximum) > 0L : local.amount(key) > 0L) {
                candidates.put(pos, store);
            } else if (deposit && local.voidsOverflow(key)) {
                overflow.put(pos, store);
            }
        }
        // Only an explicitly configured void rule can accept overflow, after all real space is exhausted.
        if (candidates.isEmpty()) candidates = overflow;
        if (candidates.isEmpty()) return 0L;

        long tick = level.getGameTime();
        var rates = routes.routingRatesFor(key, tick, true, Map.of());
        var route = routes.route(new DimPos(level.dimension(), tank.getBlockPos()),
                candidates.keySet(), rates, deposit, (int) Math.min(Integer.MAX_VALUE, tankRate));
        if (!route.reachable()) return 0L;
        var store = candidates.get(route.path().getLast());
        var local = store.matterStore();
        long moved = Math.min(maximum, route.rate());
        if (!deposit) moved = Math.min(moved, local.amount(key));
        else if (candidates != overflow) moved = MachineBlockEntity.insertable(local, key, moved);
        if (moved <= 0L) return 0L;
        var delta = Map.of(key, moved);
        if (!(deposit ? local.apply(Map.of(), delta) : local.apply(delta, Map.of()))) return 0L;
        // Commit Tank state and relay budgets BEFORE store.setChanged() / tank.setChanged() can invoke synchronous neighbor callbacks.
        applyTank.accept(moved);
        spend(routes, route.path(), tick, moved, null);
        store.setChanged();
        tank.setChanged();
        return moved;
    }

    private static @Nullable List<MatterNetworkInventory.MemberActivity> applyStoreTracked(
            MatterStore local, boolean deposit, Map<SubstanceKey, Long> delta) {
        if (local instanceof MatterNetworkInventory netInv) {
            return deposit ? netInv.applyTracked(Map.of(), delta) : netInv.applyTracked(delta, Map.of());
        }
        boolean ok = deposit ? local.apply(Map.of(), delta) : local.apply(delta, Map.of());
        if (!ok) return null;
        if (local instanceof MatterInventory inv) {
            return List.of(new MatterNetworkInventory.MemberActivity(inv, !deposit, deposit));
        }
        return List.of();
    }
}
