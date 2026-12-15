package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Orders candidate ports, module mounts and matrix cells in symmetric groups. */
final class BlueprintSymmetry {
    private BlueprintSymmetry() {}

    static long cellKey(IndustrialStructure.Cell cell) {
        return IndustrialBlueprint.localCoordKey(cell.x(), cell.y(), cell.depth());
    }

    /**
     * Selects horizontal wall ports bottom-first (y = 0, then y = 1, ...) in symmetric opposite pairs,
     * keeping the front controller face clear until side and back walls on that row are used.
     */
    static List<IndustrialStructure.Cell> selectSymmetricPorts(
            List<IndustrialStructure.Cell> candidates, IndustrialStructure.Shape shape, int needed) {
        if (needed <= 0 || candidates.isEmpty()) return List.of();
        int innerW = Math.max(1, shape.width() - 2);
        int innerD = Math.max(1, shape.depth() - 2);
        int minX = -shape.controllerColumn() + 1;
        int leftWallX = -shape.controllerColumn();
        int rightWallX = leftWallX + shape.width() - 1;
        int backZ = shape.depth() - 1;
        int maxY = shape.height() - 3;

        var byKey = new java.util.HashMap<Long, IndustrialStructure.Cell>(candidates.size() * 2);
        for (var cell : candidates) byKey.put(cellKey(cell), cell);

        var chosen = new ArrayList<IndustrialStructure.Cell>(Math.min(needed, candidates.size()));
        var used = new HashSet<Long>(needed * 2);

        for (int y = 0; y <= maxY && chosen.size() < needed; y++) {
            int remaining = needed - chosen.size();
            var pairs = new ArrayList<IndustrialStructure.Cell[]>();

            // 1. Center side pair (WEST <-> EAST) at the horizontal middle of this bottom-first row.
            int midZ = 1 + innerD / 2;
            addWallPair(pairs, byKey, used, leftWallX, y, midZ, rightWallX, y, midZ);

            // 2. Back wall symmetric pairs (SOUTH) moving outward from center.
            int centerIxLow = (innerW - 1) / 2;
            int centerIxHigh = innerW / 2;
            if (centerIxLow != centerIxHigh) {
                for (int step = 0; centerIxLow - step >= 0 && centerIxHigh + step < innerW; step++) {
                    addWallPair(pairs, byKey, used,
                            minX + centerIxLow - step, y, backZ,
                            minX + centerIxHigh + step, y, backZ);
                }
            } else {
                for (int step = 1; centerIxLow - step >= 0 && centerIxLow + step < innerW; step++) {
                    addWallPair(pairs, byKey, used,
                            minX + centerIxLow - step, y, backZ,
                            minX + centerIxLow + step, y, backZ);
                }
            }

            // 3. Remaining side wall opposite pairs (WEST <-> EAST), radiating outward from center (back-side before front-side).
            for (int step = 1; step <= innerD; step++) {
                int zBack = midZ + step;
                if (zBack >= 1 && zBack <= innerD) {
                    addWallPair(pairs, byKey, used, leftWallX, y, zBack, rightWallX, y, zBack);
                }
                int zFront = midZ - step;
                if (zFront >= 1 && zFront <= innerD) {
                    addWallPair(pairs, byKey, used, leftWallX, y, zFront, rightWallX, y, zFront);
                }
            }

            // 4. Front wall symmetric pairs (NORTH) last so the controller window stays clean unless needed.
            if (centerIxLow != centerIxHigh) {
                for (int step = 0; centerIxLow - step >= 0 && centerIxHigh + step < innerW; step++) {
                    addWallPair(pairs, byKey, used,
                            minX + centerIxLow - step, y, 0,
                            minX + centerIxHigh + step, y, 0);
                }
            } else {
                for (int step = 1; centerIxLow - step >= 0 && centerIxLow + step < innerW; step++) {
                    addWallPair(pairs, byKey, used,
                            minX + centerIxLow - step, y, 0,
                            minX + centerIxLow + step, y, 0);
                }
            }

            // Center singletons on odd-width back/front walls (used when remaining is odd, or when filling the row).
            var singles = new ArrayList<IndustrialStructure.Cell>(2);
            if ((innerW & 1) == 1) {
                int centerX = minX + innerW / 2;
                var backMid = byKey.get(cellKey(new IndustrialStructure.Cell(centerX, y, backZ, IndustrialStructure.Role.WALL, net.minecraft.core.Direction.SOUTH)));
                if (backMid != null && !used.contains(cellKey(backMid))) singles.add(backMid);
                var frontMid = byKey.get(cellKey(new IndustrialStructure.Cell(centerX, y, 0, IndustrialStructure.Role.WALL, net.minecraft.core.Direction.NORTH)));
                if (frontMid != null && !used.contains(cellKey(frontMid))) singles.add(frontMid);
            }

            // Take as many complete opposite pairs as fit while leaving room for a center singleton if remaining is odd.
            int pairBudget = Math.min(pairs.size(), remaining / 2);
            for (int i = 0; i < pairBudget; i++) {
                var pair = pairs.get(i);
                for (var c : pair) {
                    if (used.add(cellKey(c))) chosen.add(c);
                }
            }
            if (chosen.size() < needed && ((needed - chosen.size()) & 1) == 1 && !singles.isEmpty()) {
                var mid = singles.removeFirst();
                if (used.add(cellKey(mid))) chosen.add(mid);
            }
            // If we still need more ports on this row (e.g. filling all slots on y = 0 before going up to y = 1),
            // consume remaining pairs, singles, and any unpaired open wall cells on this row.
            for (int i = pairBudget; i < pairs.size() && chosen.size() < needed; i++) {
                for (var c : pairs.get(i)) {
                    if (chosen.size() < needed && used.add(cellKey(c))) chosen.add(c);
                }
            }
            for (var c : singles) {
                if (chosen.size() < needed && used.add(cellKey(c))) chosen.add(c);
            }
            if (chosen.size() < needed) {
                for (var c : candidates) {
                    if (c.y() == y && chosen.size() < needed && used.add(cellKey(c))) chosen.add(c);
                }
            }
        }
        return chosen;
    }

    private static void addWallPair(
            List<IndustrialStructure.Cell[]> out,
            Map<Long, IndustrialStructure.Cell> byKey,
            Set<Long> used,
            int ax, int ay, int az,
            int bx, int by, int bz) {
        if (ax == bx && ay == by && az == bz) return;
        long ka = IndustrialBlueprint.localCoordKey(ax, ay, az);
        long kb = IndustrialBlueprint.localCoordKey(bx, by, bz);
        var ca = byKey.get(ka);
        var cb = byKey.get(kb);
        if (ca != null && cb != null && !used.contains(ka) && !used.contains(kb)) {
            out.add(new IndustrialStructure.Cell[]{ca, cb});
        }
    }

    /**
     * Orders Energy Matrix 3D interior cells from the core outward, stacking evenly to the roof:
     * 1) center column(s) stacked bottom-to-top, 2) diagonals expanding outward to corners evenly by height,
     * 3) cardinal axes expanding from center to side walls evenly by height, 4) remaining columns outward evenly.
     */
    static void sortMatrixCoreOutward(List<IndustrialStructure.Cell> cells, IndustrialStructure.Shape shape) {
        if (cells.size() <= 1) return;
        int innerW = Math.max(1, shape.width() - 2);
        int innerH = Math.max(1, shape.height() - 2);
        int innerD = Math.max(1, shape.depth() - 2);
        int minX = -shape.controllerColumn() + 1;
        int minZ = 1;

        var groups = new java.util.TreeMap<Long, List<int[]>>();
        for (int iz = 0; iz < innerD; iz++) {
            for (int ix = 0; ix < innerW; ix++) {
                int hx = Math.abs(2 * ix - (innerW - 1));
                int hz = Math.abs(2 * iz - (innerD - 1));
                int radius = Math.max(hx, hz);
                int phase;
                if (radius <= 1) {
                    phase = 0; // Center pillar(s)
                } else if (hx == hz) {
                    phase = 1; // Diagonals expanding outward into corners
                } else if (hx <= 1 || hz <= 1) {
                    phase = 2; // Cardinal axes expanding from center to side walls
                } else {
                    phase = 3; // Remaining columns expanding evenly outward
                }
                long groupKey = ((long) phase << 16) | radius;
                groups.computeIfAbsent(groupKey, ignored -> new ArrayList<>()).add(new int[]{ix, iz});
            }
        }

        int[][][] rank = new int[innerW][innerH][innerD];
        for (int[][] plane : rank) {
            for (int[] row : plane) java.util.Arrays.fill(row, Integer.MAX_VALUE);
        }
        int next = 0;
        for (var groupCols : groups.values()) {
            // Pair opposite columns cleanly within each phase/radius ring so every height step grows symmetrically.
            var orderedCols = orderOppositeColumns(groupCols, innerW, innerD);
            for (int y = 0; y < innerH; y++) {
                for (int[] col : orderedCols) {
                    if (rank[col[0]][y][col[1]] == Integer.MAX_VALUE) {
                        rank[col[0]][y][col[1]] = next++;
                    }
                }
            }
        }

        cells.sort((a, b) -> {
            int ax = Math.clamp(a.x() - minX, 0, innerW - 1);
            int ay = Math.clamp(a.y(), 0, innerH - 1);
            int az = Math.clamp(a.depth() - minZ, 0, innerD - 1);
            int bx = Math.clamp(b.x() - minX, 0, innerW - 1);
            int by = Math.clamp(b.y(), 0, innerH - 1);
            int bz = Math.clamp(b.depth() - minZ, 0, innerD - 1);
            return Integer.compare(rank[ax][ay][az], rank[bx][by][bz]);
        });
    }

    private static List<int[]> orderOppositeColumns(List<int[]> cols, int w, int d) {
        var present = new boolean[w][d];
        for (int[] c : cols) present[c[0]][c[1]] = true;
        // Sort deterministically: front-left corners/axes first (ascending z, then x).
        cols.sort((a, b) -> a[1] != b[1] ? Integer.compare(a[1], b[1]) : Integer.compare(a[0], b[0]));
        var used = new boolean[w][d];
        var out = new ArrayList<int[]>(cols.size());
        for (int[] c : cols) {
            if (!used[c[0]][c[1]]) {
                used[c[0]][c[1]] = true;
                out.add(c);
            }
            int ox = w - 1 - c[0];
            int oz = d - 1 - c[1];
            if (present[ox][oz] && !used[ox][oz]) {
                used[ox][oz] = true;
                out.add(new int[]{ox, oz});
            }
        }
        return out;
    }

    /**
     * Orders candidate interior mount cells layer-by-layer (ascending y) in concentric perimeter rings from outside in.
     * On each ring: 1) diagonal opposite corners, 2) opposite side midpoints, 3) farthest-point pairs around the ring
     * maximizing distance from already placed mounts until the ring is full, then repeats on the next inner ring.
     */
    static void sortSymmetrically(List<IndustrialStructure.Cell> cells, IndustrialStructure.Shape shape) {
        if (cells.size() <= 1) return;
        int innerW = Math.max(1, shape.width() - 2);
        int innerD = Math.max(1, shape.depth() - 2);
        int minX = -shape.controllerColumn() + 1;
        int minZ = 1;
        int[][] rank = symmetricLayerRanks(innerW, innerD);
        cells.sort((a, b) -> {
            int byY = Integer.compare(a.y(), b.y());
            if (byY != 0) return byY;
            int ax = Math.clamp(a.x() - minX, 0, innerW - 1);
            int az = Math.clamp(a.depth() - minZ, 0, innerD - 1);
            int bx = Math.clamp(b.x() - minX, 0, innerW - 1);
            int bz = Math.clamp(b.depth() - minZ, 0, innerD - 1);
            return Integer.compare(rank[ax][az], rank[bx][bz]);
        });
    }

    private static int[][] symmetricLayerRanks(int w, int d) {
        int[][] rank = new int[w][d];
        for (int[] row : rank) java.util.Arrays.fill(row, -1);
        int[] next = {0};

        for (int ring = 0; ring <= (w - 1) / 2 && ring <= (d - 1) / 2; ring++) {
            int x0 = ring, x1 = w - 1 - ring;
            int z0 = ring, z1 = d - 1 - ring;
            int rw = x1 - x0 + 1;
            int rd = z1 - z0 + 1;

            // Collect this ring's perimeter cells in clockwise order so tie-breaks sweep cleanly around the rim.
            var perimeter = new ArrayList<int[]>(Math.max(1, 2 * (rw + rd) - 4));
            if (rw == 1 && rd == 1) {
                perimeter.add(new int[]{x0, z0});
            } else if (rd == 1) {
                for (int x = x0; x <= x1; x++) perimeter.add(new int[]{x, z0});
            } else if (rw == 1) {
                for (int z = z0; z <= z1; z++) perimeter.add(new int[]{x0, z});
            } else {
                for (int x = x0; x <= x1; x++) perimeter.add(new int[]{x, z0});
                for (int z = z0 + 1; z <= z1; z++) perimeter.add(new int[]{x1, z});
                for (int x = x1 - 1; x >= x0; x--) perimeter.add(new int[]{x, z1});
                for (int z = z1 - 1; z > z0; z--) perimeter.add(new int[]{x0, z});
            }

            var placedInRing = new ArrayList<int[]>(perimeter.size());

            // 1. Diagonal opposite corners of this ring first.
            assignRingPair(rank, next, placedInRing, x0, z0, x0, x1, z0, z1);
            assignRingPair(rank, next, placedInRing, x1, z0, x0, x1, z0, z1);

            // 2. Opposite side midpoints (on odd-length sides of length >= 3).
            if (rw >= 3 && (rw & 1) == 1) {
                assignRingPair(rank, next, placedInRing, x0 + rw / 2, z0, x0, x1, z0, z1);
            }
            if (rd >= 3 && (rd & 1) == 1) {
                assignRingPair(rank, next, placedInRing, x0, z0 + rd / 2, x0, x1, z0, z1);
            }

            // 3. Remaining perimeter positions in opposite pairs, always maximizing spacing from already placed ring mounts.
            while (placedInRing.size() < perimeter.size()) {
                int[] best = null;
                int bestMinDistSq = -1;
                long bestSumDistSq = -1L;
                for (int[] cand : perimeter) {
                    if (rank[cand[0]][cand[1]] >= 0) continue;
                    int minDistSq = Integer.MAX_VALUE;
                    long sumDistSq = 0L;
                    for (int[] p : placedInRing) {
                        int dx = cand[0] - p[0];
                        int dz = cand[1] - p[1];
                        int distSq = dx * dx + dz * dz;
                        if (distSq < minDistSq) minDistSq = distSq;
                        sumDistSq += distSq;
                    }
                    if (best == null || minDistSq > bestMinDistSq || (minDistSq == bestMinDistSq && sumDistSq > bestSumDistSq)) {
                        best = cand;
                        bestMinDistSq = minDistSq;
                        bestSumDistSq = sumDistSq;
                    }
                }
                if (best == null) break;
                assignRingPair(rank, next, placedInRing, best[0], best[1], x0, x1, z0, z1);
            }
        }
        return rank;
    }

    private static void assignRingPair(
            int[][] rank, int[] next, List<int[]> placedInRing,
            int ix, int iz, int x0, int x1, int z0, int z1) {
        if (rank[ix][iz] < 0) {
            rank[ix][iz] = next[0]++;
            placedInRing.add(new int[]{ix, iz});
        }
        int ox = x0 + x1 - ix;
        int oz = z0 + z1 - iz;
        if (rank[ox][oz] < 0) {
            rank[ox][oz] = next[0]++;
            placedInRing.add(new int[]{ox, oz});
        }
    }
}
