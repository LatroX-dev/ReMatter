package dev.latrox.rematter.content;

import dev.latrox.rematter.content.CablePowerAccess.NodeSecurity;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinkBlockEntity;
import dev.latrox.rematter.primal.EntangledLinks;
import dev.latrox.rematter.primal.EntangledLinks.DimPos;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.capabilities.BlockCapabilityCache;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import org.jspecify.annotations.Nullable;
import static dev.latrox.rematter.content.CablePowerAccess.endpointMode;
import static dev.latrox.rematter.content.CablePowerAccess.isReMatterConduitOrAuxiliary;
import static dev.latrox.rematter.content.CablePowerAccess.isReMatterEnergyEndpoint;
import static dev.latrox.rematter.content.CablePowerAccess.loaded;
import static dev.latrox.rematter.content.CablePowerAccess.owner;

/** One loaded FE network including directed routes, cached face capabilities and trust checks. */
final class CablePowerGraph {
    private static final int MAX_CACHED_ORIGINS = 64;
    private static final int ENERGIZE_REFRESH_INTERVAL = 20;
    private static final Direction[] DIRECTIONS = Direction.values();

    private final Set<DimPos> cables;
    private final NodeSecurity originSecurity;
    private final Map<DimPos, NodeSecurity> nodeSecurities;
    private final long builtTrustEpoch;
    private final List<TrustedEdge> trustedEdges;
    private final @Nullable Endpoints endpoints;
    private final List<ChunkStamp> stamps;
    private final Map<DimPos, List<DimPos>> neighbors;
    private final Map<DimPos, Integer> rates;
    private final List<LinkState> links;
    private final List<DimLinkState> dimLinks;
    private final List<RelayState> relays;
    private final boolean hasOneWayRelays;
    private final Map<DimPos, CablePowerRoutes> routes = new LinkedHashMap<>(16, 0.75F, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<DimPos, CablePowerRoutes> eldest) { return size() > MAX_CACHED_ORIGINS; }
    };
    private final Map<DimPos, Long> lastEnergizeByOrigin = new LinkedHashMap<>(16, 0.75F, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<DimPos, Long> eldest) { return size() > MAX_CACHED_ORIGINS; }
    };
    private long checkedTick = Long.MIN_VALUE, checkedEpoch;
    private long lastEnergizeTick = Long.MIN_VALUE;

    private CablePowerGraph(Set<DimPos> cables, NodeSecurity originSecurity, Map<DimPos, NodeSecurity> nodeSecurities,
                            long builtTrustEpoch, List<TrustedEdge> trustedEdges, @Nullable Endpoints endpoints,
                            List<ChunkStamp> stamps, Map<DimPos, List<DimPos>> neighbors, Map<DimPos, Integer> rates,
                            List<LinkState> links, List<DimLinkState> dimLinks, List<RelayState> relays, boolean hasOneWayRelays) {
        this.cables = cables;
        this.originSecurity = originSecurity;
        this.nodeSecurities = nodeSecurities;
        this.builtTrustEpoch = builtTrustEpoch;
        this.trustedEdges = trustedEdges;
        this.endpoints = endpoints;
        this.stamps = stamps;
        this.neighbors = neighbors;
        this.rates = rates;
        this.links = links;
        this.dimLinks = dimLinks;
        this.relays = relays;
        this.hasOneWayRelays = hasOneWayRelays;
    }

    static CablePowerGraph discover(MinecraftServer server, DimPos origin, NodeSecurity entry,
                                    @Nullable CablePowerGraph previous) {
        return new Discovery(server, previous == null ? null : previous.endpoints).scan(origin, entry);
    }

    boolean hasEndpoints() {
        return endpoints != null;
    }

    List<Endpoint> activeEndpoints() {
        return endpoints == null ? List.of() : endpoints.active();
    }

    int rate(DimPos node) {
        return rates.get(node);
    }

    /** Without directional relays one pulse refreshes the whole component, otherwise only the directed route. */
    Set<DimPos> energizeTargets(DimPos origin, long now) {
        if (cables.isEmpty()) return Set.of();
        if (!hasOneWayRelays) {
            if (lastEnergizeTick != Long.MIN_VALUE && now - lastEnergizeTick < ENERGIZE_REFRESH_INTERVAL) return Set.of();
            lastEnergizeTick = now;
            return cables;
        }
        Long prev = lastEnergizeByOrigin.get(origin);
        if (prev != null && now - prev < ENERGIZE_REFRESH_INTERVAL) return Set.of();
        lastEnergizeByOrigin.put(origin, now);
        return routes(origin).reachableNodes();
    }

    boolean matchesOriginSecurity(NodeSecurity entry) {
        return originSecurity.equals(entry);
    }

    Set<DimPos> indexableCables() {
        if (cables.isEmpty()) return Set.of();
        var matching = new LinkedHashSet<DimPos>();
        for (var pos : cables) {
            if (originSecurity.equals(nodeSecurities.get(pos))) matching.add(pos);
        }
        return Set.copyOf(matching);
    }

    boolean facePermitsEndpoint(Face face, Endpoint endpoint) {
        if (endpoint.external) return true;
        ServerLevel endpointLevel = endpoint.level;
        BlockPos endpointPos = endpoint.key.pos();
        var faceSec = nodeSecurities.get(face.cable);
        if (faceSec == null) return false;
        return MachineAccess.canConnectCableToDevice(endpointLevel, faceSec.owner(), faceSec.mode(),
                owner(endpointLevel, endpointPos), endpointMode(endpointLevel, endpointPos));
    }

    boolean current(ServerLevel originLevel) {
        if (builtTrustEpoch != ChunkRevisions.trustEpoch()) return false;
        if (!trustedEdges.isEmpty()) {
            for (int i = 0, n = trustedEdges.size(); i < n; i++) if (!trustedEdges.get(i).current()) return false;
        }
        if (!links.isEmpty()) {
            for (int i = 0, n = links.size(); i < n; i++) if (!links.get(i).current()) return false;
        }
        if (!dimLinks.isEmpty()) {
            for (int i = 0, n = dimLinks.size(); i < n; i++) if (!dimLinks.get(i).current()) return false;
        }
        if (!relays.isEmpty()) {
            for (int i = 0, n = relays.size(); i < n; i++) if (!relays.get(i).current()) return false;
        }
        long tick = originLevel.getGameTime(), epoch = ChunkRevisions.epoch();
        if (checkedTick == tick && checkedEpoch == epoch) return true;
        for (int i = 0, n = stamps.size(); i < n; i++) if (!stamps.get(i).matches()) return false;
        checkedTick = tick;
        checkedEpoch = epoch;
        return true;
    }

    CablePowerRoutes routes(DimPos origin) {
        return routes.computeIfAbsent(origin, start -> new CablePowerRoutes(start, rates, neighbors));
    }

    List<DimPos> path(DimPos source, DimPos target) { return routes(source).path(target); }

    record Endpoint(ServerLevel level, DimPos key, List<Face> faces, boolean external) {}

    record Face(DimPos cable, FaceCapability capability) {
        @Nullable EnergyHandler resolve(ServerLevel level, NodeSecurity entry) {
            return capability.resolveForCable(level, entry.owner(), entry.mode());
        }
    }

    private static final class FaceCapability {
        private final BlockCapabilityCache<EnergyHandler, @Nullable Direction> cache;
        private final ServerLevel cableLevel;
        private final BlockPos cablePos;
        private final BlockPos endpointPos;
        private final Direction endpointSide;
        private @Nullable Endpoints user;

        private FaceCapability(ServerLevel level, BlockPos position, Direction side, BlockPos cablePos) {
            this.cableLevel = level;
            this.cablePos = cablePos;
            this.endpointPos = position;
            this.endpointSide = side;
            cache = BlockCapabilityCache.create(Capabilities.Energy.BLOCK, level, position, side, () -> true, this::invalidate);
        }

        private boolean hasCandidatePowerTarget(ServerLevel level) {
            if (cache.getCapability() != null) return true;
            var chunk = loaded(level, endpointPos);
            if (chunk == null) return false;
            var be = chunk.getBlockEntity(endpointPos);
            if (be instanceof FluidPumpBlockEntity pump) {
                return pump.networkLive() && pump.allowsPower(endpointSide);
            }
            if (be instanceof ChargingPadBlockEntity pad) {
                return pad.networkLive() && pad.allowsPower(endpointSide);
            }
            return false;
        }

        private @Nullable EnergyHandler resolveForCable(ServerLevel level, @Nullable UUID cableOwner, SecurityMode cableMode) {
            var chunk = loaded(level, endpointPos);
            if (chunk != null) {
                var be = chunk.getBlockEntity(endpointPos);
                if (be instanceof FluidPumpBlockEntity pump) {
                    return pump.energyHandlerForCable(endpointSide, cableOwner, cableMode);
                }
                if (be instanceof ChargingPadBlockEntity pad) {
                    return pad.energyHandlerForCable(endpointSide, cableOwner, cableMode);
                }
            }
            return cache.getCapability();
        }

        private void invalidate() {
            if (user != null) user.invalidate();
            if (cableLevel.getServer().isSameThread() && loaded(cableLevel, cablePos) != null) {
                MatterCablePower.queueDeferredVisualRefresh(cableLevel, cablePos);
            }
        }
    }

    private static final class Endpoints {
        private final List<Endpoint> candidates = new ArrayList<>();
        private final Map<DimPos, Endpoint> byPosition = new HashMap<>();
        private @Nullable List<Endpoint> active;

        private void add(ServerLevel level, DimPos key, List<EndpointSide> sides, boolean external, @Nullable Endpoints previous) {
            List<Face> faces = sides.stream().map(side -> {
                var capability = previous == null ? null : previous.capability(key, side.cable);
                if (capability == null) capability = new FaceCapability(level, key.pos(), side.outward, side.cable.pos());
                capability.user = this;
                return new Face(side.cable, capability);
            }).toList();
            var endpoint = new Endpoint(level, key, faces, external);
            candidates.add(endpoint);
            byPosition.put(key, endpoint);
        }

        private @Nullable FaceCapability capability(DimPos position, DimPos cable) {
            var endpoint = byPosition.get(position);
            if (endpoint == null) return null;
            for (var face : endpoint.faces) if (face.cable.equals(cable)) return face.capability;
            return null;
        }

        private void invalidate() { active = null; }

        private List<Endpoint> active() {
            if (active != null) return active;
            var found = new ArrayList<Endpoint>();
            for (var candidate : candidates) {
                var faces = candidate.faces.stream().filter(face -> face.capability.hasCandidatePowerTarget(candidate.level)).toList();
                if (!faces.isEmpty()) found.add(new Endpoint(candidate.level, candidate.key, faces, candidate.external));
            }
            active = List.copyOf(found);
            return active;
        }
    }

    private record ChunkStamp(ServerLevel level, ChunkRevisions.Stamp stamp) {
        boolean matches() { return stamp.matches(level); }
    }

    private record LinkState(ServerLevel level, BlockPos pos, EntangledLinkBlockEntity entity, @Nullable UUID owner, SecurityMode mode,
                             int portModes, boolean redstoneAllowed, Optional<BlockPos> peer) {
        boolean current() {
            var link = EntangledLinks.loaded(level, pos).orElse(null);
            return link == entity && link.packedPortModes() == portModes
                    && link.redstoneAllows() == redstoneAllowed
                    && MachineAccess.canLinkCable(level, owner, mode, link.owner(), link.securityMode())
                    && peer.equals(EntangledLinks.peer(level, pos, owner, mode));
        }
    }

    private record DimLinkState(ServerLevel level, BlockPos pos, DimensionalEntangledLinkBlockEntity entity, @Nullable UUID owner,
                                SecurityMode mode, long revision, Optional<DimPos> peer) {
        boolean current() {
            var link = EntangledLinks.loadedDimensional(level, pos).orElse(null);
            return link == entity && link.stateRevision() == revision
                    && MachineAccess.canLinkCable(level, owner, mode, link.owner(), link.securityMode())
                    && peer.equals(EntangledLinks.dimensionalPeer(level, pos, owner, mode));
        }
    }

    private record RelayState(ServerLevel level, MatterCableRelayBlockEntity entity, @Nullable UUID owner, SecurityMode mode, long revision) {
        boolean current() {
            return !entity.isRemoved() && entity.stateRevision() == revision && entity.allowsPower()
                    && MachineAccess.canLinkCable(level, owner, mode, entity.owner(), entity.securityMode());
        }
    }

    private record TrustedEdge(ServerLevel level, NodeSecurity from, NodeSecurity to, boolean expectedAllowed) {
        boolean current() {
            return MachineAccess.canLinkCable(level, from.owner(), from.mode(), to.owner(), to.mode()) == expectedAllowed;
        }
    }

    private record EndpointSide(DimPos cable, Direction outward) {}
    private record ChunkKey(ResourceKey<Level> dimension, long packed) {}

    private static final class Discovery {
        private final MinecraftServer server;
        private final @Nullable Endpoints previous;
        private final Map<ChunkKey, ChunkStamp> stamps = new HashMap<>();
        private final Map<ChunkKey, LevelChunk> loadedChunks = new HashMap<>();
        private final Map<DimPos, BlockState> observed = new HashMap<>();
        private final Map<DimPos, List<DimPos>> neighbors = new HashMap<>();
        private final Map<DimPos, Integer> rates = new HashMap<>();
        private final Map<DimPos, LinkState> links = new HashMap<>();
        private final Map<DimPos, DimLinkState> dimLinks = new HashMap<>();
        private final Map<DimPos, RelayState> relays = new HashMap<>();
        private final Map<DimPos, NodeSecurity> nodeSecurities = new HashMap<>();
        private final Set<TrustedEdge> trustedEdges = new LinkedHashSet<>();
        private boolean hasOneWayRelays;
        private NodeSecurity originSecurity = new NodeSecurity(null, SecurityMode.PUBLIC);
        private long trustEpoch;

        private Discovery(MinecraftServer server, @Nullable Endpoints previous) {
            this.server = server;
            this.previous = previous;
        }

        private CablePowerGraph scan(DimPos origin, NodeSecurity entry) {
            this.originSecurity = entry;
            this.trustEpoch = ChunkRevisions.trustEpoch();
            ServerLevel originLevel = origin.resolveLevel(server);
            if (originLevel == null) return emptyComponent();
            read(origin);
            if (!originSecurity.validEntry() || !transport(origin, originSecurity)) return result(originLevel, Set.of(), null);

            var cables = new LinkedHashSet<DimPos>();
            var ends = new LinkedHashMap<DimPos, List<EndpointSide>>();
            var endLevels = new HashMap<DimPos, ServerLevel>();
            var externalEnds = new HashMap<DimPos, Boolean>();
            var queue = new ArrayDeque<DimPos>();
            cables.add(origin);
            queue.add(origin);
            while (!queue.isEmpty()) {
                var position = queue.removeFirst();
                var curState = read(position);
                ServerLevel curLevel = position.resolveLevel(server);
                NodeSecurity curSec = nodeSecurities.getOrDefault(position, originSecurity);
                var curRelay = relays.get(position);
                var curLink = links.get(position);
                var curDimLink = dimLinks.get(position);
                boolean curIsCable = curState.getBlock() instanceof MatterCableBlock;
                int curBlocked = curIsCable && curLevel != null ? CableOwners.blockedSides(curLevel, position.pos()) : 0;
                for (var direction : DIRECTIONS) {
                    if ((curBlocked & (1 << direction.get3DDataValue())) != 0) continue;
                    if (curRelay != null && !curRelay.entity.connectsDirection(direction)) continue;
                    if (curLink != null && !curLink.entity.allowsPower(direction)) continue;
                    if (curDimLink != null && !curDimLink.entity.allowsPower(direction)) continue;
                    var next = new DimPos(position.dimension(), position.pos().relative(direction));
                    var state = read(next);
                    if (state.getBlock() instanceof MatterCableBlock && curLevel != null
                            && CableOwners.isSideBlocked(curLevel, next.pos(), direction.getOpposite())) continue;
                    if (transport(next, curSec)) {
                        var nextRelay = relays.get(next);
                        if (nextRelay != null && !nextRelay.entity.connectsDirection(direction.getOpposite())) continue;
                        var nextLink = links.get(next);
                        if (nextLink != null && !nextLink.entity.allowsPower(direction.getOpposite())) continue;
                        var nextDimLink = dimLinks.get(next);
                        if (nextDimLink != null && !nextDimLink.entity.allowsPower(direction.getOpposite())) continue;
                        boolean allowForward = (curRelay == null || !curRelay.entity.isOneWay() || direction == curRelay.entity.outputSide())
                                && (nextRelay == null || !nextRelay.entity.isOneWay() || direction.getOpposite() == nextRelay.entity.inputSide());
                        boolean allowBackward = (nextRelay == null || !nextRelay.entity.isOneWay() || direction.getOpposite() == nextRelay.entity.outputSide())
                                && (curRelay == null || !curRelay.entity.isOneWay() || direction == curRelay.entity.inputSide());
                        if (allowForward) directedEdge(position, next);
                        if (allowBackward) directedEdge(next, position);
                        if (cables.add(next)) {
                            if (cables.size() > MachineMatterNetwork.SCAN_BUDGET) return result(originLevel, cables, null);
                            queue.add(next);
                        }
                    } else if (!state.isAir()) {
                        if (curRelay != null && curRelay.entity.isOneWay() && direction != curRelay.entity.outputSide()) continue;
                        var block = state.getBlock();
                        if (isReMatterEnergyEndpoint(block)) {
                            if (!CablePowerAccess.allowsEndpoint(state, direction.getOpposite())) continue;
                            ServerLevel nextLevel = next.resolveLevel(server);
                            if (nextLevel != null) {
                                if (block instanceof SpatialAnchorBlock
                                        && nextLevel.getBlockEntity(next.pos()) instanceof SpatialAnchorBlockEntity anchor
                                        && !anchor.allowsPower(direction.getOpposite())) {
                                    continue;
                                }
                                if (block instanceof FluidPumpBlock
                                        && nextLevel.getBlockEntity(next.pos()) instanceof FluidPumpBlockEntity pump
                                        && !pump.allowsPower(direction.getOpposite())) {
                                    continue;
                                }
                                if (block instanceof QuantumControllerBlock) continue;
                                if (block instanceof ChargingPadBlock
                                        && nextLevel.getBlockEntity(next.pos()) instanceof ChargingPadBlockEntity pad
                                        && !pad.allowsPower(direction.getOpposite())) {
                                    continue;
                                }
                                endLevels.putIfAbsent(next, nextLevel);
                                externalEnds.putIfAbsent(next, Boolean.FALSE);
                                ends.computeIfAbsent(next, ignored -> new ArrayList<>()).add(new EndpointSide(position, direction.getOpposite()));
                            }
                        } else if (!isReMatterConduitOrAuxiliary(block)) {
                            ServerLevel nextLevel = next.resolveLevel(server);
                            if (nextLevel != null && loaded(nextLevel, next.pos()) != null) {
                                endLevels.putIfAbsent(next, nextLevel);
                                externalEnds.putIfAbsent(next, Boolean.TRUE);
                                ends.computeIfAbsent(next, ignored -> new ArrayList<>()).add(new EndpointSide(position, direction.getOpposite()));
                            }
                        }
                    }
                }
                var link = links.get(position);
                if (link != null && link.peer.isPresent()) {
                    var peer = new DimPos(position.dimension(), link.peer.get());
                    if (transport(peer, curSec)) {
                        edge(position, peer);
                        if (cables.add(peer)) {
                            if (cables.size() > MachineMatterNetwork.SCAN_BUDGET) return result(originLevel, cables, null);
                            queue.add(peer);
                        }
                    }
                }
                var dlink = dimLinks.get(position);
                if (dlink != null && dlink.peer.isPresent()) {
                    var peer = dlink.peer.get();
                    if (transport(peer, curSec)) {
                        edge(position, peer);
                        if (cables.add(peer)) {
                            if (cables.size() > MachineMatterNetwork.SCAN_BUDGET) return result(originLevel, cables, null);
                            queue.add(peer);
                        }
                    }
                }
            }
            var endpoints = new Endpoints();
            ends.forEach((key, sides) -> endpoints.add(endLevels.get(key), key, sides,
                    Boolean.TRUE.equals(externalEnds.get(key)), previous));
            return result(originLevel, cables, endpoints);
        }

        private void directedEdge(DimPos from, DimPos to) {
            var list = neighbors.computeIfAbsent(from, ignored -> new ArrayList<>());
            if (!list.contains(to)) list.add(to);
        }

        private void edge(DimPos first, DimPos second) {
            directedEdge(first, second);
            directedEdge(second, first);
        }

        private boolean permitsLink(ServerLevel level, NodeSecurity from, NodeSecurity next) {
            boolean edgeAllowed = MachineAccess.canLinkCable(level, from.owner(), from.mode(), next.owner(), next.mode());
            recordTrustedEdge(level, from, next, edgeAllowed);
            if (!edgeAllowed) return false;
            boolean originAllowed = MachineAccess.canLinkCable(level, originSecurity.owner(), originSecurity.mode(), next.owner(), next.mode());
            recordTrustedEdge(level, originSecurity, next, originAllowed);
            return originAllowed;
        }

        private void recordTrustedEdge(ServerLevel level, NodeSecurity a, NodeSecurity b, boolean expectedAllowed) {
            if (a.owner() != null && b.owner() != null && !a.owner().equals(b.owner())
                    && (a.mode() == SecurityMode.TRUSTED || b.mode() == SecurityMode.TRUSTED)) {
                trustedEdges.add(new TrustedEdge(level, a, b, expectedAllowed));
            }
        }

        private boolean transport(DimPos key, NodeSecurity fromSecurity) {
            ServerLevel level = key.resolveLevel(server);
            if (level == null) return false;
            BlockPos pos = key.pos();
            var state = read(key);
            if (state.getBlock() instanceof MatterCableBlock cable) {
                var nextSec = new NodeSecurity(CableOwners.owner(level, pos), CableOwners.mode(level, pos));
                if (!permitsLink(level, fromSecurity, nextSec)) return false;
                nodeSecurities.put(key, nextSec);
                rates.put(key, cable.tier().energyRate());
                return true;
            }
            if (state.getBlock() instanceof MatterCableRelayBlock) {
                var chunk = loaded(level, pos);
                if (chunk == null || !(chunk.getBlockEntity(pos) instanceof MatterCableRelayBlockEntity relay)) return false;
                var nextSec = new NodeSecurity(relay.owner(), relay.securityMode());
                if (!relay.allowsPower() || !permitsLink(level, fromSecurity, nextSec)) return false;
                int rate = relay.effectiveEnergyRate();
                if (rate <= 0) return false;
                if (relay.isOneWay()) hasOneWayRelays = true;
                nodeSecurities.put(key, nextSec);
                rates.put(key, rate);
                relays.put(key, new RelayState(level, relay, originSecurity.owner(), originSecurity.mode(), relay.stateRevision()));
                return true;
            }
            var link = EntangledLinks.loaded(level, pos).orElse(null);
            if (link != null) {
                var nextSec = new NodeSecurity(link.owner(), link.securityMode());
                if (!permitsLink(level, fromSecurity, nextSec)) return false;
                nodeSecurities.put(key, nextSec);
                rates.put(key, MatterCableBlock.Tier.BASIC.energyRate());
                links.put(key, new LinkState(level, pos, link, originSecurity.owner(), originSecurity.mode(), link.packedPortModes(),
                        link.redstoneAllows(), EntangledLinks.peer(level, pos, originSecurity.owner(), originSecurity.mode())));
                return true;
            }
            var dlink = EntangledLinks.loadedDimensional(level, pos).orElse(null);
            if (dlink != null) {
                var nextSec = new NodeSecurity(dlink.owner(), dlink.securityMode());
                if (!permitsLink(level, fromSecurity, nextSec)) return false;
                nodeSecurities.put(key, nextSec);
                rates.put(key, MatterCableBlock.Tier.PRIMAL.energyRate());
                dimLinks.put(key, new DimLinkState(level, pos, dlink, originSecurity.owner(), originSecurity.mode(), dlink.stateRevision(),
                        EntangledLinks.dimensionalPeer(level, pos, originSecurity.owner(), originSecurity.mode())));
                return true;
            }
            return false;
        }

        private CablePowerGraph emptyComponent() {
            return new CablePowerGraph(Set.of(), originSecurity, Map.of(), trustEpoch, List.of(), null, List.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(), false);
        }

        private CablePowerGraph result(ServerLevel originLevel, Set<DimPos> cables, @Nullable Endpoints endpoints) {
            var adjacency = new HashMap<DimPos, List<DimPos>>();
            neighbors.forEach((pos, list) -> adjacency.put(pos, List.copyOf(list)));
            var component = new CablePowerGraph(Set.copyOf(cables), originSecurity, Map.copyOf(nodeSecurities), trustEpoch,
                    List.copyOf(trustedEdges), endpoints, List.copyOf(stamps.values()), Map.copyOf(adjacency),
                    Map.copyOf(rates), List.copyOf(links.values()), List.copyOf(dimLinks.values()), List.copyOf(relays.values()), hasOneWayRelays);
            return component.current(originLevel) ? component : emptyComponent();
        }

        private BlockState read(DimPos key) {
            return observed.computeIfAbsent(key, dimPos -> {
                ServerLevel level = dimPos.resolveLevel(server);
                if (level == null) return Blocks.AIR.defaultBlockState();
                BlockPos position = dimPos.pos();
                int x = position.getX() >> 4, z = position.getZ() >> 4;
                ChunkKey ck = new ChunkKey(dimPos.dimension(), (long) x << 32 | (z & 0xffffffffL));
                stamps.computeIfAbsent(ck, ignored -> {
                    var chunk = level.getChunkSource().getChunkNow(x, z);
                    if (chunk != null) loadedChunks.put(ck, chunk);
                    return new ChunkStamp(level, ChunkRevisions.Stamp.of(x, z, chunk));
                });
                var chunk = loadedChunks.get(ck);
                return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(position);
            });
        }
    }
}
