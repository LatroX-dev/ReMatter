package dev.latrox.rematter.content;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Deterministic multi-panel Matter Monitor wall solver (1x1 up to 5x3).
 *
 * <p>Co-planar panels sharing the same facing, owner, and security mode merge into maximal
 * rectangles bounded by {@link #MAX_WIDTH} x {@link #MAX_HEIGHT}. World-anchored coordinates ensure
 * partitioning is independent of which tile triggered recomputation. Components exceeding
 * {@link #MAX_COMPONENT_NODES} fall back cleanly to fixed world-anchored {@code 5x3} buckets so
 * no panel can ever belong to two overlapping masters.
 */
public final class MatterMonitorWall {
    public static final int MAX_WIDTH = 5;
    public static final int MAX_HEIGHT = 3;
    public static final int MAX_WATCHLIST = 6;
    public static final int MAX_STORAGE_SLOT = 8;
    public static final int MAX_REMOTE_LABEL_LENGTH = 48;
    static final int MAX_COMPONENT_NODES = 64;

    /** Pure, FML-free watchlist sanitizer (max {@link #MAX_WATCHLIST} unique keys with valid ID lengths). */
    public static List<dev.latrox.rematter.chemistry.SubstanceKey> sanitizeWatchlist(
            @Nullable List<dev.latrox.rematter.chemistry.SubstanceKey> raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        var clean = new java.util.LinkedHashSet<dev.latrox.rematter.chemistry.SubstanceKey>();
        for (var key : raw) {
            if (key == null || key.id().toString().length() > CellPartitionData.MAX_ID_LENGTH) continue;
            clean.add(key);
            if (clean.size() >= MAX_WATCHLIST) break;
        }
        return clean.isEmpty() ? List.of() : List.copyOf(clean);
    }

    /** Pure, FML-free Redstone alarm signal mapping: 7 for WARN, 15 for CRIT, 0 otherwise. */
    public static int alarmStrengthFor(MatterMonitorBlockEntity.AlertLevel alert) {
        return switch (alert) {
            case WARN -> 7;
            case CRIT -> 15;
            default -> 0;
        };
    }

    /**
     * Scales an overflowing {@code (items, capacity)} pair down into 63-bit signed {@code long}
     * while guaranteeing that {@link #safePercent(long, long)} on the scaled pair equals the exact
     * arbitrary-precision floor percentage {@code floor(items * 100 / capacity)} (P2-06 / P2-07).
     */
    public static long[] scaleOverflowingRatio(java.math.BigInteger exactItems, java.math.BigInteger exactCap) {
        if (exactCap.signum() <= 0) return new long[]{0L, 0L};
        java.math.BigInteger clampedItems = exactItems.signum() < 0 ? java.math.BigInteger.ZERO : exactItems;
        java.math.BigInteger cap = exactCap.compareTo(clampedItems) < 0 ? clampedItems : exactCap;
        int exactPct = clampedItems.multiply(java.math.BigInteger.valueOf(100L)).divide(cap).intValue();
        int shift = Math.max(0, cap.bitLength() - 62);
        long finalCap = Math.max(1L, cap.shiftRight(shift).longValue());
        long finalItems = Math.min(finalCap, clampedItems.shiftRight(shift).longValue());
        while (safePercent(finalItems, finalCap) > exactPct && finalItems > 0L) {
            finalItems--;
        }
        while (safePercent(finalItems, finalCap) < exactPct && finalItems < finalCap) {
            finalItems++;
        }
        if (clampedItems.compareTo(cap) < 0 && finalItems >= finalCap) {
            finalItems = Math.max(0L, finalCap - 1L);
        }
        if (clampedItems.signum() > 0 && finalItems == 0L) {
            finalItems = 1L;
        }
        return new long[]{finalItems, finalCap};
    }

    /** Overflow-safe integer percentage [0..100] even when amount or capacity approaches {@link Long#MAX_VALUE}. */
    public static int safePercent(long amount, long capacity) {
        if (capacity <= 0L || amount <= 0L) return 0;
        if (amount >= capacity) return 100;
        if (amount <= Long.MAX_VALUE / 100L) {
            return (int) Math.clamp((amount * 100L) / capacity, 0L, 100L);
        }
        return java.math.BigInteger.valueOf(amount)
                .multiply(java.math.BigInteger.valueOf(100L))
                .divide(java.math.BigInteger.valueOf(capacity))
                .intValue();
    }

    public record GridCoord(int col, int row) {}

    public record GridSize(int width, int height) {
        public GridSize {
            width = Math.clamp(width, 1, MAX_WIDTH);
            height = Math.clamp(height, 1, MAX_HEIGHT);
        }
    }

    public record WallRect(int minCol, int minRow, int width, int height) {
        public int area() { return width * height; }
        public boolean contains(int col, int row) {
            return col >= minCol && col < minCol + width && row >= minRow && row < minRow + height;
        }
    }

    private MatterMonitorWall() {}

    /** Viewer-right direction along the monitor screen (text reading direction +X). */
    public static Direction wallRight(Direction facing) {
        return facing.getCounterClockWise();
    }

    /** Viewer-left direction along the monitor screen (-X). */
    public static Direction wallLeft(Direction facing) {
        return facing.getClockWise();
    }

    /** World-anchored horizontal column coordinate along {@code wallRight(facing)}. */
    public static int worldCol(BlockPos pos, Direction facing) {
        Direction right = wallRight(facing);
        return pos.getX() * right.getStepX() + pos.getZ() * right.getStepZ();
    }

    /**
     * Pure deterministic maximal-rectangle partitioner over 2D wall-plane coordinates.
     * Always partitions every input coordinate into disjoint full rectangles of size at most
     * {@code MAX_WIDTH x MAX_HEIGHT}, prioritizing largest area (tie-breaking wider, then taller).
     */
    public static List<WallRect> partitionRectangles(Set<GridCoord> cells) {
        return partitionRectangles(cells, Map.of());
    }

    /**
     * Two-pass deterministic partitioner honoring player-defined {@code W x H} grid limits:
     * Pass 1 partitions explicitly sized bottom-left anchors in deterministic {@code (row, col)} order,
     * capping each anchor's rectangle at its configured {@code W x H} without absorbing any other explicit anchor.
     * Pass 2 partitions all remaining {@code Auto} tiles into maximal rectangles up to {@code 5 x 3}.
     */
    public static List<WallRect> partitionRectangles(Set<GridCoord> cells, Map<GridCoord, GridSize> explicitAnchors) {
        if (cells.isEmpty()) return List.of();
        var remaining = new HashSet<>(cells);
        var result = new ArrayList<WallRect>();

        if (explicitAnchors != null && !explicitAnchors.isEmpty()) {
            var anchors = new ArrayList<GridCoord>();
            for (var c : explicitAnchors.keySet()) {
                if (remaining.contains(c)) anchors.add(c);
            }
            anchors.sort(Comparator.comparingInt(GridCoord::row).thenComparingInt(GridCoord::col));
            for (var anchor : anchors) {
                if (!remaining.contains(anchor)) continue;
                GridSize limit = explicitAnchors.get(anchor);
                if (limit == null) continue;
                int maxW = Math.clamp(limit.width(), 1, MAX_WIDTH);
                int maxH = Math.clamp(limit.height(), 1, MAX_HEIGHT);
                WallRect best = new WallRect(anchor.col(), anchor.row(), 1, 1);
                for (int w = 1; w <= maxW; w++) {
                    GridCoord edge = new GridCoord(anchor.col() + w - 1, anchor.row());
                    if (!remaining.contains(edge) || (!edge.equals(anchor) && explicitAnchors.containsKey(edge))) break;
                    for (int h = 1; h <= maxH; h++) {
                        if (!allPresentForExplicitAnchor(remaining, explicitAnchors, anchor, w, h)) break;
                        int area = w * h;
                        if (area > best.area() || (area == best.area() && w > best.width())) {
                            best = new WallRect(anchor.col(), anchor.row(), w, h);
                        }
                    }
                }
                result.add(best);
                for (int dx = 0; dx < best.width(); dx++) {
                    for (int dy = 0; dy < best.height(); dy++) {
                        remaining.remove(new GridCoord(best.minCol() + dx, best.minRow() + dy));
                    }
                }
            }
        }

        if (!remaining.isEmpty()) {
            var ordered = new ArrayList<>(remaining);
            ordered.sort(Comparator.comparingInt(GridCoord::row).thenComparingInt(GridCoord::col));
            for (var anchor : ordered) {
                if (!remaining.contains(anchor)) continue;
                WallRect best = new WallRect(anchor.col(), anchor.row(), 1, 1);
                for (int w = 1; w <= MAX_WIDTH; w++) {
                    if (!remaining.contains(new GridCoord(anchor.col() + w - 1, anchor.row()))) break;
                    for (int h = 1; h <= MAX_HEIGHT; h++) {
                        if (!allPresent(remaining, anchor.col(), anchor.row(), w, h)) break;
                        int area = w * h;
                        if (area > best.area() || (area == best.area() && w > best.width())) {
                            best = new WallRect(anchor.col(), anchor.row(), w, h);
                        }
                    }
                }
                result.add(best);
                for (int dx = 0; dx < best.width(); dx++) {
                    for (int dy = 0; dy < best.height(); dy++) {
                        remaining.remove(new GridCoord(best.minCol() + dx, best.minRow() + dy));
                    }
                }
            }
        }
        return result;
    }

    private static boolean allPresentForExplicitAnchor(Set<GridCoord> remaining,
                                                       Map<GridCoord, GridSize> explicitAnchors,
                                                       GridCoord anchor, int w, int h) {
        for (int dx = 0; dx < w; dx++) {
            for (int dy = 0; dy < h; dy++) {
                var c = new GridCoord(anchor.col() + dx, anchor.row() + dy);
                if (!remaining.contains(c)) return false;
                if (!c.equals(anchor) && explicitAnchors.containsKey(c)) return false;
            }
        }
        return true;
    }

    private static boolean allPresent(Set<GridCoord> set, int minCol, int minRow, int w, int h) {
        for (int dx = 0; dx < w; dx++) {
            for (int dy = 0; dy < h; dy++) {
                if (!set.contains(new GridCoord(minCol + dx, minRow + dy))) return false;
            }
        }
        return true;
    }

    /**
     * Recomputes all multi-panel walls reachable on the {@code facing} plane touching {@code origin}
     * or its 4 co-planar neighbors (safe to call after placement, removal, rotation, or security changes).
     * Never force-loads unloaded chunks.
     */
    public static void recomputeAround(ServerLevel level, BlockPos origin, Direction facing) {
        if (!facing.getAxis().isHorizontal()) return;
        Direction right = wallRight(facing);
        Direction left = wallLeft(facing);
        BlockPos[] seeds = {
                origin,
                origin.relative(right),
                origin.relative(left),
                origin.above(),
                origin.below()
        };
        var visitedComponents = new HashSet<BlockPos>();
        for (var seed : seeds) {
            if (visitedComponents.contains(seed)) continue;
            var seedMonitor = liveMonitor(level, seed, facing);
            if (seedMonitor == null) continue;
            recomputeComponent(level, seedMonitor, facing, visitedComponents);
        }
    }

    private static @Nullable MatterMonitorBlockEntity liveMonitor(ServerLevel level, BlockPos pos, Direction facing) {
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return null;
        BlockState state = chunk.getBlockState(pos);
        if (!(state.getBlock() instanceof MatterMonitorBlock) || state.getValue(MatterMonitorBlock.FACING) != facing) {
            return null;
        }
        return chunk.getBlockEntity(pos) instanceof MatterMonitorBlockEntity m && !m.isRemoved() ? m : null;
    }

    /** Read-only preview of the final wall master, tile set, and full repartitioned footprint after a link/security/owner change (P2-03). */
    public record PredictedWall(BlockPos masterPos, List<BlockPos> positions, List<BlockPos> affectedComponent) {}

    public static PredictedWall previewWallAfterPaste(ServerLevel level, MatterMonitorBlockEntity clicked,
                                                      @Nullable MatterMonitorBlockEntity currentMaster,
                                                      boolean plannedLinked,
                                                      @Nullable UUID plannedOwner,
                                                      SecurityMode plannedSecurity,
                                                      boolean wallScopeSecurityChange) {
        var baseOpts = currentMaster != null ? currentMaster.options() : clicked.options();
        return previewWallAfterPaste(level, clicked, currentMaster, plannedLinked, plannedOwner,
                plannedSecurity, wallScopeSecurityChange, baseOpts.gridWidth(), baseOpts.gridHeight(), false);
    }

    public static PredictedWall previewWallAfterPaste(ServerLevel level, MatterMonitorBlockEntity clicked,
                                                      @Nullable MatterMonitorBlockEntity currentMaster,
                                                      boolean plannedLinked,
                                                      @Nullable UUID plannedOwner,
                                                      SecurityMode plannedSecurity,
                                                      boolean wallScopeSecurityChange,
                                                      int plannedGridWidth, int plannedGridHeight,
                                                      boolean changeGrid) {
        BlockPos basePos = clicked.getBlockPos();
        BlockState state = clicked.getBlockState();
        if (clicked.locked() || !(state.getBlock() instanceof MatterMonitorBlock)) {
            return new PredictedWall(basePos, List.of(basePos), List.of(basePos));
        }
        int normGridW = (plannedGridWidth <= 0 || plannedGridHeight <= 0) ? 0 : Math.clamp(plannedGridWidth, 1, MAX_WIDTH);
        int normGridH = (plannedGridWidth <= 0 || plannedGridHeight <= 0) ? 0 : Math.clamp(plannedGridHeight, 1, MAX_HEIGHT);
        Direction facing = state.getValue(MatterMonitorBlock.FACING);
        Direction right = wallRight(facing);
        Direction left = wallLeft(facing);
        Set<MatterMonitorBlockEntity> sameWallTiles = currentMaster != null
                ? Set.copyOf(MonitorWallMembers.loadedMembers(currentMaster)) : Set.of(clicked);
        MatterMonitorBlockEntity gridTarget = (!plannedLinked || !clicked.wallLinked() || currentMaster == null)
                ? clicked : currentMaster;
        boolean claimingUnowned = currentMaster != null && currentMaster.owner() == null && plannedOwner != null;
        boolean linkChanged = clicked.wallLinked() != plannedLinked;
        boolean gridChanged = changeGrid && (gridTarget.options().gridWidth() != normGridW || gridTarget.options().gridHeight() != normGridH);
        boolean securityChanged = currentMaster != null && currentMaster.securityMode() != plannedSecurity;
        boolean willRecompute = linkChanged || (plannedLinked && gridChanged)
                || (clicked.wallLinked() && (claimingUnowned || (wallScopeSecurityChange && securityChanged)));

        // Effective post-mutation compatibility attributes for any loaded tile on this wall plane.
        java.util.function.Function<MatterMonitorBlockEntity, Boolean> effLinkedFn = m ->
                m == clicked ? plannedLinked : m.wallLinked();
        java.util.function.Function<MatterMonitorBlockEntity, @Nullable UUID> effOwnerFn = m ->
                (claimingUnowned && sameWallTiles.contains(m) && m.owner() == null) ? plannedOwner : m.owner();
        java.util.function.Function<MatterMonitorBlockEntity, SecurityMode> effSecFn = m ->
                (m == clicked || (wallScopeSecurityChange && sameWallTiles.contains(m)))
                        ? plannedSecurity : m.securityMode();
        java.util.function.Function<MatterMonitorBlockEntity, @Nullable GridSize> effGridFn = m -> {
            if (changeGrid && m == gridTarget) {
                return normGridW > 0 && normGridH > 0 ? new GridSize(normGridW, normGridH) : null;
            }
            var o = m.options();
            return o.hasExplicitGrid() ? new GridSize(o.gridWidth(), o.gridHeight()) : null;
        };

        java.util.function.BiPredicate<MatterMonitorBlockEntity, MatterMonitorBlockEntity> effCompatible = (a, b) ->
                !a.locked() && !b.locked()
                        && effLinkedFn.apply(a) && effLinkedFn.apply(b)
                        && effSecFn.apply(a) == effSecFn.apply(b)
                        && Objects.equals(effOwnerFn.apply(a), effOwnerFn.apply(b));

        var allAffected = new HashSet<BlockPos>();
        allAffected.add(basePos);
        if (willRecompute) {
            // Mirror the EXACT recomputeAround(level, origin, facing) call origins that the real mutation executes,
            // with an independent visited set per call so preview and mutation visit the identical component & buckets.
            var recomputeOrigins = new java.util.LinkedHashSet<BlockPos>();
            BlockPos masterOrigin = currentMaster != null ? currentMaster.getBlockPos() : basePos;
            boolean detachingToSolo = linkChanged && !plannedLinked;
            if (detachingToSolo) {
                recomputeOrigins.add(basePos);
            } else {
                if (wallScopeSecurityChange && securityChanged && clicked.wallLinked()) {
                    recomputeOrigins.add(masterOrigin);
                }
                if (linkChanged) {
                    recomputeOrigins.add(basePos);
                } else if ((claimingUnowned || gridChanged) && clicked.wallLinked()) {
                    recomputeOrigins.add(gridTarget.getBlockPos());
                }
            }
            for (BlockPos origin : recomputeOrigins) {
                BlockPos[] seeds = {
                        origin,
                        origin.relative(right),
                        origin.relative(left),
                        origin.above(),
                        origin.below()
                };
                var visited = new HashSet<BlockPos>();
                for (BlockPos seedPos : seeds) {
                    if (visited.contains(seedPos)) continue;
                    var seedMon = liveMonitor(level, seedPos, facing);
                    if (seedMon == null) continue;
                    collectAffectedComponentReadOnly(level, seedMon, facing, effCompatible, visited, allAffected);
                }
            }
        }

        if (!plannedLinked) {
            return new PredictedWall(basePos, List.of(basePos), List.copyOf(allAffected));
        }

        BlockPos anchorPos = gridTarget.getBlockPos();
        var coordToPos = new HashMap<GridCoord, BlockPos>();
        var coordToEntity = new HashMap<GridCoord, MatterMonitorBlockEntity>();
        var queue = new ArrayDeque<GridCoord>();
        var startCoord = new GridCoord(worldCol(anchorPos, facing), anchorPos.getY());
        coordToPos.put(startCoord, anchorPos);
        coordToEntity.put(startCoord, gridTarget);
        queue.add(startCoord);
        boolean truncated = false;
        int[][] deltas = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            var cur = queue.poll();
            BlockPos curPos = coordToPos.get(cur);
            for (int[] d : deltas) {
                var nextCoord = new GridCoord(cur.col() + d[0], cur.row() + d[1]);
                if (coordToPos.containsKey(nextCoord)) continue;
                BlockPos nextPos = d[0] == 1 ? curPos.relative(right)
                        : d[0] == -1 ? curPos.relative(left)
                        : d[1] == 1 ? curPos.above() : curPos.below();
                var neighbor = liveMonitor(level, nextPos, facing);
                if (neighbor == null || !effCompatible.test(gridTarget, neighbor)) continue;
                if (coordToPos.size() >= MAX_COMPONENT_NODES) {
                    truncated = true;
                    continue;
                }
                coordToPos.put(nextCoord, nextPos);
                coordToEntity.put(nextCoord, neighbor);
                queue.add(nextCoord);
            }
        }
        Map<GridCoord, BlockPos> activeMap = coordToPos;
        Map<GridCoord, MatterMonitorBlockEntity> activeEntities = coordToEntity;
        if (truncated) {
            int bCol = Math.floorDiv(startCoord.col(), MAX_WIDTH);
            int bRow = Math.floorDiv(startCoord.row(), MAX_HEIGHT);
            int minCol = bCol * MAX_WIDTH, maxCol = minCol + MAX_WIDTH - 1;
            int minRow = bRow * MAX_HEIGHT, maxRow = minRow + MAX_HEIGHT - 1;
            var bucketMap = new HashMap<GridCoord, BlockPos>();
            var bucketEntities = new HashMap<GridCoord, MatterMonitorBlockEntity>();
            var bq = new ArrayDeque<GridCoord>();
            bucketMap.put(startCoord, anchorPos);
            bucketEntities.put(startCoord, gridTarget);
            bq.add(startCoord);
            while (!bq.isEmpty()) {
                var cur = bq.poll();
                for (int[] d : deltas) {
                    var nc = new GridCoord(cur.col() + d[0], cur.row() + d[1]);
                    if (nc.col() < minCol || nc.col() > maxCol || nc.row() < minRow || nc.row() > maxRow) continue;
                    if (bucketMap.containsKey(nc)) continue;
                    BlockPos np = posAtWorldCoord(anchorPos, facing, nc.col(), nc.row());
                    var nm = liveMonitor(level, np, facing);
                    if (nm != null && effCompatible.test(gridTarget, nm)) {
                        bucketMap.put(nc, np);
                        bucketEntities.put(nc, nm);
                        bq.add(nc);
                    }
                }
            }
            activeMap = bucketMap;
            activeEntities = bucketEntities;
        }
        if (willRecompute) {
            allAffected.addAll(activeMap.values());
        }
        List<BlockPos> affected = List.copyOf(allAffected);
        var explicitAnchors = new HashMap<GridCoord, GridSize>();
        for (var e : activeEntities.entrySet()) {
            GridSize gs = effGridFn.apply(e.getValue());
            if (gs != null) explicitAnchors.put(e.getKey(), gs);
        }
        for (var rect : partitionRectangles(activeMap.keySet(), explicitAnchors)) {
            if (startCoord.col() >= rect.minCol() && startCoord.col() < rect.minCol() + rect.width()
                    && startCoord.row() >= rect.minRow() && startCoord.row() < rect.minRow() + rect.height()) {
                BlockPos masterPos = activeMap.get(new GridCoord(rect.minCol(), rect.minRow()));
                var list = new ArrayList<BlockPos>(rect.width() * rect.height());
                for (int dx = 0; dx < rect.width(); dx++) {
                    for (int dy = 0; dy < rect.height(); dy++) {
                        BlockPos p = activeMap.get(new GridCoord(rect.minCol() + dx, rect.minRow() + dy));
                        if (p != null) list.add(p);
                    }
                }
                return new PredictedWall(masterPos != null ? masterPos : anchorPos, List.copyOf(list), affected);
            }
        }
        return new PredictedWall(anchorPos, List.of(anchorPos), affected);
    }

    /** Read-only counterpart of {@link #recomputeComponent} collecting every tile whose wall geometry may be rewritten. */
    private static void collectAffectedComponentReadOnly(
            ServerLevel level,
            MatterMonitorBlockEntity seed,
            Direction facing,
            java.util.function.BiPredicate<MatterMonitorBlockEntity, MatterMonitorBlockEntity> effCompatible,
            Set<BlockPos> globalVisited,
            Set<BlockPos> outAffected) {
        Direction right = wallRight(facing);
        Direction left = wallLeft(facing);
        BlockPos basePos = seed.getBlockPos();
        var coordToPos = new HashMap<GridCoord, BlockPos>();
        var queue = new ArrayDeque<GridCoord>();
        var startCoord = new GridCoord(worldCol(basePos, facing), basePos.getY());
        coordToPos.put(startCoord, basePos);
        queue.add(startCoord);
        boolean truncated = false;
        var extraFrontier = new ArrayList<GridCoord>();
        int[][] deltas = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            var cur = queue.poll();
            BlockPos curPos = coordToPos.get(cur);
            for (int[] d : deltas) {
                var nextCoord = new GridCoord(cur.col() + d[0], cur.row() + d[1]);
                if (coordToPos.containsKey(nextCoord)) continue;
                BlockPos nextPos = d[0] == 1 ? curPos.relative(right)
                        : d[0] == -1 ? curPos.relative(left)
                        : d[1] == 1 ? curPos.above() : curPos.below();
                var neighbor = liveMonitor(level, nextPos, facing);
                if (neighbor == null || !effCompatible.test(seed, neighbor)) continue;
                if (coordToPos.size() >= MAX_COMPONENT_NODES) {
                    truncated = true;
                    extraFrontier.add(nextCoord);
                    continue;
                }
                coordToPos.put(nextCoord, nextPos);
                queue.add(nextCoord);
            }
        }
        globalVisited.addAll(coordToPos.values());
        outAffected.addAll(coordToPos.values());
        if (!truncated) return;

        var bucketSeeds = new HashMap<BucketKey, Set<GridCoord>>();
        var pendingBuckets = new ArrayDeque<BucketKey>();
        var pendingSet = new HashSet<BucketKey>();
        var reconciled = new HashSet<GridCoord>();
        java.util.function.Consumer<GridCoord> enqueueSeed = c -> {
            if (reconciled.contains(c)) return;
            var key = new BucketKey(Math.floorDiv(c.col(), MAX_WIDTH), Math.floorDiv(c.row(), MAX_HEIGHT));
            if (bucketSeeds.computeIfAbsent(key, k -> new HashSet<>()).add(c) && pendingSet.add(key)) {
                pendingBuckets.addLast(key);
            }
        };
        for (var c : coordToPos.keySet()) enqueueSeed.accept(c);
        for (var c : extraFrontier) enqueueSeed.accept(c);
        while (!pendingBuckets.isEmpty()) {
            BucketKey bucket = pendingBuckets.poll();
            pendingSet.remove(bucket);
            Set<GridCoord> seeds = bucketSeeds.get(bucket);
            if (seeds == null || seeds.isEmpty()) continue;
            int minCol = bucket.bCol() * MAX_WIDTH, maxCol = minCol + MAX_WIDTH - 1;
            int minRow = bucket.bRow() * MAX_HEIGHT, maxRow = minRow + MAX_HEIGHT - 1;
            var bucketCoords = new HashMap<GridCoord, MatterMonitorBlockEntity>();
            var newly = new ArrayList<GridCoord>();
            var bq = new ArrayDeque<GridCoord>();
            for (var sc : seeds) {
                if (bucketCoords.containsKey(sc)) continue;
                BlockPos sp = posAtWorldCoord(basePos, facing, sc.col(), sc.row());
                var sm = liveMonitor(level, sp, facing);
                if (sm != null && effCompatible.test(seed, sm)) {
                    bucketCoords.put(sc, sm);
                    globalVisited.add(sp);
                    outAffected.add(sp);
                    if (reconciled.add(sc)) newly.add(sc);
                    bq.add(sc);
                }
            }
            while (!bq.isEmpty()) {
                var cur = bq.poll();
                for (int[] d : deltas) {
                    int nc = cur.col() + d[0], nr = cur.row() + d[1];
                    if (nc < minCol || nc > maxCol || nr < minRow || nr > maxRow) continue;
                    var nextCoord = new GridCoord(nc, nr);
                    if (bucketCoords.containsKey(nextCoord)) continue;
                    BlockPos np = posAtWorldCoord(basePos, facing, nc, nr);
                    var nm = liveMonitor(level, np, facing);
                    if (nm != null && effCompatible.test(seed, nm)) {
                        bucketCoords.put(nextCoord, nm);
                        globalVisited.add(np);
                        outAffected.add(np);
                        if (reconciled.add(nextCoord)) newly.add(nextCoord);
                        bq.add(nextCoord);
                    }
                }
            }
            for (var c : newly) {
                MatterMonitorBlockEntity tile = bucketCoords.get(c);
                if (tile == null) continue;
                int priorW = Math.clamp(tile.wallWidth(), 1, MAX_WIDTH);
                int priorH = Math.clamp(tile.wallHeight(), 1, MAX_HEIGHT);
                if (priorW <= 1 && priorH <= 1) continue;
                int priorMinCol = c.col() - Math.clamp(tile.masterOffsetX(), 0, priorW - 1);
                int priorMinRow = c.row() - Math.clamp(tile.masterOffsetY(), 0, priorH - 1);
                for (int pdx = 0; pdx < priorW; pdx++) {
                    for (int pdy = 0; pdy < priorH; pdy++) {
                        int pc = priorMinCol + pdx, pr = priorMinRow + pdy;
                        if (pc >= minCol && pc <= maxCol && pr >= minRow && pr <= maxRow) continue;
                        BlockPos extPos = posAtWorldCoord(basePos, facing, pc, pr);
                        var extMon = liveMonitor(level, extPos, facing);
                        if (extMon != null && effCompatible.test(seed, extMon)) {
                            enqueueSeed.accept(new GridCoord(pc, pr));
                        }
                    }
                }
            }
        }
    }

    private static boolean compatible(MatterMonitorBlockEntity a, MatterMonitorBlockEntity b) {
        return !a.locked() && !b.locked()
                && a.wallLinked() && b.wallLinked()
                && a.securityMode() == b.securityMode()
                && Objects.equals(a.owner(), b.owner());
    }

    private record BucketKey(int bCol, int bRow) {}

    private static BlockPos posAtWorldCoord(BlockPos planeRef, Direction facing, int col, int row) {
        int refCol = worldCol(planeRef, facing);
        int deltaCol = col - refCol;
        Direction right = wallRight(facing);
        return new BlockPos(
                planeRef.getX() + right.getStepX() * deltaCol,
                row,
                planeRef.getZ() + right.getStepZ() * deltaCol);
    }

    private static void recomputeComponent(ServerLevel level, MatterMonitorBlockEntity seed,
                                           Direction facing, Set<BlockPos> globalVisited) {
        Direction right = wallRight(facing);
        Direction left = wallLeft(facing);
        BlockPos basePos = seed.getBlockPos();

        var coordToPos = new HashMap<GridCoord, BlockPos>();
        var posToEntity = new HashMap<BlockPos, MatterMonitorBlockEntity>();
        var queue = new ArrayDeque<GridCoord>();
        var startCoord = new GridCoord(worldCol(basePos, facing), basePos.getY());
        coordToPos.put(startCoord, basePos);
        posToEntity.put(basePos, seed);
        queue.add(startCoord);

        boolean truncated = false;
        var extraFrontierCoords = new ArrayList<GridCoord>();
        int[][] deltas = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            var cur = queue.poll();
            BlockPos curPos = coordToPos.get(cur);
            for (int[] d : deltas) {
                var nextCoord = new GridCoord(cur.col() + d[0], cur.row() + d[1]);
                if (coordToPos.containsKey(nextCoord)) continue;
                BlockPos nextPos = d[0] == 1 ? curPos.relative(right)
                        : d[0] == -1 ? curPos.relative(left)
                        : d[1] == 1 ? curPos.above() : curPos.below();
                var neighbor = liveMonitor(level, nextPos, facing);
                if (neighbor == null || !compatible(seed, neighbor)) continue;
                if (posToEntity.size() >= MAX_COMPONENT_NODES) {
                    truncated = true;
                    extraFrontierCoords.add(nextCoord);
                    continue;
                }
                coordToPos.put(nextCoord, nextPos);
                posToEntity.put(nextPos, neighbor);
                queue.add(nextCoord);
            }
        }
        globalVisited.addAll(posToEntity.keySet());

        if (!truncated) {
            applyPartition(level, coordToPos, posToEntity);
            return;
        }

        // Oversized component (> MAX_COMPONENT_NODES): partition strictly inside world-anchored MAX_WIDTH x MAX_HEIGHT buckets,
        // seeding each bucket's local BFS ONLY from tiles proven to belong to this connected component (coordToPos U extraFrontierCoords)
        // so unrelated disconnected walls sharing the same 5x3 grid cell are never grabbed or split (P1-02).
        // Whenever a collected tile's PRIOR wall rectangle spilled across a bucket boundary, enqueue that adjacent bucket too
        // BEFORE mutating geometry so bridging two pre-existing walls never leaves an old overlapping master or orphaned slave.
        var bucketSeeds = new HashMap<BucketKey, Set<GridCoord>>();
        var pendingBuckets = new ArrayDeque<BucketKey>();
        var pendingSet = new HashSet<BucketKey>();
        var reconciledCoords = new HashSet<GridCoord>();
        java.util.function.Consumer<GridCoord> enqueueSeed = c -> {
            if (reconciledCoords.contains(c)) return;
            var key = new BucketKey(Math.floorDiv(c.col(), MAX_WIDTH), Math.floorDiv(c.row(), MAX_HEIGHT));
            if (bucketSeeds.computeIfAbsent(key, k -> new HashSet<>()).add(c) && pendingSet.add(key)) {
                pendingBuckets.addLast(key);
            }
        };
        for (var c : coordToPos.keySet()) enqueueSeed.accept(c);
        for (var c : extraFrontierCoords) enqueueSeed.accept(c);

        while (!pendingBuckets.isEmpty()) {
            BucketKey bucket = pendingBuckets.poll();
            pendingSet.remove(bucket);
            Set<GridCoord> seedsForBucket = bucketSeeds.get(bucket);
            if (seedsForBucket == null || seedsForBucket.isEmpty()) continue;

            int minCol = bucket.bCol() * MAX_WIDTH;
            int minRow = bucket.bRow() * MAX_HEIGHT;
            int maxCol = minCol + MAX_WIDTH - 1;
            int maxRow = minRow + MAX_HEIGHT - 1;
            var bucketCoords = new HashMap<GridCoord, BlockPos>();
            var bucketEntities = new HashMap<BlockPos, MatterMonitorBlockEntity>();
            var newlyDiscovered = new ArrayList<GridCoord>();
            var bucketQueue = new ArrayDeque<GridCoord>();
            for (var seedCoord : seedsForBucket) {
                if (bucketCoords.containsKey(seedCoord)) continue;
                BlockPos sp = posAtWorldCoord(basePos, facing, seedCoord.col(), seedCoord.row());
                var sm = liveMonitor(level, sp, facing);
                if (sm != null && compatible(seed, sm)) {
                    bucketCoords.put(seedCoord, sp);
                    bucketEntities.put(sp, sm);
                    globalVisited.add(sp);
                    if (reconciledCoords.add(seedCoord)) newlyDiscovered.add(seedCoord);
                    bucketQueue.add(seedCoord);
                }
            }
            while (!bucketQueue.isEmpty()) {
                var cur = bucketQueue.poll();
                for (int[] d : deltas) {
                    int nc = cur.col() + d[0];
                    int nr = cur.row() + d[1];
                    if (nc < minCol || nc > maxCol || nr < minRow || nr > maxRow) continue;
                    var nextCoord = new GridCoord(nc, nr);
                    if (bucketCoords.containsKey(nextCoord)) continue;
                    BlockPos np = posAtWorldCoord(basePos, facing, nc, nr);
                    var nm = liveMonitor(level, np, facing);
                    if (nm != null && compatible(seed, nm)) {
                        bucketCoords.put(nextCoord, np);
                        bucketEntities.put(np, nm);
                        globalVisited.add(np);
                        if (reconciledCoords.add(nextCoord)) newlyDiscovered.add(nextCoord);
                        bucketQueue.add(nextCoord);
                    }
                }
            }
            if (bucketCoords.isEmpty() || newlyDiscovered.isEmpty()) continue;
            seedsForBucket.addAll(bucketCoords.keySet());

            // Before mutating any tile in this bucket, inspect every newly discovered tile's PRIOR rectangle so any pre-existing wall
            // spanning outside this bucket gets its external tiles enqueued for clean bucket-aligned reconciliation.
            for (var c : newlyDiscovered) {
                MatterMonitorBlockEntity tile = bucketEntities.get(bucketCoords.get(c));
                if (tile == null) continue;
                int priorW = Math.clamp(tile.wallWidth(), 1, MAX_WIDTH);
                int priorH = Math.clamp(tile.wallHeight(), 1, MAX_HEIGHT);
                if (priorW <= 1 && priorH <= 1) continue;
                int priorMinCol = c.col() - Math.clamp(tile.masterOffsetX(), 0, priorW - 1);
                int priorMinRow = c.row() - Math.clamp(tile.masterOffsetY(), 0, priorH - 1);
                for (int pdx = 0; pdx < priorW; pdx++) {
                    for (int pdy = 0; pdy < priorH; pdy++) {
                        int pc = priorMinCol + pdx;
                        int pr = priorMinRow + pdy;
                        if (pc >= minCol && pc <= maxCol && pr >= minRow && pr <= maxRow) continue;
                        BlockPos extPos = posAtWorldCoord(basePos, facing, pc, pr);
                        var extMon = liveMonitor(level, extPos, facing);
                        if (extMon != null && compatible(seed, extMon)) {
                            enqueueSeed.accept(new GridCoord(pc, pr));
                        }
                    }
                }
            }

            applyPartition(level, bucketCoords, bucketEntities);
        }
    }

    private static void applyPartition(ServerLevel level,
                                       Map<GridCoord, BlockPos> coordToPos,
                                       Map<BlockPos, MatterMonitorBlockEntity> posToEntity) {
        // Snapshot prior master status before modifying any tile geometry so config adoption is idempotent (P2-03).
        var priorMasters = new HashSet<BlockPos>();
        for (var entry : posToEntity.entrySet()) {
            if (entry.getValue().isWallMaster()) {
                priorMasters.add(entry.getKey());
            }
        }

        var explicitAnchors = new HashMap<GridCoord, GridSize>();
        for (var entry : coordToPos.entrySet()) {
            MatterMonitorBlockEntity tile = posToEntity.get(entry.getValue());
            if (tile != null && tile.options().hasExplicitGrid()) {
                explicitAnchors.put(entry.getKey(), new GridSize(tile.options().gridWidth(), tile.options().gridHeight()));
            }
        }
        List<WallRect> rects = partitionRectangles(coordToPos.keySet(), explicitAnchors);
        for (var rect : rects) {
            BlockPos masterPos = coordToPos.get(new GridCoord(rect.minCol(), rect.minRow()));
            MatterMonitorBlockEntity master = posToEntity.get(masterPos);
            if (master == null) continue;

            // Carry settings onto a newly elected bottom-left master ONLY from a previously-master configured donor.
            if (!master.hasCustomConfig()) {
                MatterMonitorBlockEntity configuredDonor = null;
                for (int dx = 0; dx < rect.width() && configuredDonor == null; dx++) {
                    for (int dy = 0; dy < rect.height(); dy++) {
                        BlockPos memberPos = coordToPos.get(new GridCoord(rect.minCol() + dx, rect.minRow() + dy));
                        var member = posToEntity.get(memberPos);
                        if (member != null && member != master && priorMasters.contains(memberPos) && member.hasCustomConfig()) {
                            configuredDonor = member;
                            break;
                        }
                    }
                }
                if (configuredDonor != null) {
                    master.adoptConfigFrom(configuredDonor);
                }
            }

            boolean publicActive = master.securityMode() == SecurityMode.PUBLIC && master.networkReady();
            for (int dx = 0; dx < rect.width(); dx++) {
                for (int dy = 0; dy < rect.height(); dy++) {
                    BlockPos tilePos = coordToPos.get(new GridCoord(rect.minCol() + dx, rect.minRow() + dy));
                    MatterMonitorBlockEntity tile = posToEntity.get(tilePos);
                    if (tile == null) continue;
                    boolean connLeft = dx > 0;
                    boolean connRight = dx < rect.width() - 1;
                    boolean connDown = dy > 0;
                    boolean connUp = dy < rect.height() - 1;
                    if (dx != 0 || dy != 0) {
                        tile.clearSlaveConfig();
                    }
                    tile.applyWallGeometry(rect.width(), rect.height(), dx, dy);
                    var chunk = level.getChunkSource().getChunkNow(tilePos.getX() >> 4, tilePos.getZ() >> 4);
                    if (chunk == null) continue;
                    BlockState curState = chunk.getBlockState(tilePos);
                    if (curState.getBlock() instanceof MatterMonitorBlock) {
                        BlockState nextState = curState
                                .setValue(MatterMonitorBlock.UP, connUp)
                                .setValue(MatterMonitorBlock.DOWN, connDown)
                                .setValue(MatterMonitorBlock.LEFT, connLeft)
                                .setValue(MatterMonitorBlock.RIGHT, connRight)
                                .setValue(MatterMonitorBlock.ACTIVE, publicActive);
                        if (nextState != curState) {
                            level.setBlock(tilePos, nextState, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                        }
                    }
                }
            }
            master.refreshTelemetryNow();
            master.notifyWallAlarmNeighbors();
        }
    }
}
