package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.FluidPumpBlockEntity.MAX_INTAKE_DEPTH;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.MAX_SCAN_DEPTH;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.MAX_SCAN_RADIUS;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.PATH_SEGMENT_LENGTH;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.SCAN_BUDGET_PER_TICK;
import static dev.latrox.rematter.content.FluidPumpBlockEntity.TARGET_BUDGET_PER_TICK;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;

/**
 * Per-pump finite-pool search. A scan only reads loaded chunks and never writes to the
 * world or the tank. The pump must recheck the selected path after each external hook.
 */
final class PumpPoolScan {
    private final BlockPos pumpPos;
    private static final Direction[] SCAN_DIRECTIONS = Direction.values();
    private static final int SCAN_SPAN_XZ = MAX_SCAN_RADIUS * 2 + 1; // 65 (-32..+32)
    private static final int SCAN_SPAN_Y = MAX_INTAKE_DEPTH + MAX_SCAN_DEPTH; // 128 (pumpY-1 down to anchorY-64)
    private static final int SCAN_CELL_VOLUME = SCAN_SPAN_Y * SCAN_SPAN_XZ * SCAN_SPAN_XZ; // 540,800 (~67.6 KB BitSet)

    private enum ScanPhase { IDLE, LOWER_REACHABLE, MAIN_SPANNING, COMPLETE }
    private @Nullable BlockPos cachedAnchor;
    private @Nullable Fluid cachedFluid;
    private int scanMinY;
    private int scanMaxY;
    private int scanLowerMaxY;
    private ScanPhase scanPhase = ScanPhase.IDLE;
    private java.util.@Nullable BitSet scanLowerProtected;
    private @Nullable DrainPlan drainPlan;
    private int @Nullable [] scanQueueCells;
    private int @Nullable [] scanQueueDists;
    private int scanQueueHead;
    private int scanQueueTail;
    private int lastTickPathSteps;
    private int lastTickTargetPolls;
    private int lastTickScanExpansions;

    PumpPoolScan(BlockPos pumpPos) {
        this.pumpPos = pumpPos.immutable();
    }

    int pathSteps() { return lastTickPathSteps; }
    int polls() { return lastTickTargetPolls; }
    int expansions() { return lastTickScanExpansions; }

    void beginTick() {
        lastTickScanExpansions = 0;
        lastTickTargetPolls = 0;
        lastTickPathSteps = 0;
    }

    void endTick() {
        // After a pause, keep the target order but restart validation at the source.
        if (lastTickTargetPolls == 0 && drainPlan != null) drainPlan.cursor = null;
    }

    void invalidate() {
        cachedAnchor = null;
        cachedFluid = null;
        scanPhase = ScanPhase.IDLE;
        scanLowerProtected = null;
        drainPlan = null;
        scanQueueCells = null;
        scanQueueDists = null;
        scanQueueHead = 0;
        scanQueueTail = 0;
    }

    boolean advance(ServerLevel server, BlockPos intakeAnchor, Fluid fluidType) {
        if (!intakeAnchor.equals(cachedAnchor) || cachedFluid == null || !cachedFluid.isSame(fluidType)
                || (scanPhase == ScanPhase.COMPLETE && (drainPlan == null || drainPlan.empty()))) {
            startIncrementalScan(server, intakeAnchor, fluidType);
        }
        if (scanPhase != ScanPhase.COMPLETE) {
            advanceIncrementalScan(server);
        }
        return scanPhase == ScanPhase.COMPLETE;
    }

    sealed interface Selection {}
    enum Status implements Selection { WAITING, EXHAUSTED }
    record Target(BlockPos pos, BlockState state, DrainPlan plan) implements Selection {}

    Selection poll(ServerLevel server, BlockPos anchor, Fluid fluid) {
        DrainPlan plan = drainPlan;
        // Count stale entries and vetoed attempts too. Leave room for both post-hook checks.
        while (plan != null && !plan.empty()) {
            if (lastTickTargetPolls >= TARGET_BUDGET_PER_TICK || lastTickPathSteps >= PATH_SEGMENT_LENGTH) {
                return Status.WAITING;
            }
            lastTickTargetPolls++;
            BlockPos pos = posFromTargetKey(plan.peek());
            BlockPos cursor = plan.cursor == null ? pos : plan.cursor;
            plan.cursor = null;
            BlockState state = liquidSource(server, pos, fluid);
            if (state == null) {
                plan.remove();
                continue;
            }
            BlockPos checked = checkPathSegment(server, plan, cursor, anchor, fluid);
            if (checked == null) {
                invalidate();
                return Status.WAITING;
            }
            if (!checked.equals(anchor)) {
                plan.cursor = checked;
                return Status.WAITING;
            }
            plan.remove();
            return new Target(pos, state, plan);
        }
        return Status.EXHAUSTED;
    }

    boolean pathStillLive(ServerLevel server, Target target, BlockPos anchor, Fluid fluid) {
        return target.plan() == drainPlan && (target.pos().equals(anchor)
                || (liquidSource(server, anchor, fluid) != null
                && checkPathSegment(server, target.plan(), target.pos(), anchor, fluid) != null));
    }

    private int cellIndex(int x, int y, int z) {
        int ix = x - pumpPos.getX() + MAX_SCAN_RADIUS;
        int iz = z - pumpPos.getZ() + MAX_SCAN_RADIUS;
        int iy = (pumpPos.getY() - 1) - y;
        if (ix < 0 || ix >= SCAN_SPAN_XZ || iz < 0 || iz >= SCAN_SPAN_XZ || iy < 0 || iy >= SCAN_SPAN_Y) {
            return -1;
        }
        return (iy * SCAN_SPAN_XZ + ix) * SCAN_SPAN_XZ + iz;
    }

    private BlockPos posFromCell(int cell) {
        int iz = cell % SCAN_SPAN_XZ;
        int rem = cell / SCAN_SPAN_XZ;
        int ix = rem % SCAN_SPAN_XZ;
        int iy = rem / SCAN_SPAN_XZ;
        return new BlockPos(
                pumpPos.getX() + ix - MAX_SCAN_RADIUS,
                (pumpPos.getY() - 1) - iy,
                pumpPos.getZ() + iz - MAX_SCAN_RADIUS);
    }

    private long packTargetKey(int dist, int cell) {
        int iz = cell % SCAN_SPAN_XZ;
        int rem = cell / SCAN_SPAN_XZ;
        int ix = rem % SCAN_SPAN_XZ;
        int iy = rem / SCAN_SPAN_XZ;
        int dx = ix - MAX_SCAN_RADIUS;
        int dz = iz - MAX_SCAN_RADIUS;
        int distSq = dx * dx + dz * dz;
        int yRank = (SCAN_SPAN_Y - 1) - iy; // higher Y sorts first on equal BFS distance
        return (((long) dist) << 42)
                | (((long) yRank) << 35)
                | (((long) distSq) << 24)
                | (((long) ix) << 17)
                | (((long) iz) << 10);
    }

    private BlockPos posFromTargetKey(long key) {
        int yRank = (int) ((key >>> 35) & 0x7FL);
        int iy = (SCAN_SPAN_Y - 1) - yRank;
        int ix = (int) ((key >>> 17) & 0x7FL);
        int iz = (int) ((key >>> 10) & 0x7FL);
        return new BlockPos(
                pumpPos.getX() + ix - MAX_SCAN_RADIUS,
                (pumpPos.getY() - 1) - iy,
                pumpPos.getZ() + iz - MAX_SCAN_RADIUS);
    }

    private void enqueueScanNode(int cell, int dist) {
        if (scanQueueCells == null || scanQueueDists == null) {
            scanQueueCells = new int[256];
            scanQueueDists = new int[256];
            scanQueueHead = 0;
            scanQueueTail = 0;
        }
        int size = scanQueueTail - scanQueueHead;
        if (scanQueueTail >= scanQueueCells.length) {
            if (scanQueueHead > 0 && size <= scanQueueCells.length / 2) {
                System.arraycopy(scanQueueCells, scanQueueHead, scanQueueCells, 0, size);
                System.arraycopy(scanQueueDists, scanQueueHead, scanQueueDists, 0, size);
                scanQueueHead = 0;
                scanQueueTail = size;
            } else {
                int newCap = Math.max(256, scanQueueCells.length * 2);
                int[] nextC = new int[newCap];
                int[] nextD = new int[newCap];
                System.arraycopy(scanQueueCells, scanQueueHead, nextC, 0, size);
                System.arraycopy(scanQueueDists, scanQueueHead, nextD, 0, size);
                scanQueueCells = nextC;
                scanQueueDists = nextD;
                scanQueueHead = 0;
                scanQueueTail = size;
            }
        }
        scanQueueCells[scanQueueTail] = cell;
        scanQueueDists[scanQueueTail] = dist;
        scanQueueTail++;
    }

    private static @Nullable BlockState liquidSource(ServerLevel server, BlockPos pos, Fluid fluid) {
        if (!server.getWorldBorder().isWithinBounds(pos)) return null;
        var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return null;
        BlockState state = chunk.getBlockState(pos);
        FluidState fs = state.getFluidState();
        return state.getBlock() instanceof LiquidBlock && fs.isSource() && fs.getType().isSame(fluid) ? state : null;
    }

    /**
     * Walk backwards along the actual discovery tree, checking flowing bridges as well as sources.
     * The caller checks the target itself, which may already be staged for replacement after a place hook.
     * A winding channel longer than a segment retains its cursor for the next tick.
     */
    private @Nullable BlockPos checkPathSegment(ServerLevel server, DrainPlan plan, BlockPos from,
                                                BlockPos anchor, Fluid fluid) {
        var pos = from.mutable();
        for (int step = 0; step < PATH_SEGMENT_LENGTH && !pos.equals(anchor); step++) {
            lastTickPathSteps++;
            int cell = cellIndex(pos.getX(), pos.getY(), pos.getZ());
            Direction parent = plan.parent(cell);
            if (parent == null) return null;
            pos.move(parent);
            if (!server.getWorldBorder().isWithinBounds(pos)) return null;
            var chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return null;
            BlockState state = chunk.getBlockState(pos);
            if (!(state.getBlock() instanceof LiquidBlock) || !state.getFluidState().getType().isSame(fluid)) {
                return null;
            }
        }
        return pos.immutable();
    }

    /**
     * A paged max-heap orders sources as the bounded BFS finds them. No whole-lake sort, array growth
     * or copy is needed at scan completion. One byte per visited cell records the direction back to
     * the intake, with zero meaning unseen and -1 marking the root. Both stores allocate pages lazily.
     */
    private static final class DrainPlan {
        private static final int PAGE_SIZE = 1024;
        private static final int PAGE_COUNT = (SCAN_CELL_VOLUME + PAGE_SIZE - 1) / PAGE_SIZE;
        private final long[][] keys = new long[PAGE_COUNT][];
        private final byte[][] back = new byte[PAGE_COUNT][];
        private int size;
        private @Nullable BlockPos cursor;

        boolean visited(int cell) {
            byte[] page = back[cell / PAGE_SIZE];
            return page != null && page[cell % PAGE_SIZE] != 0;
        }

        void visit(int cell, @Nullable Direction parent) {
            int page = cell / PAGE_SIZE;
            if (back[page] == null) back[page] = new byte[PAGE_SIZE];
            back[page][cell % PAGE_SIZE] = (byte) (parent == null ? -1 : parent.ordinal() + 1);
        }

        @Nullable Direction parent(int cell) {
            if (cell < 0 || !visited(cell)) return null;
            int value = back[cell / PAGE_SIZE][cell % PAGE_SIZE];
            return value > 0 ? SCAN_DIRECTIONS[value - 1] : null;
        }

        boolean empty() { return size == 0; }
        long peek() { return get(0); }
        private long get(int i) { return keys[i / PAGE_SIZE][i % PAGE_SIZE]; }
        private void set(int i, long key) { keys[i / PAGE_SIZE][i % PAGE_SIZE] = key; }

        void add(long key) {
            int i = size++;
            if (i % PAGE_SIZE == 0) keys[i / PAGE_SIZE] = new long[PAGE_SIZE];
            while (i > 0) {
                int parent = (i - 1) / 2;
                if (get(parent) >= key) break;
                set(i, get(parent));
                i = parent;
            }
            set(i, key);
        }

        void remove() {
            long last = get(--size);
            int i = 0;
            while (i < size / 2) {
                int child = 2 * i + 1;
                if (child + 1 < size && get(child + 1) > get(child)) child++;
                if (get(child) <= last) break;
                set(i, get(child));
                i = child;
            }
            if (size > 0) set(i, last);
            if (size % PAGE_SIZE == 0) keys[size / PAGE_SIZE] = null;
        }
    }

    /**
     * Finds the next genuine matching {@link LiquidBlock} source strictly beneath {@code currentAnchor} along the
     * pump's vertical intake shaft within {@link #MAX_INTAKE_DEPTH}, passing only through air and non-source flowing
     * fluid (matching the pump intake). Returns {@code null} when no valid follow-up vertical anchor
     * exists (e.g. flowing fluid over stone or at depth 64/65).
     */
    @Nullable BlockPos resolveNextVerticalAnchor(ServerLevel server, BlockPos currentAnchor, Fluid fluidType) {
        int x = pumpPos.getX();
        int z = pumpPos.getZ();
        if (currentAnchor.getX() != x || currentAnchor.getZ() != z) return null;
        var chunk = server.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) return null;
        int minIntakeY = Math.max(server.getMinY(), pumpPos.getY() - MAX_INTAKE_DEPTH);
        for (int y = currentAnchor.getY() - 1; y >= minIntakeY; y--) {
            BlockPos pos = new BlockPos(x, y, z);
            if (!server.getWorldBorder().isWithinBounds(pos)) break;
            BlockState st = chunk.getBlockState(pos);
            FluidState fs = st.getFluidState();
            if (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && fs.isSource()) {
                return fs.getType().isSame(fluidType) ? pos : null;
            }
            if (st.isAir() || (st.getBlock() instanceof LiquidBlock && !fs.isEmpty() && !fs.isSource())) {
                continue;
            }
            break;
        }
        return null;
    }

    private void startIncrementalScan(ServerLevel server, BlockPos start, Fluid fluidType) {
        invalidate();
        cachedAnchor = start.immutable();
        cachedFluid = fluidType;
        scanMinY = Math.max(server.getMinY(), start.getY() - MAX_SCAN_DEPTH);
        scanMaxY = pumpPos.getY() - 1;
        var startChunk = server.getChunkSource().getChunkNow(start.getX() >> 4, start.getZ() >> 4);
        if (startChunk == null) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        BlockState startState = startChunk.getBlockState(start);
        FluidState startFs = startState.getFluidState();
        if (!(startState.getBlock() instanceof LiquidBlock)
                || startFs.isEmpty()
                || !startFs.getType().isSame(fluidType)
                || !startFs.isSource()) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        // Phase 1 (ONLY when a genuine matching follow-up source exists along the vertical intake line within MAX_INTAKE_DEPTH):
        // mark the lower region at y <= nextAnchor.y reachable from nextAnchor so upper layers drain top-down without
        // ever deferring pools that lack a valid future vertical anchor (e.g. flowing fluid over stone or depth 64/65).
        BlockPos nextAnchor = resolveNextVerticalAnchor(server, start, fluidType);
        if (nextAnchor != null) {
            int nextCell = cellIndex(nextAnchor.getX(), nextAnchor.getY(), nextAnchor.getZ());
            if (nextCell >= 0) {
                scanLowerMaxY = nextAnchor.getY();
                scanLowerProtected = new java.util.BitSet(SCAN_CELL_VOLUME);
                scanLowerProtected.set(nextCell);
                enqueueScanNode(nextCell, 0);
                scanPhase = ScanPhase.LOWER_REACHABLE;
                return;
            }
        }
        beginMainSpanningPhase(start);
    }

    private void beginMainSpanningPhase(BlockPos start) {
        scanQueueHead = 0;
        scanQueueTail = 0;
        int startCell = cellIndex(start.getX(), start.getY(), start.getZ());
        if (startCell < 0) {
            scanPhase = ScanPhase.COMPLETE;
            return;
        }
        drainPlan = new DrainPlan();
        drainPlan.visit(startCell, null);
        enqueueScanNode(startCell, 0);
        drainPlan.add(packTargetKey(0, startCell));
        scanPhase = ScanPhase.MAIN_SPANNING;
    }

    private void advanceIncrementalScan(ServerLevel server) {
        if (scanPhase == ScanPhase.COMPLETE || scanPhase == ScanPhase.IDLE
                || cachedAnchor == null || cachedFluid == null) {
            return;
        }
        BlockPos start = cachedAnchor;
        Fluid fluidType = cachedFluid;
        int maxRadiusSq = MAX_SCAN_RADIUS * MAX_SCAN_RADIUS;
        int px = pumpPos.getX();
        int pz = pumpPos.getZ();

        // Phase 1: discover fluid at y <= scanLowerMaxY reachable from nextAnchor (counted against the single tick budget).
        if (scanPhase == ScanPhase.LOWER_REACHABLE) {
            int lowerMaxY = scanLowerMaxY;
            while (lastTickScanExpansions < SCAN_BUDGET_PER_TICK && scanQueueCells != null && scanQueueHead < scanQueueTail) {
                int curCell = scanQueueCells[scanQueueHead++];
                lastTickScanExpansions++;
                BlockPos cur = posFromCell(curCell);
                for (Direction d : SCAN_DIRECTIONS) {
                    int nx = cur.getX() + d.getStepX();
                    int ny = cur.getY() + d.getStepY();
                    int nz = cur.getZ() + d.getStepZ();
                    if (ny < scanMinY || ny > lowerMaxY) continue;
                    int dx = nx - px;
                    int dz = nz - pz;
                    if (dx * dx + dz * dz > maxRadiusSq) continue;
                    int nxtCell = cellIndex(nx, ny, nz);
                    if (nxtCell < 0 || scanLowerProtected == null || scanLowerProtected.get(nxtCell)) continue;
                    var nxtChunk = server.getChunkSource().getChunkNow(nx >> 4, nz >> 4);
                    if (nxtChunk == null) continue;
                    BlockState ns = nxtChunk.getBlockState(new BlockPos(nx, ny, nz));
                    FluidState nfs = ns.getFluidState();
                    if (ns.getBlock() instanceof LiquidBlock && !nfs.isEmpty() && nfs.getType().isSame(fluidType)) {
                        scanLowerProtected.set(nxtCell);
                        enqueueScanNode(nxtCell, 0);
                    }
                }
            }
            if (scanQueueCells == null || scanQueueHead >= scanQueueTail) {
                beginMainSpanningPhase(start);
            } else {
                return;
            }
        }

        // Phase 2: BFS spanning tree from anchor avoiding lowerProtected (all remaining budget this tick).
        if (scanPhase == ScanPhase.MAIN_SPANNING) {
            while (lastTickScanExpansions < SCAN_BUDGET_PER_TICK && scanQueueCells != null && scanQueueDists != null && scanQueueHead < scanQueueTail) {
                int curCell = scanQueueCells[scanQueueHead];
                int curDist = scanQueueDists[scanQueueHead];
                scanQueueHead++;
                lastTickScanExpansions++;
                BlockPos cur = posFromCell(curCell);
                int nextDist = curDist + 1;
                for (Direction d : SCAN_DIRECTIONS) {
                    int nx = cur.getX() + d.getStepX();
                    int ny = cur.getY() + d.getStepY();
                    int nz = cur.getZ() + d.getStepZ();
                    if (ny < scanMinY || ny > scanMaxY) continue;
                    int dx = nx - px;
                    int dz = nz - pz;
                    if (dx * dx + dz * dz > maxRadiusSq) continue;
                    int nxtCell = cellIndex(nx, ny, nz);
                    if (nxtCell < 0 || drainPlan == null || drainPlan.visited(nxtCell)) continue;
                    if (scanLowerProtected != null && scanLowerProtected.get(nxtCell)) continue;
                    var nxtChunk = server.getChunkSource().getChunkNow(nx >> 4, nz >> 4);
                    if (nxtChunk == null) continue;
                    BlockState ns = nxtChunk.getBlockState(new BlockPos(nx, ny, nz));
                    FluidState nfs = ns.getFluidState();
                    if (ns.getBlock() instanceof LiquidBlock && !nfs.isEmpty() && nfs.getType().isSame(fluidType)) {
                        drainPlan.visit(nxtCell, d.getOpposite());
                        enqueueScanNode(nxtCell, nextDist);
                        if (nfs.isSource()) {
                            drainPlan.add(packTargetKey(nextDist, nxtCell));
                        }
                    }
                }
            }
            if (scanQueueCells == null || scanQueueHead >= scanQueueTail) {
                // Retain only the ordered targets and the parent directions for live path checks.
                scanLowerProtected = null;
                scanQueueCells = null;
                scanQueueDists = null;
                scanQueueHead = 0;
                scanQueueTail = 0;
                scanPhase = ScanPhase.COMPLETE;
            }
        }
    }
}
