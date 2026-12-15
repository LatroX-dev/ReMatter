package dev.latrox.rematter.content;

import dev.latrox.rematter.content.IndustrialBlueprint.ShellStyle;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Reconciles the desired chamber with actual blocks, retaining installed parts whenever possible. */
final class BlueprintLayout {
    private BlueprintLayout() {}

    static List<IndustrialStructure.LocalMismatch> collect(
            IndustrialBlueprint blueprint, IndustrialStructure.Materials blocks) {
        var target = blueprint.shape();
        var kind = blueprint.kind();
        var exactLayout = blueprint.exactLayout();
        int crown = target.height() - 3;
        if (!exactLayout.isEmpty()) {
            var exactCollected = new ArrayList<IndustrialStructure.LocalMismatch>();
            for (var cell : IndustrialStructure.layout(target)) {
                var actual = blocks.at(cell.x(), cell.y(), cell.depth());
                if (actual == IndustrialStructure.Material.UNLOADED) {
                    return List.of(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.AIR, ""));
                }
                if (cell.role() == IndustrialStructure.Role.CONTROLLER) {
                    if (actual != IndustrialStructure.Material.CONTROLLER) {
                        exactCollected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.CONTROLLER, ""));
                    }
                    continue;
                }
                var expected = exactLayout.getOrDefault(IndustrialBlueprint.localCoordKey(cell.x(), cell.y(), cell.depth()), IndustrialStructure.Material.AIR);
                if (actual != expected) {
                    String orient = expected.isReactorModule() ? (cell.y() == 0 ? "up" : cell.y() == crown ? "down" : "") : "";
                    exactCollected.add(new IndustrialStructure.LocalMismatch(cell, expected, orient));
                }
            }
            return List.copyOf(exactCollected);
        }
        var allowedModules = IndustrialStructure.requiredModules(kind);

        var collected = new ArrayList<IndustrialStructure.LocalMismatch>();
        var openHorizontalWalls = new ArrayList<IndustrialStructure.Cell>();
        var verticalWalls = new ArrayList<IndustrialStructure.Cell>();
        var openVerticalWalls = new ArrayList<IndustrialStructure.Cell>();
        var closedNonPortHorizontalWalls = new ArrayList<IndustrialStructure.Cell>();
        var freeFloor = new ArrayList<IndustrialStructure.Cell>();
        var freeCeiling = new ArrayList<IndustrialStructure.Cell>();
        var floorMounts = new HashSet<Long>();
        var roofMounts = new HashSet<Long>();
        var matrixCellCols = new HashSet<Long>();
        var matrixProviderCols = new HashSet<Long>();
        var placedModules = new EnumMap<IndustrialStructure.Material, Integer>(IndustrialStructure.Material.class);
        int placedPorts = 0;

        for (var cell : IndustrialStructure.layout(target)) {
            var mat = blocks.at(cell.x(), cell.y(), cell.depth());
            if (mat == IndustrialStructure.Material.UNLOADED) {
                return List.of(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.AIR, ""));
            }
            switch (cell.role()) {
                case CONTROLLER -> {
                    if (mat != IndustrialStructure.Material.CONTROLLER) {
                        collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.CONTROLLER, ""));
                    }
                }
                case FRAME -> {
                    if (mat != IndustrialStructure.Material.CASING) {
                        collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.CASING, ""));
                    }
                }
                case WALL -> {
                    if (cell.outward().getAxis().isVertical()) {
                        verticalWalls.add(cell);
                    } else if (mat == IndustrialStructure.Material.PORT) {
                        placedPorts++;
                    } else if (mat != IndustrialStructure.Material.CASING && mat != IndustrialStructure.Material.GLASS) {
                        openHorizontalWalls.add(cell);
                    } else {
                        closedNonPortHorizontalWalls.add(cell);
                    }
                }
                case INTERIOR -> {
                    if (kind.isEnergyMatrix()) {
                        if (mat.isMatrixCell()) {
                            placedModules.merge(IndustrialStructure.Material.ENERGY_MATRIX_CELL, 1, Integer::sum);
                            matrixCellCols.add(xzKey(cell.x(), cell.depth()));
                            if (cell.y() == 0) floorMounts.add(xzKey(cell.x(), cell.depth()));
                            if (cell.y() == crown) roofMounts.add(xzKey(cell.x(), cell.depth()));
                        } else if (mat.isMatrixProvider()) {
                            placedModules.merge(IndustrialStructure.Material.ENERGY_MATRIX_PROVIDER, 1, Integer::sum);
                            matrixProviderCols.add(xzKey(cell.x(), cell.depth()));
                            if (cell.y() == 0) floorMounts.add(xzKey(cell.x(), cell.depth()));
                            if (cell.y() == crown) roofMounts.add(xzKey(cell.x(), cell.depth()));
                        } else if (mat != IndustrialStructure.Material.AIR) {
                            collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.AIR, ""));
                        } else {
                            freeFloor.add(cell);
                        }
                    } else if (mat.module()) {
                        if (!allowedModules.contains(mat)) {
                            String orient = cell.y() == 0 ? "up" : cell.y() == crown ? "down" : "";
                            collected.add(new IndustrialStructure.LocalMismatch(cell, allowedModules.getFirst(), orient));
                        } else if (IndustrialModuleMount.atInteriorHeight(cell.y(), crown).isEmpty()) {
                            collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.AIR, ""));
                        } else {
                            placedModules.merge(mat, 1, Integer::sum);
                            if (cell.y() == 0) floorMounts.add(xzKey(cell.x(), cell.depth()));
                            if (cell.y() == crown) roofMounts.add(xzKey(cell.x(), cell.depth()));
                        }
                    } else if (mat != IndustrialStructure.Material.AIR) {
                        collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.AIR, ""));
                    } else if (cell.y() == 0) {
                        freeFloor.add(cell);
                    } else if (cell.y() == crown) {
                        freeCeiling.add(cell);
                    }
                }
            }
        }

        if (kind.isEnergyMatrix()) {
            BlueprintSymmetry.sortMatrixCoreOutward(freeFloor, target);
        } else {
            BlueprintSymmetry.sortSymmetrically(freeFloor, target);
            BlueprintSymmetry.sortSymmetrically(freeCeiling, target);
        }

        var plannedModuleMismatches = new ArrayList<IndustrialStructure.LocalMismatch>();
        if (kind.isEnergyMatrix()) {
            int needCells = blueprint.chambers() - placedModules.getOrDefault(IndustrialStructure.Material.ENERGY_MATRIX_CELL, 0);
            int needProviders = blueprint.coils() - placedModules.getOrDefault(IndustrialStructure.Material.ENERGY_MATRIX_PROVIDER, 0);
            allocateMatrixParts(plannedModuleMismatches, IndustrialStructure.Material.ENERGY_MATRIX_CELL,
                    needCells, freeFloor, matrixCellCols, matrixProviderCols, crown, floorMounts, roofMounts);
            allocateMatrixParts(plannedModuleMismatches, IndustrialStructure.Material.ENERGY_MATRIX_PROVIDER,
                    needProviders, freeFloor, matrixProviderCols, matrixCellCols, crown, floorMounts, roofMounts);
        } else if (IndustrialStructure.usesReactorModules(kind)) {
            var primary = IndustrialStructure.primaryReactorModule(kind);
            var secondary = IndustrialStructure.secondaryReactorModule(kind);
            allocateModules(plannedModuleMismatches, primary,
                    blueprint.chambers() - placedModules.getOrDefault(primary, 0),
                    true, freeCeiling, freeFloor, crown, floorMounts, roofMounts);
            allocateModules(plannedModuleMismatches, secondary,
                    blueprint.coils() - placedModules.getOrDefault(secondary, 0),
                    false, freeCeiling, freeFloor, crown, floorMounts, roofMounts);
        } else {
            allocateModules(plannedModuleMismatches, IndustrialStructure.Material.GRINDING_UNIT,
                    blueprint.grinding() - placedModules.getOrDefault(IndustrialStructure.Material.GRINDING_UNIT, 0),
                    true, freeCeiling, freeFloor, crown, floorMounts, roofMounts);
            allocateModules(plannedModuleMismatches, IndustrialStructure.Material.MIXING_BASIN,
                    blueprint.mixing() - placedModules.getOrDefault(IndustrialStructure.Material.MIXING_BASIN, 0),
                    false, freeCeiling, freeFloor, crown, floorMounts, roofMounts);
            allocateModules(plannedModuleMismatches, IndustrialStructure.Material.SEPARATION_UNIT,
                    blueprint.separation() - placedModules.getOrDefault(IndustrialStructure.Material.SEPARATION_UNIT, 0),
                    false, freeCeiling, freeFloor, crown, floorMounts, roofMounts);
        }

        var horizontalWallFill = blueprint.shellStyle() == ShellStyle.FULL_CASING
                ? IndustrialStructure.Material.CASING
                : IndustrialStructure.Material.GLASS;
        var verticalWallFill = blueprint.shellStyle() == ShellStyle.ALL_GLASS
                ? IndustrialStructure.Material.GLASS
                : IndustrialStructure.Material.CASING;

        for (var cell : verticalWalls) {
            var mat = blocks.at(cell.x(), cell.y(), cell.depth());
            boolean needsMount = (cell.outward() == net.minecraft.core.Direction.DOWN ? floorMounts : roofMounts)
                    .contains(xzKey(cell.x(), cell.depth()));
            if (mat == IndustrialStructure.Material.PORT) {
                if (!IndustrialStructure.usesReactorModules(kind)) {
                    placedPorts++;
                } else {
                    collected.add(new IndustrialStructure.LocalMismatch(cell,
                            needsMount ? IndustrialStructure.Material.CASING : verticalWallFill, ""));
                }
            } else if (needsMount) {
                if (mat != IndustrialStructure.Material.CASING) {
                    collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.CASING, ""));
                }
            } else if (mat != IndustrialStructure.Material.CASING && mat != IndustrialStructure.Material.GLASS) {
                openVerticalWalls.add(cell);
            }
        }

        int portsNeeded = Math.max(0, blueprint.ports() - placedPorts);
        var chosenPorts = BlueprintSymmetry.selectSymmetricPorts(openHorizontalWalls, target, portsNeeded);
        var chosenPortKeys = new HashSet<Long>(chosenPorts.size() * 2);
        for (var cell : chosenPorts) {
            collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.PORT, ""));
            chosenPortKeys.add(BlueprintSymmetry.cellKey(cell));
            portsNeeded--;
        }
        for (var cell : openHorizontalWalls) {
            if (!chosenPortKeys.contains(BlueprintSymmetry.cellKey(cell))) {
                collected.add(new IndustrialStructure.LocalMismatch(cell, horizontalWallFill, ""));
            }
        }
        for (var cell : openVerticalWalls) {
            collected.add(new IndustrialStructure.LocalMismatch(cell, verticalWallFill, ""));
        }
        if (portsNeeded > 0) {
            for (var cell : BlueprintSymmetry.selectSymmetricPorts(closedNonPortHorizontalWalls, target, portsNeeded)) {
                collected.add(new IndustrialStructure.LocalMismatch(cell, IndustrialStructure.Material.PORT, ""));
                portsNeeded--;
            }
        }
        collected.addAll(plannedModuleMismatches);

        var ordered = new ArrayList<IndustrialStructure.LocalMismatch>(collected.size());
        var seen = new HashSet<Long>();
        for (var entry : collected) {
            long key = BlueprintSymmetry.cellKey(entry.cell());
            if (seen.add(key)) {
                ordered.add(entry);
            }
        }
        return List.copyOf(ordered);
    }

    private static long xzKey(int x, int depth) {
        return ((long) (x + 16) << 8) | (depth + 16);
    }

    /**
     * Allocates Energy Matrix Cells or Providers preferring same-type columns (avoiding columns occupied by the other type),
     * falling back to mixed columns only when every pure column is full so full 3D capacity remains usable.
     */
    private static void allocateMatrixParts(
            List<IndustrialStructure.LocalMismatch> out,
            IndustrialStructure.Material partMat,
            int needed,
            List<IndustrialStructure.Cell> freeCells,
            Set<Long> ownCols,
            Set<Long> otherCols,
            int crown,
            Set<Long> floorMounts,
            Set<Long> roofMounts) {
        if (needed <= 0 || freeCells.isEmpty()) return;
        int remaining = needed;
        // Pass 1: pure columns only (never stack on top of the opposite part type while free/same-type columns exist).
        for (var it = freeCells.iterator(); it.hasNext() && remaining > 0; ) {
            var cell = it.next();
            long col = xzKey(cell.x(), cell.depth());
            if (otherCols.contains(col)) continue;
            it.remove();
            out.add(new IndustrialStructure.LocalMismatch(cell, partMat, ""));
            ownCols.add(col);
            if (cell.y() == 0) floorMounts.add(col);
            if (cell.y() == crown) roofMounts.add(col);
            remaining--;
        }
        // Pass 2: fallback to remaining free slots only when filling a near-full chamber.
        for (var it = freeCells.iterator(); it.hasNext() && remaining > 0; ) {
            var cell = it.next();
            long col = xzKey(cell.x(), cell.depth());
            it.remove();
            out.add(new IndustrialStructure.LocalMismatch(cell, partMat, ""));
            ownCols.add(col);
            if (cell.y() == 0) floorMounts.add(col);
            if (cell.y() == crown) roofMounts.add(col);
            remaining--;
        }
    }

    private static void allocateModules(
            List<IndustrialStructure.LocalMismatch> out,
            IndustrialStructure.Material moduleMat,
            int needed,
            boolean preferCeiling,
            List<IndustrialStructure.Cell> freeCeiling,
            List<IndustrialStructure.Cell> freeFloor,
            int crown,
            java.util.Set<Long> floorMounts,
            java.util.Set<Long> roofMounts) {
        var first = preferCeiling ? freeCeiling : freeFloor;
        var second = preferCeiling ? freeFloor : freeCeiling;
        for (int i = 0; i < needed; i++) {
            var cell = !first.isEmpty() ? first.removeFirst() : !second.isEmpty() ? second.removeFirst() : null;
            if (cell == null) break;
            out.add(new IndustrialStructure.LocalMismatch(cell, moduleMat, cell.y() == 0 ? "up" : "down"));
            if (cell.y() == 0) floorMounts.add(xzKey(cell.x(), cell.depth()));
            if (cell.y() == crown) roofMounts.add(xzKey(cell.x(), cell.depth()));
        }
    }
}
