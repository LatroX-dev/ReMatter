package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.primal.DimensionalEntangledLinkBlockEntity;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketHelper;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jspecify.annotations.Nullable;

/**
 * Server-authoritative native chunkloading coordinator backed by NeoForge's {@link TicketController}.
 * Enforces global enablement, per-player distinct chunk quotas, optional online-only gating,
 * and automatic orphan cleanup on world reload or block removal. Zero per-tick overhead when state is unchanged.
 */
public final class ChunkAnchorManager {
    public static final Identifier TICKET_ID = Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chunk_anchor");
    public static final TicketController CONTROLLER = new TicketController(TICKET_ID, ChunkAnchorManager::validateTickets);

    public record Status(boolean active, int forcedChunks, int ownerTotalChunks, int maxChunks, String reason) {
        public static final Status IDLE = new Status(false, 0, 0, 32, "idle");
    }

    private record AnchorKey(ResourceKey<Level> dimension, BlockPos pos) {
        AnchorKey { pos = pos.immutable(); }
    }

    private record DimChunk(ResourceKey<Level> dimension, ChunkPos chunk) {}

    private record AnchorEntry(UUID owner, Set<ChunkPos> chunks) {}

    private record PendingResume(UUID owner, AnchorKey key) {}

    private static final int MAX_LOGIN_RESUMES_PER_TICK = 4;

    private static final Map<MinecraftServer, ServerState> STATES = new IdentityHashMap<>();

    private static final class ServerState {
        private final Map<AnchorKey, AnchorEntry> anchors = new HashMap<>();
        private final Map<UUID, Set<AnchorKey>> byOwner = new HashMap<>();
        private final Map<UUID, Set<AnchorKey>> pausedByOwner = new HashMap<>();
        private final Map<AnchorKey, UUID> pausedOwnerByKey = new HashMap<>();
        private final Map<UUID, Set<AnchorKey>> quotaWaitingByOwner = new HashMap<>();
        private final Map<AnchorKey, UUID> waitingOwnerByKey = new HashMap<>();
        private final Queue<PendingResume> pendingResumes = new ArrayDeque<>();
        private final Set<PendingResume> pendingResumeSet = new HashSet<>();
        /** Incremental refcount per (owner -> (dim, chunk) -> count of active anchors covering it) for O(1) quota checks. */
        private final Map<UUID, Map<DimChunk, Integer>> ownerChunkCounts = new HashMap<>();

        int distinctOwnerChunks(UUID owner) {
            var counts = ownerChunkCounts.get(owner);
            return counts == null ? 0 : counts.size();
        }

        int projectedOwnerChunks(UUID owner, AnchorKey replacing, ResourceKey<Level> extraDim, Set<ChunkPos> extraChunks) {
            var counts = ownerChunkCounts.get(owner);
            int base = counts == null ? 0 : counts.size();
            var prev = anchors.get(replacing);
            boolean sameOwnerPrev = prev != null && prev.owner().equals(owner);
            int removed = 0;
            if (sameOwnerPrev && counts != null) {
                for (var c : prev.chunks()) {
                    var dc = new DimChunk(replacing.dimension(), c);
                    if (counts.getOrDefault(dc, 0) == 1 && (!replacing.dimension().equals(extraDim) || !extraChunks.contains(c))) {
                        removed++;
                    }
                }
            }
            int added = 0;
            for (var c : extraChunks) {
                var dc = new DimChunk(extraDim, c);
                int cur = counts == null ? 0 : counts.getOrDefault(dc, 0);
                if (cur == 0) added++;
            }
            return base - removed + added;
        }

        void addRefCounts(UUID owner, ResourceKey<Level> dim, Set<ChunkPos> chunks) {
            var counts = ownerChunkCounts.computeIfAbsent(owner, ignored -> new HashMap<>());
            for (var c : chunks) {
                counts.merge(new DimChunk(dim, c), 1, Integer::sum);
            }
        }

        void removeRefCounts(UUID owner, ResourceKey<Level> dim, Set<ChunkPos> chunks) {
            var counts = ownerChunkCounts.get(owner);
            if (counts == null) return;
            for (var c : chunks) {
                var dc = new DimChunk(dim, c);
                int left = counts.getOrDefault(dc, 0) - 1;
                if (left <= 0) counts.remove(dc);
                else counts.put(dc, left);
            }
            if (counts.isEmpty()) ownerChunkCounts.remove(owner);
        }

        void markWaiting(UUID owner, AnchorKey key) {
            UUID prev = waitingOwnerByKey.put(key, owner);
            if (prev != null && !prev.equals(owner)) {
                var oldSet = quotaWaitingByOwner.get(prev);
                if (oldSet != null && oldSet.remove(key) && oldSet.isEmpty()) quotaWaitingByOwner.remove(prev);
            }
            quotaWaitingByOwner.computeIfAbsent(owner, ignored -> new HashSet<>()).add(key);
        }

        void clearWaiting(AnchorKey key) {
            UUID prev = waitingOwnerByKey.remove(key);
            if (prev == null) return;
            var set = quotaWaitingByOwner.get(prev);
            if (set != null && set.remove(key) && set.isEmpty()) quotaWaitingByOwner.remove(prev);
        }

        void markPaused(UUID owner, AnchorKey key) {
            UUID prev = pausedOwnerByKey.put(key, owner);
            if (prev != null && !prev.equals(owner)) {
                var oldSet = pausedByOwner.get(prev);
                if (oldSet != null && oldSet.remove(key) && oldSet.isEmpty()) pausedByOwner.remove(prev);
            }
            pausedByOwner.computeIfAbsent(owner, ignored -> new HashSet<>()).add(key);
        }

        void clearPaused(AnchorKey key) {
            UUID prev = pausedOwnerByKey.remove(key);
            if (prev == null) return;
            var set = pausedByOwner.get(prev);
            if (set != null && set.remove(key) && set.isEmpty()) pausedByOwner.remove(prev);
        }
    }

    private ChunkAnchorManager() {}

    public static void registerTicketController(RegisterTicketControllersEvent event) {
        event.register(CONTROLLER);
    }

    public static void onServerStopped(ServerStoppedEvent event) {
        synchronized (STATES) {
            STATES.remove(event.getServer());
        }
    }

    public static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!ChunkLoadingConfig.onlyWhileOwnerOnline()) return;
        var server = event.getEntity().level().getServer();
        if (server != null) enqueueOwnerResumes(server, event.getEntity().getUUID());
    }

    public static void onServerTick(ServerTickEvent.Post event) {
        drainPendingResumes(event.getServer(), MAX_LOGIN_RESUMES_PER_TICK);
    }

    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!ChunkLoadingConfig.onlyWhileOwnerOnline()) return;
        var server = event.getEntity().level().getServer();
        if (server != null) releaseOwnerAll(server, event.getEntity().getUUID());
    }

    private static ServerState state(MinecraftServer server) {
        synchronized (STATES) {
            return STATES.computeIfAbsent(server, ignored -> new ServerState());
        }
    }

    public static int ownerChunkCount(MinecraftServer server, @Nullable UUID owner) {
        if (owner == null) return 0;
        var st = state(server);
        synchronized (st) {
            return st.distinctOwnerChunks(owner);
        }
    }

    /** Returns every distinct chunk currently force-loaded by OTHER ReMatter anchors of {@code owner} in {@code dimension}. */
    public static Set<ChunkPos> ownerChunksInDimension(MinecraftServer server, @Nullable UUID owner,
                                                       ResourceKey<Level> dimension, @Nullable BlockPos excludingSource) {
        if (owner == null) return Set.of();
        var st = state(server);
        synchronized (st) {
            var keys = st.byOwner.get(owner);
            if (keys == null || keys.isEmpty()) return Set.of();
            var result = new HashSet<ChunkPos>();
            for (var key : keys) {
                if (!key.dimension().equals(dimension)) continue;
                if (excludingSource != null && key.pos().equals(excludingSource)) continue;
                var entry = st.anchors.get(key);
                if (entry != null) result.addAll(entry.chunks());
            }
            return Set.copyOf(result);
        }
    }

    public static Set<ChunkPos> square(BlockPos center, int radius) {
        ChunkPos base = ChunkPos.containing(center);
        int r = Math.clamp(radius, 0, 2);
        if (r == 0) return Set.of(base);
        int side = 2 * r + 1;
        var result = new HashSet<ChunkPos>(side * side);
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                result.add(new ChunkPos(base.x() + dx, base.z() + dz));
            }
        }
        return Set.copyOf(result);
    }

    /** Resolves a 25-bit 5x5 chunk mask (bit index = (dz + 2) * 5 + (dx + 2)) around {@code center}. */
    public static Set<ChunkPos> fromMask(BlockPos center, int mask) {
        ChunkPos base = ChunkPos.containing(center);
        int clean = mask & ((1 << 25) - 1);
        if (clean == 0) return Set.of();
        var result = new HashSet<ChunkPos>(Integer.bitCount(clean));
        for (int gz = 0; gz < 5; gz++) {
            int dz = gz - 2;
            for (int gx = 0; gx < 5; gx++) {
                if (((clean >>> (gz * 5 + gx)) & 1) != 0) {
                    result.add(new ChunkPos(base.x() + (gx - 2), base.z() + dz));
                }
            }
        }
        return Set.copyOf(result);
    }

    public static Status sync(ServerLevel level, BlockPos pos, @Nullable UUID owner, Set<ChunkPos> desired) {
        MinecraftServer server = level.getServer();
        int max = ChunkLoadingConfig.maxChunksPerPlayer();
        if (!ChunkLoadingConfig.enabled() || max <= 0) {
            release(level, pos);
            return new Status(false, 0, ownerChunkCount(server, owner), max, "disabled");
        }
        if (owner == null || desired == null || desired.isEmpty()) {
            release(level, pos);
            return new Status(false, 0, ownerChunkCount(server, owner), max, "idle");
        }
        if (ChunkLoadingConfig.onlyWhileOwnerOnline() && server.getPlayerList().getPlayer(owner) == null) {
            AnchorKey key = new AnchorKey(level.dimension(), pos);
            var st = state(server);
            synchronized (st) {
                releaseLocked(level, st, key);
                st.markPaused(owner, key);
            }
            var saved = PausedAnchorsSavedData.get(server);
            if (saved != null) saved.add(owner, level.dimension(), pos);
            return new Status(false, 0, ownerChunkCount(server, owner), max, "offline");
        }

        AnchorKey key = new AnchorKey(level.dimension(), pos);
        var st = state(server);
        UUID freedQuotaOwner = null;
        Status result;
        synchronized (st) {
            st.clearPaused(key);
            var existing = st.anchors.get(key);
            if (existing != null && existing.owner().equals(owner) && existing.chunks().equals(desired)) {
                int total = st.distinctOwnerChunks(owner);
                if (total <= max) {
                    st.clearWaiting(key);
                    return new Status(true, desired.size(), total, max, "active");
                }
            }
            int projected = st.projectedOwnerChunks(owner, key, level.dimension(), desired);
            if (projected > max) {
                int before = st.distinctOwnerChunks(owner);
                releaseLocked(level, st, key);
                st.markWaiting(owner, key);
                int current = st.distinctOwnerChunks(owner);
                if (current < before) freedQuotaOwner = owner;
                result = new Status(false, 0, current, max, "limit");
            } else {
                // Diff previous vs desired tickets to avoid redundant forceChunk calls.
                Set<ChunkPos> oldChunks = existing == null ? Set.of() : existing.chunks();
                for (ChunkPos old : oldChunks) {
                    if (!desired.contains(old)) {
                        CONTROLLER.forceChunk(level, pos, old.x(), old.z(), false, true);
                    }
                }
                for (ChunkPos next : desired) {
                    if (!oldChunks.contains(next)) {
                        CONTROLLER.forceChunk(level, pos, next.x(), next.z(), true, true);
                    }
                }
                int prevOwnerBefore = existing != null ? st.distinctOwnerChunks(existing.owner()) : 0;
                if (existing != null) {
                    st.removeRefCounts(existing.owner(), key.dimension(), existing.chunks());
                    if (!existing.owner().equals(owner)) {
                        var prevSet = st.byOwner.get(existing.owner());
                        if (prevSet != null) {
                            prevSet.remove(key);
                            if (prevSet.isEmpty()) st.byOwner.remove(existing.owner());
                        }
                        if (st.distinctOwnerChunks(existing.owner()) < prevOwnerBefore) {
                            freedQuotaOwner = existing.owner();
                        }
                    }
                }
                Set<ChunkPos> immutableDesired = Set.copyOf(desired);
                st.anchors.put(key, new AnchorEntry(owner, immutableDesired));
                st.byOwner.computeIfAbsent(owner, ignored -> new HashSet<>()).add(key);
                st.addRefCounts(owner, key.dimension(), immutableDesired);
                st.clearWaiting(key);
                int after = st.distinctOwnerChunks(owner);
                if (existing != null && existing.owner().equals(owner) && after < prevOwnerBefore) {
                    freedQuotaOwner = owner;
                }
                result = new Status(true, desired.size(), after, max, "active");
            }
        }
        var saved = PausedAnchorsSavedData.get(server);
        if (saved != null) saved.removeEverywhere(level.dimension(), pos);
        if (freedQuotaOwner != null) {
            retryQuotaWaitingAnchors(server, freedQuotaOwner, key);
        }
        return result;
    }

    /**
     * Releases runtime chunk tickets when a BlockEntity unloads with its chunk, without erasing offline-paused
     * anchor records from {@link PausedAnchorsSavedData} so owner login can still reload and reactivate it.
     */
    public static void releaseOnUnload(ServerLevel level, BlockPos pos) {
        MinecraftServer server = level.getServer();
        var st = state(server);
        AnchorKey key = new AnchorKey(level.dimension(), pos);
        UUID freedOwner = null;
        synchronized (st) {
            var existing = st.anchors.get(key);
            int before = existing != null ? st.distinctOwnerChunks(existing.owner()) : 0;
            releaseLocked(level, st, key);
            st.clearWaiting(key);
            if (existing != null && st.distinctOwnerChunks(existing.owner()) < before) {
                freedOwner = existing.owner();
            }
        }
        if (freedOwner != null) {
            retryQuotaWaitingAnchors(server, freedOwner, key);
        }
    }

    public static void release(ServerLevel level, BlockPos pos) {
        MinecraftServer server = level.getServer();
        var st = state(server);
        AnchorKey key = new AnchorKey(level.dimension(), pos);
        UUID freedOwner = null;
        synchronized (st) {
            var existing = st.anchors.get(key);
            int before = existing != null ? st.distinctOwnerChunks(existing.owner()) : 0;
            releaseLocked(level, st, key);
            st.clearPaused(key);
            st.clearWaiting(key);
            if (existing != null && st.distinctOwnerChunks(existing.owner()) < before) {
                freedOwner = existing.owner();
            }
        }
        var saved = PausedAnchorsSavedData.get(server);
        if (saved != null) saved.removeEverywhere(level.dimension(), pos);
        if (freedOwner != null) {
            retryQuotaWaitingAnchors(server, freedOwner, key);
        }
    }

    private static void releaseLocked(ServerLevel level, ServerState st, AnchorKey key) {
        var prev = st.anchors.remove(key);
        if (prev == null) return;
        st.removeRefCounts(prev.owner(), key.dimension(), prev.chunks());
        var ownerKeys = st.byOwner.get(prev.owner());
        if (ownerKeys != null) {
            ownerKeys.remove(key);
            if (ownerKeys.isEmpty()) st.byOwner.remove(prev.owner());
        }
        for (ChunkPos c : prev.chunks()) {
            CONTROLLER.forceChunk(level, key.pos(), c.x(), c.z(), false, true);
        }
    }

    private static void retryQuotaWaitingAnchors(MinecraftServer server, UUID owner, AnchorKey excludeKey) {
        var st = state(server);
        Set<AnchorKey> waiting;
        synchronized (st) {
            var set = st.quotaWaitingByOwner.get(owner);
            if (set == null || set.isEmpty()) return;
            waiting = Set.copyOf(set);
        }
        for (var candidate : waiting) {
            if (candidate.equals(excludeKey)) continue;
            ServerLevel dimLevel = server.getLevel(candidate.dimension());
            if (dimLevel == null) continue;
            var chunk = dimLevel.getChunkSource().getChunkNow(candidate.pos().getX() >> 4, candidate.pos().getZ() >> 4);
            if (chunk == null) continue;
            var be = chunk.getBlockEntity(candidate.pos());
            if (be instanceof DimensionalEntangledLinkBlockEntity link) link.syncChunkAnchor();
            else if (be instanceof SpatialAnchorBlockEntity anchor) anchor.syncChunkAnchor();
            else if (be instanceof WirelessAccessPointBlockEntity ap) ap.syncChunkAnchor();
            else if (be instanceof MachineBlockEntity machine) machine.syncChunkAnchor();
            else if (be instanceof QuantumDeviceBlockEntity device) device.syncChunkAnchor();
            else {
                synchronized (st) { st.clearWaiting(candidate); }
            }
        }
    }

    private static void releaseOwnerAll(MinecraftServer server, UUID owner) {
        var st = state(server);
        Set<PausedAnchorsSavedData.SavedAnchor> toPersist = Set.of();
        synchronized (st) {
            var keys = st.byOwner.get(owner);
            if (keys == null || keys.isEmpty()) return;
            var snapshot = Set.copyOf(keys);
            for (var key : snapshot) st.markPaused(owner, key);
            var persisted = new HashSet<PausedAnchorsSavedData.SavedAnchor>(snapshot.size());
            for (var key : snapshot) {
                persisted.add(new PausedAnchorsSavedData.SavedAnchor(key.dimension(), key.pos()));
                ServerLevel dimLevel = server.getLevel(key.dimension());
                if (dimLevel != null) releaseLocked(dimLevel, st, key);
            }
            toPersist = persisted;
        }
        var saved = PausedAnchorsSavedData.get(server);
        if (saved != null && !toPersist.isEmpty()) saved.addAll(owner, toPersist);
    }

    private static void enqueueOwnerResumes(MinecraftServer server, UUID owner) {
        var st = state(server);
        var merged = new HashSet<AnchorKey>();
        synchronized (st) {
            var active = st.byOwner.get(owner);
            if (active != null) merged.addAll(active);
            var paused = st.pausedByOwner.get(owner);
            if (paused != null) merged.addAll(paused);
        }
        var saved = PausedAnchorsSavedData.get(server);
        if (saved != null) {
            for (var entry : saved.entries(owner)) {
                merged.add(new AnchorKey(entry.dimension(), entry.pos()));
            }
        }
        if (merged.isEmpty()) return;
        synchronized (st) {
            for (var key : merged) {
                var item = new PendingResume(owner, key);
                if (st.pendingResumeSet.add(item)) st.pendingResumes.add(item);
            }
        }
    }

    private static void drainPendingResumes(MinecraftServer server, int budget) {
        var st = state(server);
        var batch = new java.util.ArrayList<PendingResume>(budget);
        synchronized (st) {
            while (batch.size() < budget && !st.pendingResumes.isEmpty()) {
                var item = st.pendingResumes.poll();
                if (item != null) {
                    st.pendingResumeSet.remove(item);
                    batch.add(item);
                }
            }
        }
        if (batch.isEmpty()) return;
        var saved = PausedAnchorsSavedData.get(server);
        for (var item : batch) {
            UUID owner = item.owner();
            AnchorKey key = item.key();
            if (ChunkLoadingConfig.onlyWhileOwnerOnline() && server.getPlayerList().getPlayer(owner) == null) {
                continue;
            }
            ServerLevel level = server.getLevel(key.dimension());
            if (level == null) continue;
            // Reload a paused anchor's own chunk safely in bounded per-tick slices so login never stalls the server.
            var chunk = level.getChunk(key.pos().getX() >> 4, key.pos().getZ() >> 4);
            var be = chunk.getBlockEntity(key.pos());
            if (be instanceof SpatialAnchorBlockEntity anchor) anchor.syncChunkAnchor();
            else if (be instanceof DimensionalEntangledLinkBlockEntity link) link.syncChunkAnchor();
            else if (be instanceof WirelessAccessPointBlockEntity ap) ap.syncChunkAnchor();
            else if (be instanceof MachineBlockEntity machine) machine.syncChunkAnchor();
            else if (be instanceof QuantumDeviceBlockEntity device) device.syncChunkAnchor();
            else if (saved != null) saved.remove(owner, key.dimension(), key.pos());
            synchronized (st) {
                if (owner.equals(st.pausedOwnerByKey.get(key))) st.clearPaused(key);
            }
            if (saved != null) saved.remove(owner, key.dimension(), key.pos());
        }
    }

    private static void validateTickets(ServerLevel level, TicketHelper helper) {
        var st = state(level.getServer());
        for (var entry : helper.getBlockTickets().entrySet()) {
            BlockPos pos = entry.getKey();
            if (!ChunkLoadingConfig.enabled()) {
                helper.removeAllTickets(pos);
                continue;
            }
            var be = level.getBlockEntity(pos);
            boolean valid = false;
            UUID owner = null;
            if (be instanceof SpatialAnchorBlockEntity anchor) {
                valid = anchor.owner() != null;
                owner = anchor.owner();
            } else if (be instanceof DimensionalEntangledLinkBlockEntity link) {
                valid = link.owner() != null && link.hasAnchorUpgrade();
                owner = link.owner();
            } else if (be instanceof WirelessAccessPointBlockEntity ap) {
                valid = ap.owner() != null && ap.hasAnchorUpgrade();
                owner = ap.owner();
            } else if (be instanceof QuantumDeviceBlockEntity device) {
                owner = device.owner();
                valid = owner != null && device.hasAnchorUpgrade();
            } else if (be instanceof MachineBlockEntity machine) {
                valid = machine.networkOwner() != null && machine.hasAnchorUpgrade();
                owner = machine.networkOwner();
            }
            if (!valid || owner == null) {
                helper.removeAllTickets(pos);
                continue;
            }
            // Register restored chunks in memory so per-player quotas remain exact after restart.
            var restored = new HashSet<ChunkPos>();
            entry.getValue().normal().forEach(packed -> restored.add(ChunkPos.unpack(packed)));
            entry.getValue().naturalSpawning().forEach(packed -> restored.add(ChunkPos.unpack(packed)));
            if (restored.isEmpty()) {
                helper.removeAllTickets(pos);
                continue;
            }
            AnchorKey key = new AnchorKey(level.dimension(), pos);
            Set<ChunkPos> immutableRestored = Set.copyOf(restored);
            synchronized (st) {
                st.anchors.put(key, new AnchorEntry(owner, immutableRestored));
                st.byOwner.computeIfAbsent(owner, ignored -> new HashSet<>()).add(key);
                st.addRefCounts(owner, level.dimension(), immutableRestored);
            }
        }
    }
}
