package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CablePowerAccess.NodeSecurity;
import dev.latrox.rematter.content.CablePowerGraph.Endpoint;
import dev.latrox.rematter.content.CablePowerGraph.Face;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;
import static dev.latrox.rematter.content.CablePowerAccess.canAcceptIncomingSource;
import static dev.latrox.rematter.content.CablePowerAccess.endpointMode;
import static dev.latrox.rematter.content.CablePowerAccess.isReMatterConduitOrAuxiliary;
import static dev.latrox.rematter.content.CablePowerAccess.isReMatterEnergyEndpoint;
import static dev.latrox.rematter.content.CablePowerAccess.loaded;
import static dev.latrox.rematter.content.CablePowerAccess.owner;
import static dev.latrox.rematter.content.CablePowerAccess.readNodeSecurity;

/**
 * Loaded cable components forward pushed FE in the caller's transaction across single or cross-dimension
 * links and relays, without storing energy. ReMatter recipients obey cable security/ownership, while external
 * FE-capable neighbors are supported with transactional self-loop backflow protection.
 */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class MatterCablePower {
    private static final int MAX_CACHED_CABLES = 2 * MachineMatterNetwork.SCAN_BUDGET;
    private static final UUID UNOWNED_PUBLIC_GROUP = new UUID(0L, 0L);
    public static final int POWERED_HOLD_TICKS = 40;
    private static final Map<MinecraftServer, NetworkCache> CACHES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Map<DimPos, Long>> POWERED_CABLES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<EnergizeTarget>> PENDING_ENERGIZE = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<DimPos>> PENDING_VISUAL_REFRESH = new IdentityHashMap<>();

    private record EnergizeTarget(DimPos origin, Direction side) {}

    private MatterCablePower() {}

    /** True when the loaded neighbor at {@code neighbor} is a direct non-conduit block (not a cable, relay, or link). */
    public static boolean isDirectEnergyNeighbor(ServerLevel server, BlockPos neighbor) {
        var chunk = loaded(server, neighbor);
        if (chunk == null) return false;
        return !(chunk.getBlockState(neighbor).getBlock() instanceof MatterCableBlock)
                && !(chunk.getBlockState(neighbor).getBlock() instanceof MatterCableRelayBlock)
                && !(chunk.getBlockEntity(neighbor) instanceof EntangledLinkBlockEntity)
                && !(chunk.getBlockEntity(neighbor) instanceof DimensionalEntangledLinkBlockEntity);
    }

    public static @Nullable EnergyHandler capability(Level level, BlockPos pos, @Nullable Direction side) {
        if (!(level instanceof ServerLevel server) || side == null) return null;
        return new Connection(server, pos.immutable(), side);
    }

    /** Marks every Matter Cable in a connected component as energized (bright traces) while a live FE source feeds it. */
    public static void energizeIfCable(@Nullable EnergyHandler handler) {
        if (handler instanceof Connection conn) {
            conn.energizeComponent();
        }
    }

    private static Map<DimPos, Long> poweredMap(MinecraftServer server) {
        synchronized (POWERED_CABLES) {
            return POWERED_CABLES.computeIfAbsent(server, ignored -> new HashMap<>());
        }
    }

    private static void markCablesPowered(MinecraftServer server, Iterable<DimPos> nodes) {
        var map = poweredMap(server);
        for (var node : nodes) {
            ServerLevel segLevel = node.resolveLevel(server);
            if (segLevel == null) continue;
            var chunk = loaded(segLevel, node.pos());
            if (chunk == null) continue;
            BlockState state = chunk.getBlockState(node.pos());
            if (!(state.getBlock() instanceof MatterCableBlock)) continue;
            long now = segLevel.getGameTime();
            synchronized (map) {
                map.put(node, now);
            }
            if (!state.getValue(MatterCableBlock.POWERED)) {
                segLevel.setBlock(node.pos(), state.setValue(MatterCableBlock.POWERED, true),
                        net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
                segLevel.scheduleTick(node.pos(), state.getBlock(), POWERED_HOLD_TICKS + 2);
            }
        }
    }

    static boolean onCableTick(ServerLevel level, BlockPos pos, BlockState state) {
        if (!state.getValue(MatterCableBlock.POWERED)) return false;
        var map = poweredMap(level.getServer());
        DimPos key = new DimPos(level.dimension(), pos);
        long now = level.getGameTime();
        Long last;
        synchronized (map) {
            last = map.get(key);
        }
        if (last != null && now - last < POWERED_HOLD_TICKS) {
            int remaining = (int) Math.max(1L, POWERED_HOLD_TICKS - (now - last)) + 2;
            level.scheduleTick(pos, state.getBlock(), remaining);
            return true;
        }
        synchronized (map) {
            map.remove(key);
        }
        level.setBlock(pos, state.setValue(MatterCableBlock.POWERED, false),
                net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
        return true;
    }

    static void clearPowered(ServerLevel level, BlockPos pos) {
        var server = level.getServer();
        synchronized (POWERED_CABLES) {
            var map = POWERED_CABLES.get(server);
            if (map != null) {
                synchronized (map) {
                    map.remove(new DimPos(level.dimension(), pos));
                }
            }
        }
    }

    private static void queueDeferredEnergize(ServerLevel level, DimPos origin, Direction side) {
        var server = level.getServer();
        synchronized (PENDING_ENERGIZE) {
            PENDING_ENERGIZE.computeIfAbsent(server, ignored -> new LinkedHashSet<>())
                    .add(new EnergizeTarget(origin, side));
        }
    }

    static void queueDeferredVisualRefresh(ServerLevel level, BlockPos cablePos) {
        var server = level.getServer();
        synchronized (PENDING_VISUAL_REFRESH) {
            PENDING_VISUAL_REFRESH.computeIfAbsent(server, ignored -> new LinkedHashSet<>())
                    .add(new DimPos(level.dimension(), cablePos.immutable()));
        }
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        List<DimPos> refreshes = List.of();
        synchronized (PENDING_VISUAL_REFRESH) {
            var pending = PENDING_VISUAL_REFRESH.get(server);
            if (pending != null && !pending.isEmpty()) {
                refreshes = List.copyOf(pending);
                pending.clear();
            }
        }
        for (var node : refreshes) {
            ServerLevel segLevel = node.resolveLevel(server);
            if (segLevel != null && loaded(segLevel, node.pos()) != null) {
                MatterCableBlock.refreshLoadedAround(segLevel, node.pos());
            }
        }
        List<EnergizeTarget> targets;
        synchronized (PENDING_ENERGIZE) {
            var pending = PENDING_ENERGIZE.get(server);
            if (pending == null || pending.isEmpty()) return;
            targets = List.copyOf(pending);
            pending.clear();
        }
        for (var target : targets) {
            ServerLevel segLevel = target.origin.resolveLevel(server);
            if (segLevel == null || loaded(segLevel, target.origin.pos()) == null) continue;
            var conn = new Connection(segLevel, target.origin.pos(), target.side);
            if (conn.hasLiveExternalSupply()) conn.energizeComponent();
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel server) {
            synchronized (CACHES) {
                var cache = CACHES.get(server.getServer());
                if (cache != null) cache.clear();
            }
            synchronized (POWERED_CABLES) {
                var map = POWERED_CABLES.get(server.getServer());
                if (map != null) {
                    synchronized (map) {
                        var dim = server.dimension();
                        map.keySet().removeIf(k -> k.dimension().equals(dim));
                    }
                }
            }
            synchronized (PENDING_ENERGIZE) {
                var pending = PENDING_ENERGIZE.get(server.getServer());
                if (pending != null) {
                    var dim = server.dimension();
                    pending.removeIf(t -> t.origin.dimension().equals(dim));
                }
            }
            synchronized (PENDING_VISUAL_REFRESH) {
                var pending = PENDING_VISUAL_REFRESH.get(server.getServer());
                if (pending != null) {
                    var dim = server.dimension();
                    pending.removeIf(p -> p.dimension().equals(dim));
                }
            }
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (CACHES) {
            CACHES.remove(event.getServer());
        }
        synchronized (POWERED_CABLES) {
            POWERED_CABLES.remove(event.getServer());
        }
        synchronized (PENDING_ENERGIZE) {
            PENDING_ENERGIZE.remove(event.getServer());
        }
        synchronized (PENDING_VISUAL_REFRESH) {
            PENDING_VISUAL_REFRESH.remove(event.getServer());
        }
    }

    private static NetworkCache cache(ServerLevel level) {
        synchronized (CACHES) {
            return CACHES.computeIfAbsent(level.getServer(), ignored -> new NetworkCache());
        }
    }

    /** Applies the cable's physical side rules before consulting the endpoint's FE capability. Any other block may push FE in. */
    static boolean allowsEndpoint(BlockState state, Direction side) {
        return CablePowerAccess.allowsEndpoint(state, side);
    }

    record Candidate<T>(T endpoint, @Nullable UUID owner, int distance, BlockPos position) {}

    static <T> List<T> recipients(List<Candidate<T>> candidates) {
        Candidate<T> nearest = null;
        for (var candidate : candidates) {
            if (candidate.owner == null) continue;
            if (nearest == null || candidate.distance < nearest.distance
                    || candidate.distance == nearest.distance && candidate.position.compareTo(nearest.position) < 0) nearest = candidate;
        }
        if (nearest == null) return List.of();
        var owner = nearest.owner;
        return candidates.stream().filter(candidate -> owner.equals(candidate.owner)).map(Candidate::endpoint).toList();
    }

    private static final class Connection extends SnapshotJournal<Optional<Flow>> implements EnergyHandler {
        private final ServerLevel level;
        private final BlockPos origin;
        private final DimPos originKey;
        private final Direction side;
        private Optional<Flow> flow = Optional.empty();

        private Connection(ServerLevel level, BlockPos origin, Direction side) {
            this.level = level;
            this.origin = origin;
            this.originKey = new DimPos(level.dimension(), origin);
            this.side = side;
        }

        @Override public long getAmountAsLong() { return 0; }

        @Override public long getCapacityAsLong() {
            var chunk = loaded(level, origin);
            if (chunk == null) return 0;
            var state = chunk.getBlockState(origin);
            if (state.getBlock() instanceof MatterCableBlock cable
                    && !CableOwners.isSideBlocked(level, origin, side)
                    && (CableOwners.owner(level, origin) != null || CableOwners.mode(level, origin) == SecurityMode.PUBLIC)) {
                return cable.tier().energyRate();
            }
            var be = chunk.getBlockEntity(origin);
            if (be instanceof MatterCableRelayBlockEntity relay) {
                if (!relay.connectsDirection(side) || !relay.allowsPower()) return 0;
                if (relay.isOneWay() && side != relay.inputSide()) return 0;
                int limit = relay.energyLimit();
                return limit > 0 ? limit : MatterCableBlock.Tier.PRIMAL.energyRate();
            }
            if (be instanceof EntangledLinkBlockEntity link
                    && link.allowsPower(side)
                    && (link.owner() != null || link.securityMode() == SecurityMode.PUBLIC)) {
                return MatterCableBlock.Tier.BASIC.energyRate();
            }
            if (be instanceof DimensionalEntangledLinkBlockEntity dlink
                    && dlink.allowsPower(side)
                    && (dlink.owner() != null || dlink.securityMode() == SecurityMode.PUBLIC)) {
                return MatterCableBlock.Tier.PRIMAL.energyRate();
            }
            return 0;
        }

        private boolean acceptsOriginSide() {
            var chunk = loaded(level, origin);
            if (chunk == null) return false;
            var state = chunk.getBlockState(origin);
            if (state.getBlock() instanceof MatterCableBlock) {
                return !CableOwners.isSideBlocked(level, origin, side);
            }
            var be = chunk.getBlockEntity(origin);
            if (be instanceof MatterCableRelayBlockEntity relay) {
                return relay.connectsDirection(side) && relay.allowsPower()
                        && (!relay.isOneWay() || side == relay.inputSide());
            }
            if (be instanceof EntangledLinkBlockEntity link) {
                return link.allowsPower(side);
            }
            if (be instanceof DimensionalEntangledLinkBlockEntity dlink) {
                return dlink.allowsPower(side);
            }
            return false;
        }

        @Override public int extract(int amount, TransactionContext transaction) {
            TransferPreconditions.checkNonNegative(amount);
            return 0;
        }

        private boolean hasLiveExternalSupply() {
            var adjacent = origin.relative(side);
            var incomingChunk = loaded(level, adjacent);
            if (incomingChunk == null) return false;
            var incoming = incomingChunk.getBlockState(adjacent);
            if (incoming.isAir() || isReMatterEnergyEndpoint(incoming.getBlock()) || isReMatterConduitOrAuxiliary(incoming.getBlock())) {
                return false;
            }
            var incomingEntity = incomingChunk.getBlockEntity(adjacent);
            var handler = level.getCapability(Capabilities.Energy.BLOCK, adjacent, incoming, incomingEntity, side.getOpposite());
            return handler != null && !(handler instanceof Connection) && handler.getAmountAsLong() > 0L;
        }

        @Override public int insert(int amount, TransactionContext transaction) {
            TransferPreconditions.checkNonNegative(amount);
            if (amount == 0 || !level.getServer().isSameThread()) return 0;
            var cache = cache(level);
            if (cache.routingDepth >= NetworkCache.MAX_ROUTING_DEPTH || cache.activeNodes.contains(originKey)) return 0;
            if (!acceptsOriginSide()) return 0;
            var adjacent = origin.relative(side);
            var incomingChunk = loaded(level, adjacent);
            if (incomingChunk == null) return 0;
            var incoming = incomingChunk.getBlockState(adjacent);
            var incomingEntity = incomingChunk.getBlockEntity(adjacent);
            if (incoming.getBlock() instanceof MatterCableBlock || incoming.getBlock() instanceof MatterCableRelayBlock
                    || incomingEntity instanceof EntangledLinkBlockEntity
                    || incomingEntity instanceof DimensionalEntangledLinkBlockEntity
                    || !incoming.isAir() && !allowsEndpoint(incoming, side.getOpposite())) return 0;

            NodeSecurity entry = readNodeSecurity(level, origin);
            if (entry == null || !entry.validEntry()) return 0;
            if (!canAcceptIncomingSource(level, origin, side, entry)) return 0;

            var component = cache.component(level, originKey, entry);
            if (!component.hasEndpoints()) return 0;
            if (!cache.activeComponents.add(component)) return 0;
            cache.routingDepth++;
            try {
                boolean incomingIsReMatter = isReMatterEnergyEndpoint(incoming.getBlock());
                @Nullable EnergyHandler sourceHandler = !incomingIsReMatter && !incoming.isAir()
                        ? level.getCapability(Capabilities.Energy.BLOCK, adjacent, incoming, incomingEntity, side.getOpposite())
                        : null;
                if (sourceHandler instanceof Connection) sourceHandler = null;
                boolean observableExternalBuffer = !incomingIsReMatter && sourceHandler != null && sourceHandler.getAmountAsLong() > 0L;

                // Keep the glowing outer cable rails lit only when an external source demonstrably reports a non-zero
                // FE buffer (e.g. Mekanism Universal Cable, Powah, Flux Point, Oritech). Empty 0 FE probes stay dark.
                if (observableExternalBuffer) {
                    if (flow.isEmpty()) {
                        updateSnapshots(transaction);
                        flow = Optional.of(new Flow(component, null));
                    }
                    queueDeferredEnergize(level, originKey, side);
                }

                DimPos adjacentKey = new DimPos(level.dimension(), adjacent);
                var routes = component.routes(originKey);
                @Nullable UUID cableOwner = entry.owner();
                UUID routingGroup = cableOwner != null ? cableOwner : UNOWNED_PUBLIC_GROUP;
                var candidates = new ArrayList<Candidate<Endpoint>>();
                for (var endpoint : component.activeEndpoints()) {
                    if (endpoint.key().equals(adjacentKey)) continue;
                    if (endpoint.external() && !incomingIsReMatter && !observableExternalBuffer) {
                        // Refuse forwarding from opaque zero-reporting pass-through proxies (e.g. Ender IO conduits)
                        // or anonymous senders into other external blocks so mixed-mod cable rings cannot void FE.
                        continue;
                    }
                    if (!endpoint.external() && !MachineAccess.canConnectCableToDevice(endpoint.level(), entry.owner(), entry.mode(),
                            owner(endpoint.level(), endpoint.key().pos()), endpointMode(endpoint.level(), endpoint.key().pos()))) continue;
                    int distance = endpoint.faces().stream()
                            .filter(face -> component.facePermitsEndpoint(face, endpoint))
                            .mapToInt(face -> routes.distance(face.cable())).min().orElse(Integer.MAX_VALUE);
                    if (distance == Integer.MAX_VALUE) continue;
                    candidates.add(new Candidate<>(endpoint, routingGroup, distance, endpoint.key().pos()));
                }
                var endpoints = recipients(candidates);
                if (endpoints.isEmpty()) return 0;
                int remaining = amount, count = endpoints.size();
                int start = Math.floorMod(level.getGameTime() + origin.asLong(), count);
                for (int i = 0; i < count && remaining > 0; i++) {
                    var endpoint = endpoints.get((start + i) % count);
                    var faces = endpoint.faces().stream()
                            .filter(face -> component.facePermitsEndpoint(face, endpoint))
                            .sorted(Comparator.<Face>comparingInt(face -> routes.rate(face.cable())).reversed()
                                    .thenComparingInt(face -> routes.distance(face.cable())).thenComparing(Face::cable)).toList();
                    for (var face : faces) {
                        var path = routes.path(face.cable());
                        int rate = routes.rate(face.cable());
                        if (path.isEmpty() || rate == 0) continue;
                        boolean pathInUse = false;
                        for (var node : path) {
                            if (cache.activeNodes.contains(node)) { pathInUse = true; break; }
                        }
                        if (pathInUse) continue;
                        int offered = Math.min(remaining, rate);
                        for (var node : path) {
                            offered = Math.min(offered, cache.transportBudget(level.getGameTime(), node)
                                    .remaining(level.getGameTime(), component.rate(node)));
                        }
                        if (offered == 0) continue;
                        var handler = face.resolve(endpoint.level(), entry);
                        if (handler == null || handler instanceof Connection || handler == sourceHandler) continue;
                        int available = offered;
                        int moved;
                        cache.activeNodes.addAll(path);
                        try {
                            if (endpoint.external() && observableExternalBuffer) {
                                long sourceBefore = sourceHandler.getAmountAsLong();
                                try (var subTx = Transaction.open(transaction)) {
                                    moved = NativeCableEnergy.transfer(rate, () -> handler.insert(available, subTx));
                                    if (moved < 0 || moved > offered) throw new IllegalStateException("Invalid native FE transfer result");
                                    if (moved > 0 && sourceHandler.getAmountAsLong() > sourceBefore) {
                                        // External backflow into the caller's own energy network (e.g. a Mekanism cable loop).
                                        moved = 0;
                                    } else if (moved > 0) {
                                        subTx.commit();
                                    }
                                }
                            } else {
                                moved = NativeCableEnergy.transfer(rate, () -> handler.insert(available, transaction));
                                if (moved < 0 || moved > offered) throw new IllegalStateException("Invalid native FE transfer result");
                            }
                        } finally {
                            cache.activeNodes.removeAll(path);
                        }
                        if (moved == 0) continue;
                        for (var node : path) {
                            cache.transportBudget(level.getGameTime(), node)
                                    .spend(level.getGameTime(), moved, component.rate(node), transaction);
                        }
                        remaining -= moved;
                        if (flow.isEmpty() || flow.get().otherCable == null) {
                            updateSnapshots(transaction);
                            flow = Optional.of(new Flow(component, face.cable()));
                        }
                        break;
                    }
                }
                return amount - remaining;
            } finally {
                cache.routingDepth--;
                cache.activeComponents.remove(component);
            }
        }

        private void energizeComponent() {
            if (!level.getServer().isSameThread()) return;
            if (!acceptsOriginSide()) return;
            NodeSecurity entry = readNodeSecurity(level, origin);
            if (entry == null || !entry.validEntry()) return;
            if (!canAcceptIncomingSource(level, origin, side, entry)) return;
            var cache = cache(level);
            if (!cache.activeComponents.isEmpty() || !cache.activeNodes.isEmpty()) return;
            var component = cache.component(level, originKey, entry);
            var targets = component.energizeTargets(originKey, level.getGameTime());
            if (!targets.isEmpty()) markCablesPowered(level.getServer(), targets);
        }

        @Override protected Optional<Flow> createSnapshot() { return flow; }
        @Override protected void revertToSnapshot(Optional<Flow> snapshot) { flow = snapshot; }

        @Override protected void onRootCommit(Optional<Flow> originalState) {
            var committed = flow;
            flow = Optional.empty();
            if (committed.isEmpty()) return;
            var activity = committed.get();
            if (!activity.component.current(level)) return;
            if (activity.otherCable == null) {
                // Zero-FE committed offer: energize only if the external buffer still holds live energy.
                if (hasLiveExternalSupply()) energizeComponent();
                return;
            }
            // Energize the full reachable cable component (respecting closed / One-Way Relays), not just a single branch.
            energizeComponent();
            var path = activity.component.path(originKey, activity.otherCable);
            if (path.isEmpty()) return;
            markCablesPowered(level.getServer(), path);
            if (!MatterCableActivity.canTrackEnergy(level)) return;
            var segment = new ArrayList<BlockPos>();
            ResourceKey<Level> segDim = null;
            for (var node : path) {
                if (segDim == null || segDim.equals(node.dimension())) {
                    segDim = node.dimension();
                    segment.add(node.pos());
                } else {
                    ServerLevel segLevel = level.getServer().getLevel(segDim);
                    if (segLevel != null && !segment.isEmpty()) MatterCableActivity.energy(segLevel, List.copyOf(segment));
                    segment.clear();
                    segDim = node.dimension();
                    segment.add(node.pos());
                }
            }
            if (segDim != null && !segment.isEmpty()) {
                ServerLevel segLevel = level.getServer().getLevel(segDim);
                if (segLevel != null) MatterCableActivity.energy(segLevel, List.copyOf(segment));
            }
        }
    }

    private record Flow(CablePowerGraph component, @Nullable DimPos otherCable) {}

    /** Block-position specialization of the same cache used for cross-dimension routing. */
    static final class ComponentIndex<C> extends PositionIndex<BlockPos, C> {
        ComponentIndex(int budget) { super(budget); }
    }

    private static class PositionIndex<K, C> {
        private final int budget;
        private final Map<K, C> byCable = new HashMap<>();
        private final Map<C, Set<K>> recent = new LinkedHashMap<>(16, 0.75F, true);
        private int cables;

        PositionIndex(int budget) { this.budget = budget; }

        @Nullable C get(K cable) {
            var component = byCable.get(cable);
            if (component != null) recent.get(component);
            return component;
        }
        void put(C component, Set<K> positions) {
            remove(component);
            if (positions.size() > budget) return;
            for (var position : positions) {
                var displaced = byCable.get(position);
                if (displaced != null) remove(displaced);
            }
            while (cables + positions.size() > budget) remove(recent.keySet().iterator().next());
            positions.forEach(position -> byCable.put(position, component));
            recent.put(component, positions);
            cables += positions.size();
        }
        void remove(C component) {
            var positions = recent.remove(component);
            if (positions == null) return;
            for (var position : positions) byCable.remove(position, component);
            cables -= positions.size();
        }
        void clear() {
            byCable.clear();
            recent.clear();
            cables = 0;
        }
    }

    private static final class NetworkCache {
        private static final int MAX_ROUTING_DEPTH = 4;
        private long budgetTick = Long.MIN_VALUE;
        private final Map<DimPos, TransportBudget> transportBudgets = new HashMap<>();
        private final PositionIndex<DimPos, CablePowerGraph> indexed = new PositionIndex<>(MAX_CACHED_CABLES);
        private final Set<CablePowerGraph> activeComponents = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<DimPos> activeNodes = new HashSet<>();
        private int routingDepth;

        TransportBudget transportBudget(long tick, DimPos node) {
            if (budgetTick != tick) { budgetTick = tick; transportBudgets.clear(); }
            return transportBudgets.computeIfAbsent(node, ignored -> new TransportBudget());
        }

        private CablePowerGraph component(ServerLevel originLevel, DimPos origin, NodeSecurity entry) {
            var cached = indexed.get(origin);
            if (cached != null && cached.matchesOriginSecurity(entry) && cached.current(originLevel)) return cached;
            if (cached != null) indexed.remove(cached);
            var component = CablePowerGraph.discover(originLevel.getServer(), origin, entry, cached);
            var indexable = component.indexableCables();
            if (!indexable.isEmpty()) indexed.put(component, indexable);
            return component;
        }

        void clear() {
            indexed.clear();
            transportBudgets.clear();
            activeComponents.clear();
            activeNodes.clear();
            routingDepth = 0;
            budgetTick = Long.MIN_VALUE;
        }
    }

    private static final class TransportBudget extends SnapshotJournal<TransportBudget.State> {
        private record State(long tick, int spent) {}
        private State state = new State(Long.MIN_VALUE, 0);
        int remaining(long tick, int rate) { return Math.max(0, rate - (state.tick == tick ? state.spent : 0)); }
        void spend(long tick, int amount, int rate, TransactionContext transaction) {
            if (amount < 0 || amount > remaining(tick, rate)) throw new IllegalStateException("Native path allowance exceeded");
            updateSnapshots(transaction);
            state = new State(tick, (state.tick == tick ? state.spent : 0) + amount);
        }
        @Override protected State createSnapshot() { return state; }
        @Override protected void revertToSnapshot(State snapshot) { state = snapshot; }
    }

}
