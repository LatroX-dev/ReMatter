package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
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
    private final MatterRoutingGraph routes;
    private final List<MachineBlockEntity> stores;
    private final List<MachineBlockEntity> primalSources;
    private final List<MachineBlockEntity> primalDestinations;
    private final Map<MatterInventory, MachineBlockEntity> cellHosts = new IdentityHashMap<>();
    private final @Nullable MatterNetworkInventory inventory;
    private final @Nullable Set<BlockEntity> perspectiveMembers;
    private final Map<MachineBlockEntity, MatterRelayPolicy> storePolicies;
    private final long trustEpoch = ChunkRevisions.trustEpoch();
    private long checkedTick = Long.MIN_VALUE, checkedEpoch, rereadTick = Long.MIN_VALUE;

    record ChunkStamp(ServerLevel level, ChunkRevisions.Stamp stamp) {
        boolean matches() { return stamp.matches(level); }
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
                         Map<MachineBlockEntity, MatterRelayPolicy> storePolicies) {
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
        this.stores = List.copyOf(stores);
        for (var node : endpoints) {
            if (node.entity instanceof MachineBlockEntity machine) {
                for (var cell : node.inventories) cellHosts.put(cell, machine);
            }
        }
        this.inventory = inventory;
        this.perspectiveMembers = perspectiveMembers;
        this.storePolicies = storePolicies;
        routes = new MatterRoutingGraph(this.nodes, this.edges, associated, this.stores, storePolicies);
        // Primal-only Drives also participate, even when they have no ordinary inventory in stores.
        var drives = machines.stream().filter(machine -> machine.kind() == MachineKind.DRIVE).toList();
        primalSources = drives.stream().filter(drive -> routes.policyFor(drive).canWithdrawPrimal()).toList();
        primalDestinations = drives.stream().filter(drive -> routes.policyFor(drive).canDepositPrimal()).toList();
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

    List<MachineBlockEntity> depositStores(SubstanceKey target) {
        if (storePolicies.isEmpty()) return stores;
        return stores.stream().filter(s -> routes.policyFor(s).canDeposit(target)).toList();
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
        var view = MatterRelayPolicy.buildInventory(allowed, storePolicies);
        if (cacheable) filteredInventory = view;
        return view;
    }

    record CanisterTransferResult(int accepted, int stored, int voided) {
        static final CanisterTransferResult NONE = new CanisterTransferResult(0, 0, 0);
    }

    /** Routes and commits a canister fill/drain from a wired or wireless terminal, filtering Drives by viewer ACL and enforcing relay budgets. */
    CanisterTransferResult transferCanisterMatter(@Nullable Player viewer, SecurityMode anchorMode, @Nullable MachineBlockEntity pulseOrigin,
                                                  @Nullable DimPos originKey, SubstanceKey key, int requested, boolean deposit,
                                                  java.util.function.@Nullable IntConsumer beforeNotify) {
        return MatterStorageTransfers.canister(this, routes, viewer, anchorMode, pulseOrigin,
                originKey, key, requested, deposit, beforeNotify, null);
    }

    /** Transactional counterpart of {@link #transferCanisterMatter} for atomic item/chemical hand transfers on non-storage machines. */
    CanisterTransferResult transferCanisterMatterTransactional(
            @Nullable Player viewer, SecurityMode anchorMode, MachineBlockEntity origin,
            SubstanceKey key, int requested, boolean deposit,
            net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        // A missing transaction must never select the immediate terminal path.
        Objects.requireNonNull(tx, "tx");
        Objects.requireNonNull(origin, "origin");
        return MatterStorageTransfers.canister(this, routes, viewer, anchorMode, origin,
                null, key, requested, deposit, null, tx);
    }

    /** Routes automation-interface (AE2/RS) direct matter transfers with full relay filter and per-tick budget enforcement. */
    long transferHostMatter(MachineBlockEntity host, SubstanceKey key, long requested, boolean deposit, boolean simulate) {
        return MatterStorageTransfers.host(this, routes, host, key, requested, deposit, simulate);
    }

    /** Route and commit to the same store, updating both Drive and Tank atomically BEFORE any setChanged() neighbor callbacks. */
    long transferTankMatter(ChemicalTankBlockEntity tank, SubstanceKey key, long requested, boolean deposit,
                            java.util.function.LongConsumer applyTank) {
        return MatterStorageTransfers.tank(this, routes, tank, key, requested, deposit, applyTank);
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

    MatterCableBlock.Tier throughputTier(MachineBlockEntity machine) {
        return throughputTier(machine, null);
    }

    MatterCableBlock.Tier throughputTier(MachineBlockEntity machine,
                                         java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        return routes.throughputTier(machine, allowStore);
    }

    int matterRate(MachineBlockEntity machine) {
        return routes.matterRate(machine);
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
                            Map<SubstanceKey, Long> inputs,
                            Map<SubstanceKey, Long> outputs) {
        return advanceTransferPlanned(machine, work, signature, units, gameTick, inputs, outputs, 1, null).complete();
    }

    TransferProgress advanceTransferPlanned(MachineBlockEntity machine, ControllerThroughput work, String signature,
                                            long perLaneUnits, long gameTick,
                                            Map<SubstanceKey, Long> singleInputs,
                                            Map<SubstanceKey, Long> singleOutputs,
                                            int lanes,
                                            java.util.function.@Nullable Predicate<MachineBlockEntity> allowStore) {
        if (!ready()) return TransferProgress.BLOCKED;
        int requestedLanes = Math.max(1, lanes);
        String scopedSignature = signature + "|u:" + perLaneUnits;
        boolean hasMatter = !singleInputs.isEmpty() || !singleOutputs.isEmpty();
        var planningInv = allowStore == null ? inventory : telemetryInventory(allowStore);
        // Fast path when no relays exist: still filter destinations by allowStore and clamp multi-lane prefix.
        if (!routes.constrained()) {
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
        DimPos origin = MatterRoutingGraph.machineKey(machine);
        if (origin == null) {
            long total = Math.multiplyExact(perLaneUnits, requestedLanes);
            return new TransferProgress(work.advance(scopedSignature, total, gameTick, MatterCableBlock.Tier.BASIC.matterRate()), requestedLanes);
        }
        var transferPlan = hasMatter && planningInv != null
                ? planningInv.planTransferKeys(singleInputs, singleOutputs, requestedLanes) : null;
        if (hasMatter && planningInv != null && transferPlan == null) {
            return TransferProgress.BLOCKED;
        }
        int effectiveLanes = transferPlan != null ? Math.min(requestedLanes, transferPlan.plannedLanes()) : requestedLanes;
        long effectiveUnits = Math.multiplyExact(perLaneUnits, effectiveLanes);
        var budget = new MatterTransferBudget(routes, origin, stores, endpoints, cellHosts, allowStore, gameTick);
        for (var entry : singleInputs.entrySet()) {
            budget.withdrawal(entry.getKey(), entry.getValue(), requestedLanes, transferPlan);
        }
        for (var entry : singleOutputs.entrySet()) {
            budget.deposit(entry.getKey(), entry.getValue(), requestedLanes, transferPlan);
        }
        return budget.advance(machine, work, scopedSignature, effectiveUnits, effectiveLanes);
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
                                              SubstanceKey target, long amount,
                                              net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
        if (!ready() || !current(origin, true)) return java.util.Optional.empty();
        for (var store : stores) {
            if (!routes.policyFor(store).canDeposit(target)) continue;
            var result = store.creditConvertedMatter(operation, target, amount, tx);
            if (result.isPresent()) return result;
        }
        return java.util.Optional.empty();
    }

    /** One shortest-path tree over the already discovered loaded graph. No new chunks are queried. */
    void pulseActivity(ServerLevel level, BlockPos originPos, List<MatterNetworkInventory.MemberActivity> activity) {
        if (!ready() || !hasCables() || activity.isEmpty()) return;
        MatterNetworkActivity.pulse(nodes, edges, cablePositions, level, originPos, activity);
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
                if (a != null && b != null && !MatterNetworkScan.canLinkNeighbors(a, b)) return false;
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
        var network = new MatterNetworkScan(level.getServer(), owner, originMode).run(new DimPos(level.dimension(), originPos));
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
}
