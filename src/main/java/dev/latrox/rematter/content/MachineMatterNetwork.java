package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlock;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlock;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/**
 * A bounded observation of real, loaded owners across one or more linked dimensions, shared by every machine in it.
 * The aggregate owns no resources; every unit remains in exactly one installed cell.
 */
final class MachineMatterNetwork {
    static final int MAX_NODES = MatterCableBlock.Tier.PRIMAL.networkLimit();
    /** Blocks one exploration may read, so ownerless cable branches only raise the cost of a scan. */
    static final int SCAN_BUDGET = 8 * MAX_NODES;
    static final int MAX_STORAGES = 64;
    static final int FITS = -1;
    static final int TOO_LARGE = MatterCableBlock.Tier.values().length;
    private static final int MAX_ACTIVITY_SEGMENTS = 4;
    private static final int MAX_ACTIVITY_SEGMENT_LENGTH = 64;
    private static final int WITHDRAWAL = 1;
    private static final int DEPOSIT = 2;
    private static final UUID UNOWNED_PLANNING_KEY = new UUID(0L, 0L);
    private final @Nullable UUID owner;
    private final SecurityMode originMode;
    private final List<Node> nodes;
    private final List<Node> endpoints;
    private final List<Node> associated;
    private final Set<BlockEntity> members;
    private final List<MachineBlockEntity> machines;
    private final List<MachineBlockEntity> workers;
    private final List<MachineBlockEntity> interfaces;
    private final Set<Edge> edges;
    private final Set<DimPos> cablePositions;
    private final List<ChunkStamp> chunks;
    private final String status;
    private final int storageCount;
    private final int cellCount;
    private final boolean hasThrottlingRelays;
    private final List<MachineBlockEntity> stores;
    private final List<MachineBlockEntity> primalSources;
    private final List<MachineBlockEntity> primalDestinations;
    private final Map<MatterInventory, MachineBlockEntity> cellHosts = new IdentityHashMap<>();
    private final @Nullable MatterNetworkInventory inventory;
    private final @Nullable Set<BlockEntity> perspectiveMembers;
    private final Map<MachineBlockEntity, RelayMemberPolicy> storePolicies;
    private final long trustEpoch = ChunkRevisions.trustEpoch();
    private long checkedTick = Long.MIN_VALUE, checkedEpoch, rereadTick = Long.MIN_VALUE;

    record ChunkStamp(ServerLevel level, ChunkRevisions.Stamp stamp) {
        boolean matches() { return stamp.matches(level); }
    }

    private record ZoneEdge(int target, MatterCableRelayBlockEntity.FilterRule rule) {}

    /** Directed relay-zone graph supporting O(V+E) reachability per substance key without exponential path enumeration. */
    private static final class ZoneGraph {
        private final Map<Integer, List<ZoneEdge>> adj;
        private final int zoneCount;

        private ZoneGraph(Map<Integer, List<ZoneEdge>> adj, int zoneCount) {
            this.adj = adj;
            this.zoneCount = zoneCount;
        }

        boolean canReach(int start, int goal, java.util.function.Predicate<MatterCableRelayBlockEntity.FilterRule> allowed) {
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

    private static final class RelayMemberPolicy implements MatterNetworkInventory.MemberPolicy {
        static final RelayMemberPolicy UNRESTRICTED = new RelayMemberPolicy(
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
        private final Map<dev.latrox.rematter.chemistry.SubstanceKey, Boolean> withdrawCache = new HashMap<>();
        private final Map<dev.latrox.rematter.chemistry.SubstanceKey, Boolean> depositCache = new HashMap<>();

        private RelayMemberPolicy(@Nullable ZoneGraph graph, int originZone, int storeZone,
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

        static RelayMemberPolicy of(ZoneGraph graph, int originZone, int storeZone) {
            boolean wu = graph.canReach(storeZone, originZone, MatterCableRelayBlockEntity.FilterRule::isUnrestricted);
            boolean du = graph.canReach(originZone, storeZone, MatterCableRelayBlockEntity.FilterRule::isUnrestricted);
            if (wu && du) return UNRESTRICTED;
            boolean anyW = wu || graph.canReach(storeZone, originZone, r -> true);
            boolean anyD = du || graph.canReach(originZone, storeZone, r -> true);
            boolean wp = wu || (anyW && graph.canReach(storeZone, originZone, MatterCableRelayBlockEntity.FilterRule::allowsPrimal));
            boolean dp = du || (anyD && graph.canReach(originZone, storeZone, MatterCableRelayBlockEntity.FilterRule::allowsPrimal));
            return new RelayMemberPolicy(graph, originZone, storeZone, anyW, anyD, wu, du, wp, dp);
        }

        boolean isUnrestricted() { return this == UNRESTRICTED; }

        @Override public boolean canWithdraw(dev.latrox.rematter.chemistry.SubstanceKey key) {
            if (withdrawUnrestricted) return true;
            if (!anyWithdraw || graph == null) return false;
            return withdrawCache.computeIfAbsent(key, k -> graph.canReach(storeZone, originZone, r -> r.allowsOrdinary(k)));
        }

        @Override public boolean canDeposit(dev.latrox.rematter.chemistry.SubstanceKey key) {
            if (depositUnrestricted) return true;
            if (!anyDeposit || graph == null) return false;
            return depositCache.computeIfAbsent(key, k -> graph.canReach(originZone, storeZone, r -> r.allowsOrdinary(k)));
        }

        @Override public boolean allowsAnyWithdraw() { return anyWithdraw; }
        @Override public boolean allowsAnyDeposit() { return anyDeposit; }
        boolean canWithdrawPrimal() { return withdrawPrimal; }
        boolean canDepositPrimal() { return depositPrimal; }
    }

    MachineMatterNetwork(UUID owner, SecurityMode originMode, List<Node> nodes, Set<Edge> edges, List<ChunkStamp> chunks,
                         String status, int storageCount, List<MachineBlockEntity> stores,
                         @Nullable MatterNetworkInventory inventory) {
        this(owner, originMode, nodes, edges, chunks, status, storageCount, stores, inventory, null, Map.of());
    }

    MachineMatterNetwork(UUID owner, SecurityMode originMode, List<Node> nodes, Set<Edge> edges, List<ChunkStamp> chunks,
                         String status, int storageCount, List<MachineBlockEntity> stores,
                         @Nullable MatterNetworkInventory inventory,
                         @Nullable Set<BlockEntity> perspectiveMembers,
                         Map<MachineBlockEntity, RelayMemberPolicy> storePolicies) {
        this.owner = owner;
        this.originMode = Objects.requireNonNull(originMode);
        this.nodes = List.copyOf(nodes);
        this.endpoints = this.nodes.stream().filter(node -> !node.cable()).toList();
        this.associated = this.nodes.stream().filter(node -> node.entity instanceof MachinePortBlockEntity
                || node.entity instanceof MatterCableRelayBlockEntity
                || node.entity instanceof EntangledLinkBlockEntity
                || node.entity instanceof DimensionalEntangledLinkBlockEntity
                || node.entity instanceof MachineBlockEntity machine && IndustrialStructure.isIndustrial(machine.kind())).toList();
        var entities = Collections.newSetFromMap(new IdentityHashMap<BlockEntity, Boolean>());
        this.nodes.stream().map(Node::entity).filter(Objects::nonNull).forEach(entities::add);
        this.members = Collections.unmodifiableSet(entities);
        this.machines = endpoints.stream().map(Node::entity).filter(MachineBlockEntity.class::isInstance)
                .map(MachineBlockEntity.class::cast).toList();
        this.workers = machines.stream().filter(machine -> machine.kind().processes()).toList();
        this.interfaces = machines.stream().filter(machine -> machine.kind() == MachineKind.NETWORK_INTERFACE).toList();
        this.edges = Set.copyOf(edges);
        this.cablePositions = this.nodes.stream().filter(Node::cable).map(Node::key).filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet());
        this.chunks = List.copyOf(chunks);
        this.status = status;
        this.storageCount = storageCount;
        this.cellCount = stores.stream().mapToInt(MachineBlockEntity::networkCellCount).sum();
        boolean throttled = false;
        for (Node n : this.associated) {
            if (n.entity instanceof MatterCableRelayBlockEntity r && r.matterLimit() > 0) { throttled = true; break; }
        }
        this.hasThrottlingRelays = throttled;
        this.stores = List.copyOf(stores);
        for (var node : endpoints) {
            if (node.entity instanceof MachineBlockEntity machine) {
                for (var cell : node.inventories) cellHosts.put(cell, machine);
            }
        }
        this.inventory = inventory;
        this.perspectiveMembers = perspectiveMembers;
        this.storePolicies = storePolicies;
        // Primal-only Drives also participate, even when they have no ordinary inventory in stores.
        var drives = machines.stream().filter(machine -> machine.kind() == MachineKind.DRIVE).toList();
        primalSources = drives.stream().filter(drive -> policyFor(drive).canWithdrawPrimal()).toList();
        primalDestinations = drives.stream().filter(drive -> policyFor(drive).canDepositPrimal()).toList();
    }

    private boolean sharesPerspective(BlockEntity origin) {
        return members.contains(origin) && (perspectiveMembers == null || perspectiveMembers.contains(origin));
    }

    private void shareWithEndpoints() {
        // An incomplete exploration can report a different boundary from each endpoint.
        if (!managementAvailable()) return;
        for (var node : endpoints) {
            if (node.entity instanceof MachineBlockEntity machine && current(machine, false)) machine.cacheNetwork(this);
            else if (node.entity instanceof WirelessAccessPointBlockEntity ap && current(ap, false)) ap.cacheNetwork(this);
            else if (node.entity instanceof MatterLevelEmitterBlockEntity emitter && current(emitter, false)) emitter.cacheNetwork(this);
            else if (node.entity instanceof MatterMonitorBlockEntity monitor && current(monitor, false)) monitor.cacheNetwork(this);
            else if (node.entity instanceof ChemicalTankBlockEntity tank && current(tank, false)) tank.cacheNetwork(this);
        }
    }

    private RelayMemberPolicy policyFor(MachineBlockEntity store) {
        if (storePolicies.isEmpty()) return RelayMemberPolicy.UNRESTRICTED;
        return storePolicies.getOrDefault(store, RelayMemberPolicy.UNRESTRICTED);
    }

    List<MachineBlockEntity> depositStores(dev.latrox.rematter.chemistry.SubstanceKey target) {
        if (storePolicies.isEmpty()) return stores;
        return stores.stream().filter(s -> policyFor(s).canDeposit(target)).toList();
    }

    // A public endpoint may be wired to private devices of the same owner.
    // The scan's connection permissions alone do not authorize a broadcast.
    public static boolean visible(SecurityMode audience, SecurityMode member) {
        return member == SecurityMode.PUBLIC || audience == SecurityMode.PRIVATE
                || audience == SecurityMode.TRUSTED && member == SecurityMode.TRUSTED;
    }

    static boolean visible(SecurityMode audience, MachineBlockEntity member, @Nullable Player viewer) {
        return viewer == null ? visible(audience, member.securityMode()) : member.canAccess(viewer);
    }

    private static MatterNetworkInventory buildInventory(List<Node> storageNodes,
            Map<MachineBlockEntity, RelayMemberPolicy> storePolicies) {
        var mergedVoid = dev.latrox.rematter.chemistry.VoidPolicy.merge(storageNodes.stream().map(Node::voidPolicy).toList());
        if (storePolicies.isEmpty()) {
            return new MatterNetworkInventory(
                    storageNodes.stream().flatMap(node -> node.inventories.stream()).toList(),
                    mergedVoid);
        } else {
            var invList = new ArrayList<MatterInventory>();
            var polList = new ArrayList<MatterNetworkInventory.MemberPolicy>();
            var voidRules = new ArrayList<MatterNetworkInventory.VoidRule>();
            for (var sNode : storageNodes) {
                var store = (MachineBlockEntity) sNode.entity;
                var pol = storePolicies.getOrDefault(store, RelayMemberPolicy.UNRESTRICTED);
                MatterNetworkInventory.MemberPolicy mp = pol.isUnrestricted()
                        ? MatterNetworkInventory.MemberPolicy.UNRESTRICTED : pol;
                for (var inv : sNode.inventories) {
                    invList.add(inv);
                    polList.add(mp);
                }
                if (sNode.voidPolicy.present()) {
                    voidRules.add(new MatterNetworkInventory.VoidRule(sNode.voidPolicy, mp));
                }
            }
            return new MatterNetworkInventory(invList, mergedVoid, polList, voidRules);
        }
    }

    private @Nullable MatterNetworkInventory filteredInventory;

    @Nullable MatterNetworkInventory telemetryInventory(SecurityMode audience) {
        return telemetryInventory(audience, null);
    }

    @Nullable MatterNetworkInventory telemetryInventory(SecurityMode audience, @Nullable Player viewer) {
        return telemetryInventory(store -> visible(audience, store, viewer), viewer == null && audience == originMode);
    }

    @Nullable MatterNetworkInventory telemetryInventory(java.util.function.Predicate<MachineBlockEntity> allowStore) {
        return telemetryInventory(allowStore, false);
    }

    private @Nullable MatterNetworkInventory telemetryInventory(java.util.function.Predicate<MachineBlockEntity> allowStore, boolean cacheable) {
        if (!ready()) return null;
        if (stores.stream().allMatch(allowStore)) return inventory;
        // A network is shared only within one perspective. Mode changes invalidate its topology.
        if (cacheable && filteredInventory != null) return filteredInventory;
        var allowed = endpoints.stream().filter(node -> node.entity instanceof MachineBlockEntity machine
                && machine.kind().isStorage() && allowStore.test(machine)
                && (!node.inventories.isEmpty() || node.voidPolicy.present())).toList();
        if (allowed.isEmpty()) return null;
        var view = buildInventory(allowed, storePolicies);
        if (cacheable) filteredInventory = view;
        return view;
    }

    record CanisterTransferResult(int accepted, int stored, int voided) {
        static final CanisterTransferResult NONE = new CanisterTransferResult(0, 0, 0);
    }

    private static final class CommitHook extends net.neoforged.neoforge.transfer.transaction.SnapshotJournal<Boolean> {
        private final Runnable onCommit;
        CommitHook(Runnable onCommit) { this.onCommit = onCommit; }
        @Override protected Boolean createSnapshot() { return Boolean.FALSE; }
        @Override protected void revertToSnapshot(Boolean snapshot) {}
        @Override protected void onRootCommit(Boolean originalState) { onCommit.run(); }
    }

    /** Routes and commits a canister fill/drain from a wired or wireless terminal, filtering Drives by viewer ACL and enforcing relay budgets. */
    CanisterTransferResult transferCanisterMatter(@Nullable Player viewer, SecurityMode anchorMode, @Nullable MachineBlockEntity pulseOrigin,
                                                  @Nullable DimPos originKey, SubstanceKey key, int requested, boolean deposit,
                                                  java.util.function.@Nullable IntConsumer beforeNotify) {
        if (requested <= 0 || !ready() || Transaction.getCurrentOpenedTransaction() != null) return CanisterTransferResult.NONE;
        if (deposit && (!PressurizedCanisterData.validMatter(key) || !dev.latrox.rematter.ReMatter.chemistry().isKnown(key))) {
            return CanisterTransferResult.NONE;
        }
        DimPos effectiveOrigin = originKey != null ? originKey : (pulseOrigin != null ? machineKey(pulseOrigin) : null);
        long tick = !stores.isEmpty() && stores.getFirst().getLevel() != null ? stores.getFirst().getLevel().getGameTime() : 0L;
        boolean routeRelays = effectiveOrigin != null && (hasThrottlingRelays || !storePolicies.isEmpty());
        if (routeRelays) ensureRoutingGraph();

        int remaining = requested;
        int totalMoved = 0;
        int storedMoved = 0;
        int voidedMoved = 0;
        var touched = new LinkedHashSet<MachineBlockEntity>();
        var allActivity = new ArrayList<MatterNetworkInventory.MemberActivity>();

        while (remaining > 0) {
            var candidates = new LinkedHashMap<DimPos, MachineBlockEntity>();
            var overflow = new LinkedHashMap<DimPos, MachineBlockEntity>();
            for (var store : stores) {
                if (!visible(anchorMode, store, viewer)) continue;
                DimPos pos = machineKey(store);
                var policy = policyFor(store);
                if (pos == null || !(deposit ? policy.canDeposit(key) : policy.canWithdraw(key))) continue;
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
                var rates = routingRatesFor(key, tick, true, Map.of());
                var route = ControllerThroughput.bestRoute(effectiveOrigin, candidates.keySet(), rates,
                        deposit ? cachedForwardAdj : cachedReverseAdj, Integer.MAX_VALUE);
                if (!route.reachable()) break;
                chosenStore = candidates.get(route.path().getLast());
                usedPath = route.path();
                if (hasThrottlingRelays && cachedThrottlingRelays != null) {
                    long relayCap = Long.MAX_VALUE;
                    for (var pos : usedPath) {
                        var relay = cachedThrottlingRelays.get(pos);
                        if (relay != null) relayCap = Math.min(relayCap, relay.remainingMatterBudget(tick));
                    }
                    routeCap = Math.min(routeCap, relayCap);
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
            var delta = Map.of(key, (long) moved);
            var activity = applyStoreTracked(local, deposit, delta);
            if (activity == null) break;
            if (!usedPath.isEmpty() && cachedThrottlingRelays != null) {
                for (var pos : usedPath) {
                    var relay = cachedThrottlingRelays.get(pos);
                    if (relay != null) relay.spendMatterBudget(tick, moved);
                }
            }
            remaining -= moved;
            totalMoved += moved;
            if (deposit && candidates == overflow) voidedMoved += moved;
            else storedMoved += moved;
            touched.add(chosenStore);
            allActivity.addAll(activity);
        }
        if (totalMoved <= 0) return CanisterTransferResult.NONE;
        if (beforeNotify != null) beforeNotify.accept(totalMoved);
        for (var store : touched) store.setChanged();
        if (pulseOrigin != null && !allActivity.isEmpty()) {
            pulseOrigin.publishNetworkActivity(this, allActivity);
        }
        return new CanisterTransferResult(totalMoved, storedMoved, voidedMoved);
    }

    /** Transactional counterpart of {@link #transferCanisterMatter} for atomic item/chemical hand transfers on non-storage machines. */
    CanisterTransferResult transferCanisterMatterTransactional(
            @Nullable Player viewer, SecurityMode anchorMode, MachineBlockEntity origin,
            SubstanceKey key, int requested, boolean deposit,
            net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        if (requested <= 0 || !ready()) return CanisterTransferResult.NONE;
        if (deposit && (!PressurizedCanisterData.validMatter(key) || !dev.latrox.rematter.ReMatter.chemistry().isKnown(key))) {
            return CanisterTransferResult.NONE;
        }
        DimPos effectiveOrigin = machineKey(origin);
        long tick = !stores.isEmpty() && stores.getFirst().getLevel() != null ? stores.getFirst().getLevel().getGameTime() : 0L;
        boolean routeRelays = effectiveOrigin != null && (hasThrottlingRelays || !storePolicies.isEmpty());
        if (routeRelays) ensureRoutingGraph();

        int remaining = requested;
        int totalMoved = 0;
        int storedMoved = 0;
        int voidedMoved = 0;
        var pendingRelaySpend = new IdentityHashMap<MatterCableRelayBlockEntity, Long>();
        var allActivity = new ArrayList<MatterNetworkInventory.MemberActivity>();

        while (remaining > 0) {
            var candidates = new LinkedHashMap<DimPos, MachineBlockEntity>();
            var overflow = new LinkedHashMap<DimPos, MachineBlockEntity>();
            for (var store : stores) {
                if (!visible(anchorMode, store, viewer)) continue;
                DimPos pos = machineKey(store);
                var policy = policyFor(store);
                if (pos == null || !(deposit ? policy.canDeposit(key) : policy.canWithdraw(key))) continue;
                if (!store.networkLive() || !store.storageStatus().equals("ready")) continue;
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
                var rates = routingRatesFor(key, tick, true, pendingRelaySpend);
                var route = ControllerThroughput.bestRoute(effectiveOrigin, candidates.keySet(), rates,
                        deposit ? cachedForwardAdj : cachedReverseAdj, Integer.MAX_VALUE);
                if (!route.reachable()) break;
                chosenStore = candidates.get(route.path().getLast());
                usedPath = route.path();
                if (hasThrottlingRelays && cachedThrottlingRelays != null) {
                    long relayCap = Long.MAX_VALUE;
                    for (var pos : usedPath) {
                        var relay = cachedThrottlingRelays.get(pos);
                        if (relay != null) {
                            long spent = pendingRelaySpend.getOrDefault(relay, 0L);
                            relayCap = Math.min(relayCap, Math.max(0L, relay.remainingMatterBudget(tick) - spent));
                        }
                    }
                    routeCap = Math.min(routeCap, relayCap);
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
            if (chosenStore.matterStoreJournal().prepareForMutation(tx) == null) break;
            var delta = Map.of(key, (long) moved);
            var activity = applyStoreTracked(local, deposit, delta);
            if (activity == null) break;
            if (!usedPath.isEmpty() && cachedThrottlingRelays != null) {
                for (var pos : usedPath) {
                    var relay = cachedThrottlingRelays.get(pos);
                    if (relay != null) pendingRelaySpend.merge(relay, (long) moved, Long::sum);
                }
            }
            remaining -= moved;
            totalMoved += moved;
            if (deposit && candidates == overflow) voidedMoved += moved;
            else storedMoved += moved;
            allActivity.addAll(activity);
        }
        if (totalMoved <= 0) return CanisterTransferResult.NONE;
        if (!pendingRelaySpend.isEmpty() || !allActivity.isEmpty()) {
            var relaySnapshot = new ArrayList<>(pendingRelaySpend.entrySet());
            var activitySnapshot = List.copyOf(allActivity);
            new CommitHook(() -> {
                for (var entry : relaySnapshot) {
                    entry.getKey().spendMatterBudget(tick, entry.getValue());
                }
                if (!activitySnapshot.isEmpty()) {
                    origin.publishNetworkActivity(this, activitySnapshot);
                }
            }).updateSnapshots(tx);
        }
        return new CanisterTransferResult(totalMoved, storedMoved, voidedMoved);
    }

    /** Routes automation-interface (AE2/RS) direct matter transfers with full relay filter and per-tick budget enforcement. */
    long transferHostMatter(MachineBlockEntity host, SubstanceKey key, long requested, boolean deposit, boolean simulate) {
        if (requested <= 0L || !ready() || Transaction.getCurrentOpenedTransaction() != null) return 0L;
        if (!hasThrottlingRelays && storePolicies.isEmpty()) {
            if (deposit) {
                long accepted = MachineBlockEntity.insertable(inventory, key, requested);
                if (accepted <= 0L || simulate) return accepted;
                var activity = host.commitNetworkMatter(this, Map.of(), Map.of(key, accepted));
                if (activity == null) return 0L;
                markChanged(activity);
                host.publishNetworkActivity(this, activity);
                return accepted;
            } else {
                long extracted = Math.min(requested, inventory.amount(key));
                if (extracted <= 0L || simulate) return extracted;
                var activity = host.commitNetworkMatter(this, Map.of(key, extracted), Map.of());
                if (activity == null) return 0L;
                markChanged(activity);
                host.publishNetworkActivity(this, activity);
                return extracted;
            }
        }
        DimPos origin = machineKey(host);
        if (origin == null || !(host.getLevel() instanceof ServerLevel level)) return 0L;
        ensureRoutingGraph();
        long tick = level.getGameTime();
        long remaining = requested;
        long totalMoved = 0L;
        var simStoreUsed = simulate ? new IdentityHashMap<MachineBlockEntity, Long>() : null;
        var simRelaySpent = simulate ? new IdentityHashMap<MatterCableRelayBlockEntity, Long>() : null;
        Set<MachineBlockEntity> touched = simulate ? null : new LinkedHashSet<>();
        List<MatterNetworkInventory.MemberActivity> allActivity = simulate ? null : new ArrayList<>();

        while (remaining > 0L) {
            var candidates = new LinkedHashMap<DimPos, MachineBlockEntity>();
            for (var store : stores) {
                DimPos pos = machineKey(store);
                var policy = policyFor(store);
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

            var rates = routingRatesFor(key, tick, true, simRelaySpent != null ? simRelaySpent : Map.of());
            var route = ControllerThroughput.bestRoute(origin, candidates.keySet(), rates,
                    deposit ? cachedForwardAdj : cachedReverseAdj, Integer.MAX_VALUE);
            if (!route.reachable()) break;
            var store = candidates.get(route.path().getLast());
            var local = store.matterStore();
            if (local == null) break;

            long routeCap = remaining;
            if (cachedThrottlingRelays != null) {
                for (var pos : route.path()) {
                    var relay = cachedThrottlingRelays.get(pos);
                    if (relay != null) {
                        long spent = simRelaySpent != null ? simRelaySpent.getOrDefault(relay, 0L) : 0L;
                        routeCap = Math.min(routeCap, Math.max(0L, relay.remainingMatterBudget(tick) - spent));
                    }
                }
            }
            if (routeCap <= 0L) break;
            long alreadyUsed = simStoreUsed != null ? simStoreUsed.getOrDefault(store, 0L) : 0L;
            long moved = routeCap;
            if (!deposit) moved = Math.min(moved, Math.max(0L, local.amount(key) - alreadyUsed));
            else moved = Math.min(moved, Math.max(0L, MachineBlockEntity.insertable(local, key, moved + alreadyUsed) - alreadyUsed));
            if (moved <= 0L) break;

            if (simulate) {
                simStoreUsed.merge(store, moved, Long::sum);
                if (cachedThrottlingRelays != null) {
                    for (var pos : route.path()) {
                        var relay = cachedThrottlingRelays.get(pos);
                        if (relay != null) simRelaySpent.merge(relay, moved, Long::sum);
                    }
                }
            } else {
                var delta = Map.of(key, moved);
                var activity = applyStoreTracked(local, deposit, delta);
                if (activity == null) break;
                if (cachedThrottlingRelays != null) {
                    for (var pos : route.path()) {
                        var relay = cachedThrottlingRelays.get(pos);
                        if (relay != null) relay.spendMatterBudget(tick, moved);
                    }
                }
                touched.add(store);
                allActivity.addAll(activity);
            }
            remaining -= moved;
            totalMoved += moved;
        }
        if (!simulate && totalMoved > 0L) {
            for (var store : touched) store.setChanged();
            if (!allActivity.isEmpty()) host.publishNetworkActivity(this, allActivity);
        }
        return totalMoved;
    }

    private static @Nullable List<MatterNetworkInventory.MemberActivity> applyStoreTracked(
            dev.latrox.rematter.chemistry.MatterStore local, boolean deposit, Map<SubstanceKey, Long> delta) {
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

    private Map<DimPos, Integer> routingRatesFor(SubstanceKey key, long tick, boolean checkBudget,
                                                 Map<MatterCableRelayBlockEntity, Long> alreadySpent) {
        var rates = cachedNodeRates;
        for (var node : associated) {
            if (!(node.entity instanceof MatterCableRelayBlockEntity relay)) continue;
            long left;
            if (!relay.filterRule().allowsOrdinary(key)) {
                left = 0L;
            } else if (checkBudget) {
                long spent = alreadySpent.getOrDefault(relay, 0L);
                left = Math.max(0L, relay.remainingMatterBudget(tick) - spent);
            } else {
                continue;
            }
            if (left >= rates.getOrDefault(node.key, Integer.MAX_VALUE)) continue;
            if (rates == cachedNodeRates) rates = new HashMap<>(cachedNodeRates);
            rates.put(node.key, (int) Math.min(Integer.MAX_VALUE, left));
        }
        return rates;
    }

    String status() { return status; }
    boolean ready() { return status.equals("ready") && inventory != null; }
    @Nullable MatterNetworkInventory inventory() { return inventory; }
    void markChanged() { stores.forEach(MachineBlockEntity::setChanged); }
    void markChanged(List<MatterNetworkInventory.MemberActivity> changes) {
        var touched = new HashSet<MachineBlockEntity>();
        for (var move : changes) {
            var host = cellHosts.get(move.inventory());
            if (host != null && touched.add(host)) host.setChanged();
        }
    }
    boolean hasCables() { return !cablePositions.isEmpty(); }

    private static @Nullable DimPos machineKey(MachineBlockEntity machine) {
        return machine.getLevel() instanceof ServerLevel sl ? new DimPos(sl.dimension(), machine.getBlockPos()) : null;
    }

    private final Map<DimPos, MatterCableBlock.Tier> throughputTiers = new HashMap<>();
    private final Map<DimPos, Integer> matterRates = new HashMap<>();
    private @Nullable Map<DimPos, Integer> cachedNodeRates;
    private @Nullable Map<DimPos, MatterCableRelayBlockEntity> cachedThrottlingRelays;
    private @Nullable Map<DimPos, List<DimPos>> cachedForwardAdj;
    private @Nullable Map<DimPos, List<DimPos>> cachedReverseAdj;

    private void ensureRoutingGraph() {
        if (cachedNodeRates != null) return;
        var nodeRates = new HashMap<DimPos, Integer>();
        var throttling = new HashMap<DimPos, MatterCableRelayBlockEntity>();
        var oneWay = new HashMap<DimPos, MatterCableRelayBlockEntity>();
        for (var node : nodes) {
            if (node.cable()) nodeRates.put(node.key, MatterCableBlock.Tier.values()[node.cableTier].matterRate());
            else if (node.entity instanceof EntangledLinkBlockEntity) nodeRates.put(node.key, MatterCableBlock.Tier.BASIC.matterRate());
            else if (node.entity instanceof DimensionalEntangledLinkBlockEntity) nodeRates.put(node.key, MatterCableBlock.Tier.PRIMAL.matterRate());
            else if (node.entity instanceof MatterCableRelayBlockEntity relay) {
                int lim = relay.effectiveMatterRate();
                if (lim > 0 && lim < Integer.MAX_VALUE) {
                    nodeRates.put(node.key, lim);
                    throttling.put(node.key, relay);
                }
                if (relay.isOneWay()) oneWay.put(node.key, relay);
            }
        }
        var fwd = new HashMap<DimPos, List<DimPos>>();
        var rev = new HashMap<DimPos, List<DimPos>>();
        for (var edge : edges) {
            addDirectedEdge(edge.first, edge.second, oneWay, fwd, rev);
            addDirectedEdge(edge.second, edge.first, oneWay, fwd, rev);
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
                                         java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        DimPos originKey = machineKey(machine);
        if (originKey == null) return MatterCableBlock.Tier.BASIC;
        if (allowStore == null) {
            return throughputTiers.computeIfAbsent(originKey, origin -> computeThroughputTier(origin, null));
        }
        return computeThroughputTier(originKey, allowStore);
    }

    private MatterCableBlock.Tier computeThroughputTier(DimPos origin,
                                                        java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        var tiers = new HashMap<DimPos, Integer>();
        var neighbors = new HashMap<DimPos, List<DimPos>>();
        for (var node : nodes) {
            if (node.cable()) tiers.put(node.key, node.cableTier);
            else if (node.entity instanceof EntangledLinkBlockEntity) tiers.put(node.key, 0);
            else if (node.entity instanceof DimensionalEntangledLinkBlockEntity) tiers.put(node.key, MatterCableBlock.Tier.PRIMAL.ordinal());
        }
        for (var edge : edges) {
            neighbors.computeIfAbsent(edge.first, k -> new ArrayList<>()).add(edge.second);
            neighbors.computeIfAbsent(edge.second, k -> new ArrayList<>()).add(edge.first);
        }
        var destinations = stores.stream()
                .filter(store -> allowStore == null || allowStore.test(store))
                .map(MachineMatterNetwork::machineKey)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (destinations.isEmpty()) return MatterCableBlock.Tier.BASIC;
        return MatterCableBlock.Tier.values()[ControllerThroughput.bestTier(origin, destinations, tiers, neighbors)];
    }

    int matterRate(MachineBlockEntity machine) {
        if (!hasThrottlingRelays && storePolicies.isEmpty()) return throughputTier(machine).matterRate();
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

    record TransferProgress(boolean complete, int lanes) {
        static final TransferProgress BLOCKED = new TransferProgress(false, 0);
    }

    /**
     * Advances a machine's Matter transfer budget using the actual participating source/target Drives and
     * enforcing shared per-tick Matter/t caps on any inline throttling relays along the traversed routes.
     */
    boolean advanceTransfer(MachineBlockEntity machine, ControllerThroughput work, String signature,
                            long units, long gameTick,
                            Map<dev.latrox.rematter.chemistry.SubstanceKey, Long> inputs,
                            Map<dev.latrox.rematter.chemistry.SubstanceKey, Long> outputs) {
        return advanceTransferPlanned(machine, work, signature, units, gameTick, inputs, outputs, 1, null).complete();
    }

    TransferProgress advanceTransferPlanned(MachineBlockEntity machine, ControllerThroughput work, String signature,
                                            long perLaneUnits, long gameTick,
                                            Map<dev.latrox.rematter.chemistry.SubstanceKey, Long> singleInputs,
                                            Map<dev.latrox.rematter.chemistry.SubstanceKey, Long> singleOutputs,
                                            int lanes,
                                            java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        if (!ready()) return TransferProgress.BLOCKED;
        int requestedLanes = Math.max(1, lanes);
        String scopedSignature = signature + "|u:" + perLaneUnits;
        boolean hasMatter = !singleInputs.isEmpty() || !singleOutputs.isEmpty();
        var planningInv = allowStore == null ? inventory : telemetryInventory(allowStore);
        // Fast path when no relays exist: still filter destinations by allowStore and clamp multi-lane prefix.
        if (!hasThrottlingRelays && storePolicies.isEmpty()) {
            if (allowStore != null && hasMatter && stores.stream().noneMatch(allowStore)) {
                return TransferProgress.BLOCKED;
            }
            int effectiveLanes = requestedLanes;
            if (requestedLanes > 1 && hasMatter && planningInv != null) {
                var prefixPlan = planningInv.planTransferKeys(singleInputs, singleOutputs, requestedLanes);
                if (prefixPlan == null) return TransferProgress.BLOCKED;
                effectiveLanes = Math.min(requestedLanes, prefixPlan.plannedLanes());
            }
            long effectiveUnits = Math.multiplyExact(perLaneUnits, effectiveLanes);
            boolean done = work.advance(scopedSignature, effectiveUnits, gameTick, throughputTier(machine, allowStore).matterRate());
            return new TransferProgress(done, effectiveLanes);
        }
        DimPos origin = machineKey(machine);
        if (origin == null) {
            long total = Math.multiplyExact(perLaneUnits, requestedLanes);
            return new TransferProgress(work.advance(scopedSignature, total, gameTick, MatterCableBlock.Tier.BASIC.matterRate()), requestedLanes);
        }
        ensureRoutingGraph();
        int fallback = MatterCableBlock.Tier.BASIC.matterRate();
        int rate = Integer.MAX_VALUE;
        var relaysOnRoutes = Collections.newSetFromMap(new IdentityHashMap<MatterCableRelayBlockEntity, Boolean>());
        java.util.function.Predicate<MachineBlockEntity> storeFilter = allowStore == null ? s -> true : allowStore;
        var transferPlan = hasMatter && planningInv != null
                ? planningInv.planTransferKeys(singleInputs, singleOutputs, requestedLanes) : null;
        if (hasMatter && planningInv != null && transferPlan == null) {
            return TransferProgress.BLOCKED;
        }
        int effectiveLanes = transferPlan != null ? Math.min(requestedLanes, transferPlan.plannedLanes()) : requestedLanes;
        long effectiveUnits = Math.multiplyExact(perLaneUnits, effectiveLanes);
        if (!singleInputs.isEmpty()) {
            for (var entry : singleInputs.entrySet()) {
                var key = entry.getKey();
                var keyRates = routingRatesFor(key, gameTick, false, Map.of());
                boolean routedAny = false;
                if (transferPlan != null) {
                    var plannedCells = transferPlan.withdrawnByKey().getOrDefault(key, List.of());
                    var plannedStores = new LinkedHashSet<DimPos>();
                    for (var cell : plannedCells) {
                        var host = cellHosts.get(cell);
                        if (host == null || !storeFilter.test(host)) continue;
                        DimPos sk = machineKey(host);
                        if (sk != null) plannedStores.add(sk);
                    }
                    for (DimPos sk : plannedStores) {
                        var route = ControllerThroughput.bestRoute(origin, Set.of(sk), keyRates, cachedReverseAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                            routedAny = true;
                        }
                    }
                }
                if (!routedAny) {
                    long remaining = Math.multiplyExact(entry.getValue(), (long) Math.max(1, lanes));
                    var cellSources = new ArrayList<Map.Entry<DimPos, Long>>();
                    for (var node : endpoints) {
                        if (!(node.entity instanceof MachineBlockEntity store) || !store.kind().isStorage() || !storeFilter.test(store)) continue;
                        DimPos sk = machineKey(store);
                        if (sk == null || !policyFor(store).canWithdraw(key)) continue;
                        for (var cell : node.inventories) {
                            long avail = cell.amount(key);
                            if (avail > 0L) cellSources.add(Map.entry(sk, avail));
                        }
                    }
                    cellSources.sort(Comparator.comparingLong(Map.Entry::getValue));
                    for (var src : cellSources) {
                        if (remaining <= 0L) break;
                        var route = ControllerThroughput.bestRoute(origin, Set.of(src.getKey()), keyRates, cachedReverseAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                            routedAny = true;
                            remaining -= Math.min(remaining, src.getValue());
                        }
                    }
                }
                if (!routedAny) {
                    var allEligible = new HashSet<DimPos>();
                    for (var store : stores) {
                        if (!storeFilter.test(store)) continue;
                        DimPos sk = machineKey(store);
                        if (sk != null && policyFor(store).canWithdraw(key)) allEligible.add(sk);
                    }
                    if (!allEligible.isEmpty()) {
                        var route = ControllerThroughput.bestRoute(origin, allEligible, keyRates, cachedReverseAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                        }
                    }
                }
            }
        }
        if (!singleOutputs.isEmpty()) {
            for (var entry : singleOutputs.entrySet()) {
                var key = entry.getKey();
                var keyRates = routingRatesFor(key, gameTick, false, Map.of());
                boolean routedAny = false;
                boolean needsVoid = false;
                if (transferPlan != null) {
                    var plannedCells = transferPlan.depositedByKey().getOrDefault(key, List.of());
                    var plannedStores = new LinkedHashSet<DimPos>();
                    for (var cell : plannedCells) {
                        var host = cellHosts.get(cell);
                        if (host == null || !storeFilter.test(host)) continue;
                        DimPos sk = machineKey(host);
                        if (sk != null) plannedStores.add(sk);
                    }
                    for (DimPos sk : plannedStores) {
                        var route = ControllerThroughput.bestRoute(origin, Set.of(sk), keyRates, cachedForwardAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                            routedAny = true;
                        }
                    }
                    needsVoid = transferPlan.voidedKeys().contains(key);
                } else {
                    long remaining = Math.multiplyExact(entry.getValue(), (long) Math.max(1, lanes));
                    for (int pass = 0; pass < 2 && remaining > 0L; pass++) {
                        boolean wantExisting = pass == 0;
                        for (var node : endpoints) {
                            if (remaining <= 0L) break;
                            if (!(node.entity instanceof MachineBlockEntity store) || !store.kind().isStorage() || !storeFilter.test(store)) continue;
                            DimPos sk = machineKey(store);
                            if (sk == null || !policyFor(store).canDeposit(key)) continue;
                            long passRoom = 0L;
                            for (var cell : node.inventories) {
                                boolean present = cell.occupiesType(key);
                                if (present != wantExisting || !cell.accepts(key)) continue;
                                long free = cell.freeSpace();
                                if (free <= 0L) continue;
                                if (!present && cell.typeCount() >= cell.maximumTypes()) continue;
                                passRoom = passRoom > Long.MAX_VALUE - free ? Long.MAX_VALUE : passRoom + free;
                            }
                            if (passRoom <= 0L) continue;
                            var route = ControllerThroughput.bestRoute(origin, Set.of(sk), keyRates, cachedForwardAdj, fallback);
                            if (route.reachable()) {
                                rate = Math.min(rate, route.rate());
                                collectRelays(route.path(), relaysOnRoutes);
                                routedAny = true;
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
                        if (sk == null || !policyFor(store).canDeposit(key)) continue;
                        var local = store.matterStore();
                        if (local == null || !local.voidsOverflow(key)) continue;
                        voidDests.add(sk);
                    }
                    if (!voidDests.isEmpty()) {
                        var route = ControllerThroughput.bestRoute(origin, voidDests, keyRates, cachedForwardAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                            routedAny = true;
                        }
                    }
                }
                if (!routedAny) {
                    var allEligible = new HashSet<DimPos>();
                    for (var store : stores) {
                        if (!storeFilter.test(store)) continue;
                        DimPos sk = machineKey(store);
                        if (sk != null && policyFor(store).canDeposit(key)) allEligible.add(sk);
                    }
                    if (!allEligible.isEmpty()) {
                        var route = ControllerThroughput.bestRoute(origin, allEligible, keyRates, cachedForwardAdj, fallback);
                        if (route.reachable()) {
                            rate = Math.min(rate, route.rate());
                            collectRelays(route.path(), relaysOnRoutes);
                        }
                    }
                }
            }
        }
        if (rate == Integer.MAX_VALUE) {
            var anyDests = stores.stream().filter(storeFilter).map(MachineMatterNetwork::machineKey).filter(Objects::nonNull).collect(Collectors.toSet());
            if (allowStore != null && anyDests.isEmpty()) return TransferProgress.BLOCKED;
            var fwdRoute = ControllerThroughput.bestRoute(origin, anyDests, cachedNodeRates, cachedForwardAdj, fallback);
            var revRoute = ControllerThroughput.bestRoute(origin, anyDests, cachedNodeRates, cachedReverseAdj, fallback);
            if (fwdRoute.rate() >= revRoute.rate() && fwdRoute.reachable()) {
                rate = fwdRoute.rate();
                collectRelays(fwdRoute.path(), relaysOnRoutes);
            } else if (revRoute.reachable()) {
                rate = revRoute.rate();
                collectRelays(revRoute.path(), relaysOnRoutes);
            } else {
                rate = allowStore == null ? matterRate(machine) : fallback;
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

    /** Route and commit to the same store, updating both Drive and Tank atomically BEFORE any setChanged() neighbor callbacks. */
    long transferTankMatter(ChemicalTankBlockEntity tank, SubstanceKey key, long requested, boolean deposit,
                            java.util.function.LongConsumer applyTank) {
        if (requested <= 0L || !ready() || !(tank.getLevel() instanceof ServerLevel level)) return 0L;
        long tankRate = tank.networkRatePerTick();
        long maximum = Math.min(requested, tankRate);
        var candidates = new HashMap<DimPos, MachineBlockEntity>();
        var overflow = new HashMap<DimPos, MachineBlockEntity>();
        for (var store : stores) {
            if (!visible(tank.securityMode(), store.securityMode())) continue;
            DimPos pos = machineKey(store);
            var policy = policyFor(store);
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

        ensureRoutingGraph();
        long tick = level.getGameTime();
        var rates = cachedNodeRates;
        for (var node : associated) {
            if (!(node.entity instanceof MatterCableRelayBlockEntity relay)) continue;
            long left = relay.filterRule().allowsOrdinary(key) ? relay.remainingMatterBudget(tick) : 0L;
            if (left >= rates.getOrDefault(node.key, Integer.MAX_VALUE)) continue;
            if (rates == cachedNodeRates) rates = new HashMap<>(cachedNodeRates);
            rates.put(node.key, (int) left);
        }
        var route = ControllerThroughput.bestRoute(new DimPos(level.dimension(), tank.getBlockPos()),
                candidates.keySet(), rates, deposit ? cachedForwardAdj : cachedReverseAdj,
                (int) Math.min(Integer.MAX_VALUE, tankRate));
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
        for (var pos : route.path()) {
            var relay = cachedThrottlingRelays.get(pos);
            if (relay != null) relay.spendMatterBudget(tick, moved);
        }
        store.setChanged();
        tank.setChanged();
        return moved;
    }

    private void collectRelays(List<DimPos> path, Set<MatterCableRelayBlockEntity> target) {
        if (cachedThrottlingRelays == null || cachedThrottlingRelays.isEmpty()) return;
        for (var p : path) {
            var relay = cachedThrottlingRelays.get(p);
            if (relay != null) target.add(relay);
        }
    }

    List<MachineBlockEntity> checkpointStores() { return stores; }
    long reserveStock(MachineSnapshot.StockKey key) {
        return reserveStock(key, originMode, null);
    }

    long reserveStock(MachineSnapshot.StockKey key, SecurityMode audience, @Nullable Player viewer) {
        if ("solid".equals(key.phase()) && ReservedSubstances.PRIMAL_MATTER.toString().equals(key.id())) {
            // A drive holding only Primal Cells has no ordinary matter inventory.
            if (!primalStorageReadable()) return -1;
            if (viewer == null) return primalAmount(audience);
            long total = 0L;
            for (var node : endpoints) {
                if (node.entity instanceof MachineBlockEntity m && m.kind().isStorage() && visible(audience, m, viewer)) {
                    total = Math.addExact(total, m.drivePrimalAmount());
                }
            }
            return total;
        }
        if (!ready()) return -1;
        var inv = viewer == null ? inventory : telemetryInventory(audience, viewer);
        if (inv == null) return 0L;
        return inv.amount(SubstanceKey.of(key.id(), Phase.valueOf(key.phase().toUpperCase(Locale.ROOT))));
    }

    boolean primalStorageReadable() { return managementAvailable() && !"unknown_schema".equals(status); }

    long primalAmount() { return primalAmount(SecurityMode.PRIVATE); }

    long primalAmount(SecurityMode audience) { return primalAmount(audience, null); }

    long primalAmount(SecurityMode audience, @Nullable Player viewer) {
        long sum = 0;
        for (var drive : primalSources) {
            if (visible(audience, drive, viewer)) sum = Math.addExact(sum, drive.drivePrimalAmount());
        }
        return sum;
    }
    long primalAmount(java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        if (allowStore == null) return primalAmount();
        long sum = 0;
        for (var drive : primalSources) {
            if (allowStore.test(drive)) sum = Math.addExact(sum, drive.drivePrimalAmount());
        }
        return sum;
    }
    long primalCapacity() {
        return primalCapacity(SecurityMode.PRIVATE, null);
    }

    long primalCapacity(SecurityMode audience, @Nullable Player viewer) {
        long sum = 0;
        for (var drive : primalSources) {
            if (visible(audience, drive, viewer)) sum = Math.addExact(sum, drive.drivePrimalCapacity());
        }
        return sum;
    }
    long primalDepositCapacity() {
        return primalDepositCapacity(null);
    }
    long primalDepositCapacity(java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        long sum = 0;
        for (var drive : primalDestinations) {
            if (allowStore == null || allowStore.test(drive)) sum = Math.addExact(sum, drive.drivePrimalCapacity());
        }
        return sum;
    }
    long primalFreeSpace() {
        return primalFreeSpace(null);
    }
    long primalFreeSpace(java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        long sum = 0;
        for (var drive : primalDestinations) {
            if (allowStore == null || allowStore.test(drive)) sum = Math.addExact(sum, drive.drivePrimalFreeSpace());
        }
        return sum;
    }
    long creditPrimal(MachineBlockEntity origin, long amount, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        return creditPrimal(origin, amount, tx, null);
    }
    long creditPrimal(MachineBlockEntity origin, long amount, net.neoforged.neoforge.transfer.transaction.TransactionContext tx,
                      java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        if (amount <= 0 || !current(origin, true)) return 0;
        long remaining = amount;
        for (var drive : primalDestinations) {
            if (allowStore != null && !allowStore.test(drive)) continue;
            remaining -= drive.creditDrivePrimal(remaining, tx);
            if (remaining == 0) break;
        }
        return amount - remaining;
    }
    long debitPrimal(MachineBlockEntity origin, long amount, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        return debitPrimal(origin, amount, tx, null);
    }
    long debitPrimal(MachineBlockEntity origin, long amount, net.neoforged.neoforge.transfer.transaction.TransactionContext tx,
                     java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        if (amount <= 0 || !current(origin, true)) return 0;
        long remaining = amount;
        for (var drive : primalSources) {
            if (allowStore != null && !allowStore.test(drive)) continue;
            remaining -= drive.debitDrivePrimal(remaining, tx);
            if (remaining == 0) break;
        }
        return amount - remaining;
    }
    java.util.Optional<java.util.UUID> credit(MachineBlockEntity origin, java.util.UUID operation,
                                              dev.latrox.rematter.chemistry.SubstanceKey target, long amount,
                                              net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        if (!ready() || !current(origin, true)) return java.util.Optional.empty();
        for (var store : stores) {
            if (!policyFor(store).canDeposit(target)) continue;
            var result = store.creditConvertedMatter(operation, target, amount, tx);
            if (result.isPresent()) return result;
        }
        return java.util.Optional.empty();
    }

    /** One shortest-path tree over the already discovered loaded graph. No new chunks are queried. */
    void pulseActivity(ServerLevel level, BlockPos originPos, List<MatterNetworkInventory.MemberActivity> activity) {
        if (!ready() || !hasCables() || activity.isEmpty()) return;
        DimPos origin = new DimPos(level.dimension(), originPos);
        var touched = new IdentityHashMap<MatterInventory, MatterNetworkInventory.MemberActivity>();
        activity.forEach(move -> touched.put(move.inventory(), move));
        var destinations = new LinkedHashMap<DimPos, Integer>();
        var levelsByDim = new HashMap<ResourceKey<Level>, ServerLevel>();
        for (var node : nodes) {
            levelsByDim.putIfAbsent(node.level.dimension(), node.level);
            if (node.key.equals(origin)) continue;
            int directions = 0;
            for (var member : node.inventories) {
                var move = touched.get(member);
                if (move == null) continue;
                if (move.withdrew()) directions |= WITHDRAWAL;
                if (move.deposited()) directions |= DEPOSIT;
            }
            if (directions != 0) destinations.put(node.key, directions);
        }
        if (destinations.isEmpty()) return;

        var neighbors = new HashMap<DimPos, List<DimPos>>();
        for (var edge : edges) {
            neighbors.computeIfAbsent(edge.first, ignored -> new ArrayList<>()).add(edge.second);
            neighbors.computeIfAbsent(edge.second, ignored -> new ArrayList<>()).add(edge.first);
        }
        neighbors.values().forEach(list -> list.sort(Comparator.naturalOrder()));
        var previous = new HashMap<DimPos, DimPos>();
        previous.put(origin, origin);
        var pending = new ArrayDeque<DimPos>();
        pending.add(origin);
        while (!pending.isEmpty()) {
            var position = pending.removeFirst();
            for (var neighbor : neighbors.getOrDefault(position, List.of())) {
                if (previous.putIfAbsent(neighbor, position) == null) pending.addLast(neighbor);
            }
        }

        var emitted = new HashSet<List<DimPos>>();
        for (var destination : destinations.entrySet()) {
            if (!previous.containsKey(destination.getKey())) continue;
            var route = new ArrayList<DimPos>();
            for (var position = destination.getKey(); !position.equals(origin); position = previous.get(position)) {
                route.add(position);
            }
            if ((destination.getValue() & WITHDRAWAL) != 0) pulseRoute(levelsByDim, route, emitted);
            if ((destination.getValue() & DEPOSIT) != 0) {
                Collections.reverse(route);
                pulseRoute(levelsByDim, route, emitted);
            }
            if (emitted.size() >= MAX_ACTIVITY_SEGMENTS) return;
        }
    }

    private void pulseRoute(Map<ResourceKey<Level>, ServerLevel> levelsByDim, List<DimPos> route, Set<List<DimPos>> emitted) {
        var segment = new ArrayList<DimPos>();
        ResourceKey<Level> currentDim = null;
        for (int i = 0; i <= route.size() && emitted.size() < MAX_ACTIVITY_SEGMENTS; i++) {
            DimPos step = i < route.size() ? route.get(i) : null;
            boolean isCable = step != null && cablePositions.contains(step);
            if (isCable && (currentDim == null || currentDim.equals(step.dimension()))) {
                currentDim = step.dimension();
                if (segment.size() < MAX_ACTIVITY_SEGMENT_LENGTH) segment.add(step);
            } else {
                if (!segment.isEmpty() && currentDim != null) {
                    var key = List.copyOf(segment);
                    ServerLevel segLevel = levelsByDim.get(currentDim);
                    if (segLevel != null && emitted.add(key)) {
                        MatterCableActivity.pulse(segLevel, segment.stream().map(DimPos::pos).toList());
                    }
                    segment.clear();
                    currentDim = null;
                }
                if (isCable && emitted.size() < MAX_ACTIVITY_SEGMENTS) {
                    currentDim = step.dimension();
                    segment.add(step);
                }
            }
        }
    }

    /** Every machine this observation describes, so one discovery can serve all of them. */
    List<MachineBlockEntity> machines() { return machines; }
    List<MachineBlockEntity> workers() { return workers; }
    Set<BlockEntity> memberEntities() { return members; }

    /** Loaded Energy Cubes directly touching any cable or member of this network (respecting security and disconnected sides). */
    List<dev.latrox.rematter.energy.EnergyCubeBlockEntity> connectedEnergyCubes() {
        var found = Collections.newSetFromMap(new IdentityHashMap<dev.latrox.rematter.energy.EnergyCubeBlockEntity, Boolean>());
        for (Node node : nodes) {
            if (node.level == null) continue;
            int blocked = node.cable() ? CableOwners.blockedSides(node.level, node.position) : 0;
            for (Direction side : Direction.values()) {
                if ((blocked & (1 << side.get3DDataValue())) != 0) continue;
                BlockPos adj = node.position.relative(side);
                if (node.level.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4) == null) continue;
                if (node.level.getBlockEntity(adj) instanceof dev.latrox.rematter.energy.EnergyCubeBlockEntity cube
                        && !cube.isRemoved() && !cube.locked()
                        && cube.sideMode(side.getOpposite()) != dev.latrox.rematter.energy.EnergyCubeSideMode.DISABLED
                        && MachineAccess.canConnect(node.level, owner, originMode, cube.owner(), cube.securityMode())) {
                    found.add(cube);
                }
            }
        }
        return List.copyOf(found);
    }

    /** Loaded Spatial Anchors directly touching any cable or member of this network (respecting security and disconnected sides). */
    List<SpatialAnchorBlockEntity> connectedSpatialAnchors() {
        var found = Collections.newSetFromMap(new IdentityHashMap<SpatialAnchorBlockEntity, Boolean>());
        for (Node node : nodes) {
            if (node.level == null) continue;
            int blocked = node.cable() ? CableOwners.blockedSides(node.level, node.position) : 0;
            for (Direction side : Direction.values()) {
                if ((blocked & (1 << side.get3DDataValue())) != 0) continue;
                BlockPos adj = node.position.relative(side);
                if (node.level.getChunkSource().getChunkNow(adj.getX() >> 4, adj.getZ() >> 4) == null) continue;
                if (node.level.getBlockEntity(adj) instanceof SpatialAnchorBlockEntity anchor
                        && !anchor.isRemoved()
                        && MachineAccess.canConnect(node.level, owner, originMode, anchor.owner(), anchor.securityMode())) {
                    found.add(anchor);
                }
            }
        }
        return List.copyOf(found);
    }
    boolean hasWorker(MachineBlockEntity machine) { return members.contains(machine) && machine.kind().processes(); }
    List<MachineBlockEntity> manageableMachines() {
        if (!managementAvailable()) return List.of();
        return machines.stream().filter(machine -> machine.kind() != MachineKind.TERMINAL).toList();
    }
    boolean canManage(MachineBlockEntity device) {
        return managementAvailable() && device.kind() != MachineKind.TERMINAL && members.contains(device);
    }
    boolean managementAvailable() {
        return switch (status) {
            case "ready", "no_storage", "missing_cell", "unknown_schema" -> true;
            default -> false;
        };
    }
    List<MachineBlockEntity> interfaces() { return interfaces; }
    Object planningKey() { return List.of(owner == null ? UNOWNED_PLANNING_KEY : owner, status, endpoints); }
    /** Reference-free stable topology identity for long-lived caches; retains no level, block entity, or cell references. */
    String orchestratorKey() {
        var coords = new ArrayList<String>(endpoints.size());
        for (var node : endpoints) {
            if (node.key != null) {
                coords.add(node.key.dimension().identifier() + "@" + node.key.pos().asLong());
            } else if (node.position != null) {
                coords.add("@" + node.position.asLong());
            }
        }
        Collections.sort(coords);
        var sb = new StringBuilder(64 + coords.size() * 24);
        sb.append(owner == null ? UNOWNED_PLANNING_KEY : owner);
        for (String c : coords) {
            sb.append('|').append(c);
        }
        return sb.toString();
    }
    Set<?> planningMembers() { return inventory == null ? Set.of() : Set.copyOf(inventory.members()); }
    boolean hasManualWork(MachineBlockEntity except) {
        return workers.stream().anyMatch(machine -> machine != except && machine.hasManualWork());
    }
    MachineSnapshot.NetworkView view() {
        return view(originMode, null);
    }

    MachineSnapshot.NetworkView view(SecurityMode audience, @Nullable Player viewer) {
        int clampedNodes = Math.min(MAX_NODES, nodes.size());
        int visibleStorage;
        int visibleCells;
        long used;
        long cap;
        int types;
        if (machines.stream().filter(m -> m.kind().isStorage()).allMatch(m -> visible(audience, m, viewer))) {
            visibleStorage = Math.min(storageCount, Math.min(MachineSnapshot.NetworkView.MAX_STORAGES, clampedNodes));
            visibleCells = Math.min(cellCount, visibleStorage * MachineCellAccess.DRIVE_BAYS);
            used = ready() ? inventory.total() : 0L;
            cap = ready() ? inventory.capacity() : 0L;
            types = ready() ? inventory.typeCount() : 0;
        } else {
            var visibleInv = telemetryInventory(audience, viewer);
            visibleStorage = 0;
            for (var machine : machines) {
                if (machine.kind().isStorage() && visible(audience, machine, viewer)) visibleStorage++;
            }
            visibleStorage = Math.min(visibleStorage, Math.min(MachineSnapshot.NetworkView.MAX_STORAGES, clampedNodes));
            visibleCells = 0;
            for (var store : stores) {
                if (visible(audience, store, viewer)) visibleCells += store.networkCellCount();
            }
            visibleCells = Math.min(visibleCells, visibleStorage * MachineCellAccess.DRIVE_BAYS);
            used = ready() && visibleInv != null ? visibleInv.total() : 0L;
            cap = ready() && visibleInv != null ? visibleInv.capacity() : 0L;
            types = ready() && visibleInv != null ? visibleInv.typeCount() : 0;
        }
        String effectiveStatus = status;
        if (effectiveStatus.equals("ready") && (visibleStorage == 0 || cap == 0L)) {
            effectiveStatus = visibleStorage == 0 ? "no_storage" : "missing_cell";
            used = 0L;
            cap = 0L;
            types = 0;
        }
        return new MachineSnapshot.NetworkView(effectiveStatus, clampedNodes, visibleStorage, visibleCells, used, cap, types);
    }

    boolean sameTopology(MachineMatterNetwork other) {
        return other != null && Objects.equals(owner, other.owner) && status.equals(other.status)
                && endpoints.equals(other.endpoints)
                && Objects.equals(inventory == null ? null : inventory.voidSignature(),
                        other.inventory == null ? null : other.inventory.voidSignature());
    }

    boolean current(MachineBlockEntity origin, boolean deep) {
        if (!sharesPerspective(origin) || !origin.networkLive() || !Objects.equals(owner, origin.networkOwner())
                || originMode != origin.securityMode()
                || !(origin.getLevel() instanceof ServerLevel level)) return false;
        return checkLoadedNodes(level, deep);
    }

    boolean current(WirelessAccessPointBlockEntity origin, boolean deep) {
        if (!sharesPerspective(origin) || !origin.networkLive() || !Objects.equals(owner, origin.owner())
                || originMode != origin.securityMode()
                || !(origin.getLevel() instanceof ServerLevel level)) return false;
        return checkLoadedNodes(level, deep);
    }

    boolean current(MatterLevelEmitterBlockEntity origin, boolean deep) {
        if (!sharesPerspective(origin) || !origin.networkLive() || !Objects.equals(owner, origin.owner())
                || originMode != origin.securityMode()
                || !(origin.getLevel() instanceof ServerLevel level)) return false;
        return checkLoadedNodes(level, deep);
    }

    boolean current(MatterMonitorBlockEntity origin, boolean deep) {
        if (!sharesPerspective(origin) || !origin.networkLive() || !Objects.equals(owner, origin.owner())
                || originMode != origin.securityMode()
                || !(origin.getLevel() instanceof ServerLevel level)) return false;
        return checkLoadedNodes(level, deep);
    }

    boolean current(ChemicalTankBlockEntity origin, boolean deep) {
        if (!sharesPerspective(origin) || !origin.networkLive() || !Objects.equals(owner, origin.owner())
                || originMode != origin.securityMode()
                || !(origin.getLevel() instanceof ServerLevel level)) return false;
        return checkLoadedNodes(level, deep);
    }

    private boolean checkLoadedNodes(ServerLevel originLevel, boolean deep) {
        if (trustEpoch != ChunkRevisions.trustEpoch()) return false;
        long tick = originLevel.getGameTime(), epoch = ChunkRevisions.epoch();
        if (checkedTick != tick || checkedEpoch != epoch) {
            for (int i = 0, n = chunks.size(); i < n; i++) {
                if (!chunks.get(i).matches()) return false;
            }
            for (int i = 0, n = associated.size(); i < n; i++) {
                if (!associated.get(i).matches(owner, originMode)) return false;
            }
            checkedTick = tick; checkedEpoch = epoch;
        }
        if (deep && rereadTick != tick) {
            var byKey = new HashMap<DimPos, Node>(nodes.size() * 2);
            for (int i = 0, n = nodes.size(); i < n; i++) {
                Node node = nodes.get(i);
                if (!node.matches(owner, originMode)) return false;
                if (node.key != null) byKey.put(node.key, node);
            }
            for (Edge edge : edges) {
                Node a = byKey.get(edge.first);
                Node b = byKey.get(edge.second);
                if (a != null && b != null && !Scan.canLinkNeighbors(a, b)) return false;
            }
            rereadTick = tick;
        }
        return true;
    }

    static MachineMatterNetwork discover(MachineBlockEntity origin) {
        if (!origin.networkLive() || !(origin.getLevel() instanceof ServerLevel level))
            return new MachineMatterNetwork(origin.networkOwner(), origin.securityMode(), List.of(), Set.of(), List.of(),
                    "network_invalid", 0, List.of(), null);
        return runScan(level, origin.networkOwner(), origin.securityMode(), origin.getBlockPos());
    }

    static MachineMatterNetwork discover(WirelessAccessPointBlockEntity origin) {
        if (!origin.networkLive() || !(origin.getLevel() instanceof ServerLevel level))
            return new MachineMatterNetwork(origin.owner(), origin.securityMode(), List.of(), Set.of(), List.of(),
                    "network_invalid", 0, List.of(), null);
        return runScan(level, origin.owner(), origin.securityMode(), origin.getBlockPos());
    }

    static MachineMatterNetwork discover(MatterLevelEmitterBlockEntity origin) {
        if (!origin.networkLive() || !(origin.getLevel() instanceof ServerLevel level))
            return new MachineMatterNetwork(origin.owner(), origin.securityMode(), List.of(), Set.of(), List.of(),
                    "network_invalid", 0, List.of(), null);
        return runScan(level, origin.owner(), origin.securityMode(), origin.getBlockPos());
    }

    static MachineMatterNetwork discover(MatterMonitorBlockEntity origin) {
        if (!origin.networkLive() || !(origin.getLevel() instanceof ServerLevel level))
            return new MachineMatterNetwork(origin.owner(), origin.securityMode(), List.of(), Set.of(), List.of(),
                    "network_invalid", 0, List.of(), null);
        return runScan(level, origin.owner(), origin.securityMode(), origin.getBlockPos());
    }

    static MachineMatterNetwork discover(ChemicalTankBlockEntity origin) {
        if (!origin.networkLive() || !(origin.getLevel() instanceof ServerLevel level))
            return new MachineMatterNetwork(origin.owner(), origin.securityMode(), List.of(), Set.of(), List.of(),
                    "network_invalid", 0, List.of(), null);
        return runScan(level, origin.owner(), origin.securityMode(), origin.getBlockPos());
    }

    private static MachineMatterNetwork runScan(ServerLevel level, UUID owner, SecurityMode originMode, BlockPos originPos) {
        var network = new Scan(level.getServer(), owner, originMode).run(new DimPos(level.dimension(), originPos));
        network.checkedTick = network.rereadTick = level.getGameTime();
        network.checkedEpoch = ChunkRevisions.epoch();
        network.shareWithEndpoints();
        return network;
    }

    static int nextStage(int stage, int nodes, boolean truncated, int weakestCable) {
        if (truncated) return TOO_LARGE;
        if (weakestCable < 0) return nodes <= MatterCableBlock.Tier.BASIC.networkLimit() ? FITS : TOO_LARGE;
        if (nodes <= MatterCableBlock.Tier.values()[weakestCable].networkLimit()) return FITS;
        return weakestCable + 1;
    }

    static <N> Set<N> routed(Map<N, N> parents, List<N> devices) {
        var result = new HashSet<N>();
        for (var device : devices) {
            N position = device;
            while (position != null && result.add(position)) position = parents.get(position);
        }
        return result;
    }

    record Edge(DimPos first, DimPos second) {
        static Edge of(DimPos a, DimPos b) { return a.compareTo(b) <= 0 ? new Edge(a, b) : new Edge(b, a); }
    }

    record Node(ServerLevel level, @Nullable DimPos key, BlockPos position, Object block, int cableTier, @Nullable BlockEntity entity,
                @Nullable MachineBlockEntity controller, @Nullable Direction outward,
                String structure, String localStatus, List<MatterInventory> inventories,
                dev.latrox.rematter.chemistry.VoidPolicy voidPolicy,
                long expectedRevision, @Nullable DimPos expectedPeer) {
        Node { inventories = List.copyOf(inventories); Objects.requireNonNull(voidPolicy, "voidPolicy"); }
        Node(BlockPos position, Object block, int cableTier, @Nullable BlockEntity entity,
             @Nullable MachineBlockEntity controller, @Nullable Direction outward,
             String structure, String localStatus, List<MatterInventory> inventories) {
            this(null, null, position, block, cableTier, entity,
                    controller, outward, structure, localStatus, inventories,
                    dev.latrox.rematter.chemistry.VoidPolicy.NONE, 0L, null);
        }
        boolean cable() { return cableTier >= 0; }

        boolean matches(UUID owner, SecurityMode originMode) {
            if (level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4) == null
                    || level.getBlockState(position).getBlock() != block || level.getBlockEntity(position) != entity) return false;
            if (cable() && !MachineAccess.canLinkCable(level, owner, originMode, CableOwners.owner(level, position), CableOwners.mode(level, position))) return false;
            if (entity instanceof MachineBlockEntity machine) {
                if (!machine.networkLive() || !MachineAccess.canConnect(level, owner, originMode, machine.networkOwner(), machine.securityMode())) return false;
                if (machine.kind().isStorage() && (!localStatus.equals(machine.networkStorageStatus())
                        || !inventories.equals(machine.localMatterMembers())
                        || !voidPolicy.equals(machine.localVoidPolicy()))) return false;
                if (IndustrialStructure.isIndustrial(machine.kind())) {
                    var formation = IndustrialStructure.inspect(machine);
                    return formation.formed() && structure.equals(formation.layoutFingerprint());
                }
            } else if (entity instanceof WirelessAccessPointBlockEntity ap) {
                return ap.networkLive() && MachineAccess.canConnect(level, owner, originMode, ap.owner(), ap.securityMode());
            } else if (entity instanceof MatterLevelEmitterBlockEntity emitter) {
                return emitter.networkLive() && MachineAccess.canConnect(level, owner, originMode, emitter.owner(), emitter.securityMode());
            } else if (entity instanceof MatterMonitorBlockEntity monitor) {
                return monitor.networkLive() && MachineAccess.canConnect(level, owner, originMode, monitor.owner(), monitor.securityMode());
            } else if (entity instanceof ChemicalTankBlockEntity tank) {
                return tank.networkLive() && MachineAccess.canConnect(level, owner, originMode, tank.owner(), tank.securityMode());
            } else if (entity instanceof MatterCableRelayBlockEntity relay) {
                return !relay.isRemoved() && relay.allowsMatter()
                        && MachineAccess.canLinkCable(level, owner, originMode, relay.owner(), relay.securityMode())
                        && expectedRevision == relay.stateRevision();
            } else if (entity instanceof EntangledLinkBlockEntity link) {
                return !link.isRemoved() && expectedRevision == link.stateRevision()
                        && MachineAccess.canLinkCable(level, owner, originMode, link.owner(), link.securityMode())
                        && Objects.equals(expectedPeer == null ? null : expectedPeer.pos(),
                                EntangledLinks.peer(level, position, owner, originMode).orElse(null));
            } else if (entity instanceof DimensionalEntangledLinkBlockEntity dlink) {
                return !dlink.isRemoved()
                        && dlink.stateRevision() == expectedRevision
                        && MachineAccess.canLinkCable(level, owner, originMode, dlink.owner(), dlink.securityMode())
                        && Objects.equals(expectedPeer, EntangledLinks.dimensionalPeer(level, position, owner, originMode).orElse(null));
            } else if (entity instanceof MachinePortBlockEntity port) {
                return !port.isRemoved() && port.acceptsMatter() && port.controller(null) == controller && port.outward() == outward
                        && controller != null && MachineAccess.canConnect(level, owner, originMode, controller.networkOwner(), controller.securityMode());
            }
            return true;
        }
    }

    private record ChunkKey(ResourceKey<Level> dimension, long packed) {}

    private static final class Scan {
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

        Scan(MinecraftServer server, UUID owner, SecurityMode originMode) {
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
                int next = nextStage(stage, connected.size(), truncated, weakest);
                if (next == FITS) return result(unloaded ? "network_unloaded" : "ready");
                stage = next;
            }
            return result("network_too_large");
        }

        private void explore(Node root, int stage) {
            reached.clear(); parents.clear(); connected.clear(); edges.clear(); unloaded = false; truncated = false;
            ArrayDeque<Node> pending = new ArrayDeque<>();
            reached.put(root.key, root);
            pending.add(root);
            while (!pending.isEmpty() && !truncated) {
                Node node = pending.removeFirst();
                for (DimPos position : neighbors(node)) {
                    Node next = read(position);
                    if (unloadedPositions.contains(position)) unloaded = true;
                    if (next == null || next.cable() && next.cableTier < stage
                            || !acceptsFrom(next, node) || !acceptsFrom(node, next)
                            || !canLinkNeighbors(node, next)) continue;
                    edges.add(Edge.of(node.key, next.key));
                    if (reached.containsKey(position)) continue;
                    if (reached.size() == SCAN_BUDGET) { truncated = true; break; }
                    reached.put(position, next);
                    parents.put(position, node.key);
                    pending.addLast(next);
                }
            }
            var devices = reached.values().stream().filter(node -> !node.cable()).map(Node::key).toList();
            for (var position : routed(parents, devices)) connected.put(position, reached.get(position));
            edges.removeIf(edge -> !connected.containsKey(edge.first) || !connected.containsKey(edge.second));
        }

        private MachineMatterNetwork result(String diagnostic) {
            List<Node> nodes = connected.values().stream().sorted(Comparator.comparing(Node::key)).toList();
            List<Node> storageNodes = nodes.stream().filter(node -> node.entity instanceof MachineBlockEntity machine && machine.kind().isStorage()).toList();
            List<MachineBlockEntity> stores = storageNodes.stream()
                    .filter(node -> !node.inventories.isEmpty() || node.voidPolicy.present())
                    .map(node -> (MachineBlockEntity) node.entity).toList();
            if (storageNodes.size() > MAX_STORAGES) diagnostic = "network_too_large";
            if (diagnostic.equals("ready") && storageNodes.stream().anyMatch(node -> node.localStatus.equals("unknown_schema"))) diagnostic = "unknown_schema";
            if (diagnostic.equals("ready") && stores.isEmpty()) diagnostic = storageNodes.isEmpty() ? "no_storage" : "missing_cell";
            if (diagnostic.equals("ready") && !chunks.values().stream().allMatch(ChunkStamp::matches)) diagnostic = "network_invalid";

            var constrainedRelays = new HashSet<DimPos>();
            var constrainedRelayNodes = new ArrayList<Node>();
            for (var node : nodes) {
                if (node.entity instanceof MatterCableRelayBlockEntity relay && relay.hasRoutingConstraint()) {
                    constrainedRelays.add(node.key);
                    constrainedRelayNodes.add(node);
                }
            }

            Set<BlockEntity> perspectiveMembers = null;
            Map<MachineBlockEntity, RelayMemberPolicy> storePolicies = Map.of();
            if (!constrainedRelays.isEmpty() && originPos != null) {
                var fullAdj = new HashMap<DimPos, List<DimPos>>();
                for (var edge : edges) {
                    fullAdj.computeIfAbsent(edge.first, k -> new ArrayList<>()).add(edge.second);
                    fullAdj.computeIfAbsent(edge.second, k -> new ArrayList<>()).add(edge.first);
                }
                var zoneOf = new HashMap<DimPos, Integer>();
                int[] nextZone = {0};
                for (var node : nodes) {
                    if (constrainedRelays.contains(node.key) || zoneOf.containsKey(node.key)) continue;
                    int zId = nextZone[0]++;
                    var q = new ArrayDeque<DimPos>();
                    zoneOf.put(node.key, zId);
                    q.add(node.key);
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
                    var relay = (MatterCableRelayBlockEntity) rNode.entity;
                    var dim = rNode.level.dimension();
                    var inPos = new DimPos(dim, rNode.position.relative(relay.inputSide()));
                    var outPos = new DimPos(dim, rNode.position.relative(relay.outputSide()));
                    if (!edges.contains(Edge.of(rNode.key, inPos)) || !edges.contains(Edge.of(rNode.key, outPos))) continue;
                    int inV = constrainedRelays.contains(inPos)
                            ? relayJunctions.computeIfAbsent(Edge.of(rNode.key, inPos), k -> nextZone[0]++)
                            : zoneOf.getOrDefault(inPos, -1);
                    int outV = constrainedRelays.contains(outPos)
                            ? relayJunctions.computeIfAbsent(Edge.of(rNode.key, outPos), k -> nextZone[0]++)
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
                        if (node.entity != null && originZone.equals(zoneOf.get(node.key))) {
                            sameZone.add(node.entity);
                        }
                    }
                    perspectiveMembers = sameZone;
                    var policies = new IdentityHashMap<MachineBlockEntity, RelayMemberPolicy>();
                    for (var sNode : storageNodes) {
                        var store = (MachineBlockEntity) sNode.entity;
                        Integer sZone = zoneOf.get(sNode.key);
                        if (sZone == null || sZone.equals(originZone)) {
                            policies.put(store, RelayMemberPolicy.UNRESTRICTED);
                        } else {
                            policies.put(store, RelayMemberPolicy.of(zoneGraph, originZone, sZone));
                        }
                    }
                    storePolicies = policies;
                }
            }

            MatterNetworkInventory inventory = null;
            if (diagnostic.equals("ready")) {
                try {
                    inventory = buildInventory(storageNodes, storePolicies);
                } catch (IllegalArgumentException | ArithmeticException invalid) { diagnostic = "network_invalid"; }
            }
            List<MachineBlockEntity> exposedStores = stores.size() <= MAX_STORAGES ? stores : List.of();
            return new MachineMatterNetwork(owner, originMode, nodes, edges, new ArrayList<>(chunks.values()), diagnostic,
                    Math.min(MAX_STORAGES, storageNodes.size()), exposedStores, inventory, perspectiveMembers, storePolicies);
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
            ResourceKey<Level> dim = node.level.dimension();
            if (node.entity instanceof EntangledLinkBlockEntity link) {
                var result = new ArrayList<DimPos>(5);
                for (Direction d : Direction.values()) {
                    if (link.allowsMatter(d)) result.add(new DimPos(dim, node.position.relative(d)));
                }
                if (node.expectedPeer != null) result.add(node.expectedPeer);
                return result;
            }
            if (node.entity instanceof DimensionalEntangledLinkBlockEntity dlink) {
                var result = new ArrayList<DimPos>(5);
                for (Direction d : Direction.values()) {
                    if (dlink.allowsMatter(d)) result.add(new DimPos(dim, node.position.relative(d)));
                }
                if (node.expectedPeer != null) result.add(node.expectedPeer);
                return result;
            }
            if (node.entity instanceof MachinePortBlockEntity) {
                return List.of(new DimPos(dim, node.controller.getBlockPos()), new DimPos(dim, node.position.relative(node.outward)));
            }
            if (node.entity instanceof WirelessAccessPointBlockEntity ap) {
                return ap.connectionSides().stream().map(side -> new DimPos(dim, node.position.relative(side))).toList();
            }
            if (node.entity instanceof MatterLevelEmitterBlockEntity emitter) {
                return emitter.connectionSides().stream().map(side -> new DimPos(dim, node.position.relative(side))).toList();
            }
            if (node.entity instanceof MatterMonitorBlockEntity monitor) {
                return monitor.connectionSides().stream().map(side -> new DimPos(dim, node.position.relative(side))).toList();
            }
            if (node.entity instanceof ChemicalTankBlockEntity tank) {
                return tank.connectionSides().stream().map(side -> new DimPos(dim, node.position.relative(side))).toList();
            }
            if (node.entity instanceof MatterCableRelayBlockEntity valve) {
                return valve.connectionSides().stream().map(side -> new DimPos(dim, node.position.relative(side))).toList();
            }
            if (node.entity instanceof MachineBlockEntity machine) {
                if (IndustrialStructure.isIndustrial(machine.kind()))
                    return IndustrialStructure.inspect(machine).ports().stream().map(p -> new DimPos(dim, p.position())).toList();
                var result = new ArrayList<DimPos>();
                for (Direction side : Direction.values()) {
                    if (machine.acceptsMatter(side)) result.add(new DimPos(dim, node.position.relative(side)));
                }
                return result;
            }
            var result = new ArrayList<DimPos>(6);
            int blocked = node.cable() ? CableOwners.blockedSides(node.level, node.position) : 0;
            for (Direction d : Direction.values()) {
                if ((blocked & (1 << d.get3DDataValue())) == 0) result.add(new DimPos(dim, node.position.relative(d)));
            }
            return result;
        }

        private boolean acceptsFrom(Node target, Node source) {
            if (target.entity instanceof DimensionalEntangledLinkBlockEntity dlink) {
                if (target.level == source.level && target.position.distManhattan(source.position) == 1) {
                    for (Direction d : Direction.values()) {
                        if (target.position.relative(d).equals(source.position)) {
                            return dlink.allowsMatter(d);
                        }
                    }
                    return false;
                }
                return target.expectedPeer != null && target.expectedPeer.equals(source.key);
            }
            if (target.level != source.level) return false;
            if (target.entity instanceof EntangledLinkBlockEntity link) {
                if (target.position.distManhattan(source.position) == 1) {
                    for (Direction d : Direction.values()) {
                        if (target.position.relative(d).equals(source.position)) {
                            return link.allowsMatter(d);
                        }
                    }
                    return false;
                }
                return source.key.equals(target.expectedPeer);
            }
            if (target.entity instanceof MachinePortBlockEntity)
                return source.position.equals(target.controller.getBlockPos()) || source.position.equals(target.position.relative(target.outward));
            if (target.entity instanceof WirelessAccessPointBlockEntity ap) {
                for (Direction side : ap.connectionSides()) if (target.position.relative(side).equals(source.position)) return true;
                return false;
            }
            if (target.entity instanceof MatterLevelEmitterBlockEntity emitter) {
                for (Direction side : emitter.connectionSides()) if (target.position.relative(side).equals(source.position)) return true;
                return false;
            }
            if (target.entity instanceof MatterMonitorBlockEntity monitor) {
                for (Direction side : monitor.connectionSides()) if (target.position.relative(side).equals(source.position)) return true;
                return false;
            }
            if (target.entity instanceof ChemicalTankBlockEntity tank) {
                for (Direction side : tank.connectionSides()) if (target.position.relative(side).equals(source.position)) return true;
                return false;
            }
            if (target.entity instanceof MatterCableRelayBlockEntity valve) {
                for (Direction side : valve.connectionSides()) if (target.position.relative(side).equals(source.position)) return true;
                return false;
            }
            if (target.entity instanceof MachineBlockEntity machine) {
                if (IndustrialStructure.isIndustrial(machine.kind()))
                    return source.entity instanceof MachinePortBlockEntity && source.controller == machine;
                for (Direction side : Direction.values()) if (target.position.relative(side).equals(source.position))
                    return machine.acceptsMatter(side);
                return false;
            }
            if (target.cable() && target.level == source.level && target.position.distManhattan(source.position) == 1) {
                int blocked = CableOwners.blockedSides(target.level, target.position);
                if (blocked != 0) {
                    for (Direction d : Direction.values()) {
                        if (target.position.relative(d).equals(source.position)) {
                            return (blocked & (1 << d.get3DDataValue())) == 0;
                        }
                    }
                }
            }
            return true;
        }

        private static boolean isCableLike(Node node) {
            return node.cable()
                    || node.entity instanceof MatterCableRelayBlockEntity
                    || node.entity instanceof EntangledLinkBlockEntity
                    || node.entity instanceof DimensionalEntangledLinkBlockEntity;
        }

        private static @Nullable UUID nodeOwner(Node node) {
            if (node.cable()) return CableOwners.owner(node.level, node.position);
            if (node.entity instanceof MachineBlockEntity m) return m.networkOwner();
            if (node.entity instanceof MachinePortBlockEntity) return node.controller != null ? node.controller.networkOwner() : null;
            if (node.entity instanceof WirelessAccessPointBlockEntity ap) return ap.owner();
            if (node.entity instanceof MatterLevelEmitterBlockEntity em) return em.owner();
            if (node.entity instanceof MatterMonitorBlockEntity mon) return mon.owner();
            if (node.entity instanceof ChemicalTankBlockEntity tank) return tank.owner();
            if (node.entity instanceof MatterCableRelayBlockEntity relay) return relay.owner();
            if (node.entity instanceof EntangledLinkBlockEntity link) return link.owner();
            if (node.entity instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.owner();
            return null;
        }

        private static SecurityMode nodeSecurityMode(Node node) {
            if (node.cable()) return CableOwners.mode(node.level, node.position);
            if (node.entity instanceof MachineBlockEntity m) return m.securityMode();
            if (node.entity instanceof MachinePortBlockEntity) return node.controller != null ? node.controller.securityMode() : SecurityMode.PUBLIC;
            if (node.entity instanceof WirelessAccessPointBlockEntity ap) return ap.securityMode();
            if (node.entity instanceof MatterLevelEmitterBlockEntity em) return em.securityMode();
            if (node.entity instanceof MatterMonitorBlockEntity mon) return mon.securityMode();
            if (node.entity instanceof ChemicalTankBlockEntity tank) return tank.securityMode();
            if (node.entity instanceof MatterCableRelayBlockEntity relay) return relay.securityMode();
            if (node.entity instanceof EntangledLinkBlockEntity link) return link.securityMode();
            if (node.entity instanceof DimensionalEntangledLinkBlockEntity dlink) return dlink.securityMode();
            return SecurityMode.PUBLIC;
        }

        /** Enforces pairwise cable/device edge ACL matching MatterCableBlock.connects so a public cable never bridges into a foreign private device. */
        private static boolean canLinkNeighbors(Node a, Node b) {
            // Internal industrial controller <-> its own formed port edge always shares the same controller ACL.
            if (a.entity instanceof MachinePortBlockEntity && a.controller == b.entity
                    || b.entity instanceof MachinePortBlockEntity && b.controller == a.entity) {
                return true;
            }
            boolean aCable = isCableLike(a);
            boolean bCable = isCableLike(b);
            UUID aOwner = nodeOwner(a);
            SecurityMode aMode = nodeSecurityMode(a);
            UUID bOwner = nodeOwner(b);
            SecurityMode bMode = nodeSecurityMode(b);
            if (aCable && bCable) {
                return MachineAccess.canLinkCable(a.level, aOwner, aMode, bOwner, bMode);
            }
            if (aCable) {
                return MachineAccess.canConnectCableToDevice(a.level, aOwner, aMode, bOwner, bMode);
            }
            if (bCable) {
                return MachineAccess.canConnectCableToDevice(b.level, bOwner, bMode, aOwner, aMode);
            }
            return MachineAccess.canConnect(a.level, aOwner, aMode, bOwner, bMode);
        }
    }
}
