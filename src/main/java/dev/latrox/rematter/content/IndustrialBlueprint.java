package dev.latrox.rematter.content;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;

/**
 * Player-configurable chamber blueprint for Industrial Reactor and Industrial Preparator controllers.
 * Calculates resulting chamber effects, exact required parts (BOM), and world preview mismatches.
 */
public record IndustrialBlueprint(
        MachineKind kind,
        int width,
        int height,
        int depth,
        int controllerColumn,
        int ports,
        int chambers,
        int coils,
        int grinding,
        int mixing,
        int separation,
        ShellStyle shellStyle,
        Map<Long, IndustrialStructure.Material> exactLayout) {

    public static final int MAX_CONFIGURED_PORTS = 16;

    public enum ShellStyle {
        SIDES_GLASS("sides_glass"),
        ALL_GLASS("all_glass"),
        FULL_CASING("full_casing");

        private final String id;

        ShellStyle(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public ShellStyle step(int delta) {
            var values = values();
            int idx = Math.floorMod(ordinal() + (delta >= 0 ? 1 : -1), values.length);
            return values[idx];
        }

        public static ShellStyle load(String raw) {
            if (raw != null) {
                for (var style : values()) {
                    if (style.id.equals(raw) || style.name().equalsIgnoreCase(raw)) {
                        return style;
                    }
                }
            }
            return SIDES_GLASS;
        }
    }

    public enum Parameter {
        WIDTH,
        DEPTH,
        HEIGHT,
        PORTS,
        CHAMBERS,
        COILS,
        GRINDING,
        MIXING,
        SEPARATION,
        SHELL_STYLE
    }

    public record PartRequirement(IndustrialStructure.Material material, String blockKey, int required, int missing) {}

    public IndustrialBlueprint(
            MachineKind kind,
            int width,
            int height,
            int depth,
            int controllerColumn,
            int ports,
            int chambers,
            int coils,
            int grinding,
            int mixing,
            int separation) {
        this(kind, width, height, depth, controllerColumn, ports, chambers, coils, grinding, mixing, separation, ShellStyle.SIDES_GLASS, Map.of());
    }

    public IndustrialBlueprint(
            MachineKind kind,
            int width,
            int height,
            int depth,
            int controllerColumn,
            int ports,
            int chambers,
            int coils,
            int grinding,
            int mixing,
            int separation,
            ShellStyle shellStyle) {
        this(kind, width, height, depth, controllerColumn, ports, chambers, coils, grinding, mixing, separation, shellStyle, Map.of());
    }

    public IndustrialBlueprint {
        Objects.requireNonNull(kind);
        if (!IndustrialStructure.isIndustrial(kind)) {
            throw new IllegalArgumentException("Not an industrial controller: " + kind);
        }
        shellStyle = shellStyle == null ? ShellStyle.SIDES_GLASS : shellStyle;
        exactLayout = exactLayout == null || exactLayout.isEmpty() ? Map.of() : Map.copyOf(exactLayout);
        int minH = IndustrialStructure.height(kind);
        int minSide = IndustrialStructure.minFootprint(kind);
        width = Math.clamp(width, minSide, IndustrialStructure.MAX_SIZE);
        height = Math.clamp(height, minH, IndustrialStructure.MAX_SIZE);
        depth = Math.clamp(depth, minSide, IndustrialStructure.MAX_SIZE);
        if (kind == MachineKind.INDUSTRIAL_PREPARATOR && mountCapacity(width, depth) < 3) {
            depth = Math.max(depth, 4);
        }
        if (kind.isEnergyMatrix() && matrixInteriorCapacity(width, height, depth) < 2) {
            depth = Math.max(depth, 4);
        }
        controllerColumn = Math.clamp(controllerColumn, 1, width - 2);
        ports = Math.clamp(ports, 2, Math.min(MAX_CONFIGURED_PORTS, maxHorizontalWallPorts(width, height, depth)));

        int maxSlots = kind.isEnergyMatrix() ? matrixInteriorCapacity(width, height, depth) : mountCapacity(width, depth);
        if (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) {
            grinding = 0;
            mixing = 0;
            separation = 0;
            chambers = Math.clamp(chambers, 1, Math.max(1, maxSlots - 1));
            coils = Math.clamp(coils, 1, Math.max(1, maxSlots - chambers));
        } else {
            chambers = 0;
            coils = 0;
            grinding = Math.clamp(grinding, 1, Math.max(1, maxSlots - 2));
            mixing = Math.clamp(mixing, 1, Math.max(1, maxSlots - grinding - 1));
            separation = Math.clamp(separation, 1, Math.max(1, maxSlots - grinding - mixing));
        }
    }

    /**
     * Infers a completion blueprint from a partially built (roughly half to three-quarters built) chamber
     * connected directly to the controller at (0, 0, 0), without picking up disconnected neighboring chambers.
     */
    public static Optional<IndustrialBlueprint> inferPartial(MachineKind kind, IndustrialStructure.Materials blocks) {
        if (!IndustrialStructure.isIndustrial(kind)) return Optional.empty();
        int maxReach = IndustrialStructure.MAX_SIZE - 1; // 8
        var visited = new HashSet<Long>();
        var queue = new java.util.ArrayDeque<int[]>();
        long originKey = localCoordKey(0, 0, 0);
        visited.add(originKey);
        queue.add(new int[]{0, 0, 0});

        int minX = 0, maxX = 0, minY = 0, maxY = 0, maxZ = 0;
        int shellCount = 0;
        int portsCount = 0;
        int anyGlass = 0;
        int sideWallCasing = 0;
        var foundModules = new EnumMap<IndustrialStructure.Material, Integer>(IndustrialStructure.Material.class);
        var foundCoords = new ArrayList<int[]>();
        var foundMats = new ArrayList<IndustrialStructure.Material>();

        final int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            int[] cur = queue.removeFirst();
            for (int[] d : dirs) {
                int nx = cur[0] + d[0];
                int ny = cur[1] + d[1];
                int nz = cur[2] + d[2];
                if (nx < -maxReach || nx > maxReach || ny < -1 || ny > maxReach - 1 || nz < 0 || nz > maxReach) continue;
                long key = localCoordKey(nx, ny, nz);
                if (!visited.add(key)) continue;
                var mat = blocks.at(nx, ny, nz);
                if (!isRecognizedPart(kind, mat)) continue;

                int nextMinX = Math.min(minX, nx);
                int nextMaxX = Math.max(maxX, nx);
                int nextMinY = Math.min(minY, ny);
                int nextMaxY = Math.max(maxY, ny);
                int nextMaxZ = Math.max(maxZ, nz);
                if (nextMaxX - nextMinX + 1 > IndustrialStructure.MAX_SIZE
                        || nextMaxY - Math.min(-1, nextMinY) + 1 > IndustrialStructure.MAX_SIZE
                        || nextMaxZ + 1 > IndustrialStructure.MAX_SIZE) {
                    continue;
                }
                minX = nextMinX;
                maxX = nextMaxX;
                minY = nextMinY;
                maxY = nextMaxY;
                maxZ = nextMaxZ;
                foundCoords.add(new int[]{nx, ny, nz});
                foundMats.add(mat);
                if (mat.module()) {
                    if (kind.isEnergyMatrix()) {
                        foundModules.merge(mat.isMatrixCell()
                                ? IndustrialStructure.Material.ENERGY_MATRIX_CELL
                                : IndustrialStructure.Material.ENERGY_MATRIX_PROVIDER, 1, Integer::sum);
                    } else {
                        foundModules.merge(mat, 1, Integer::sum);
                    }
                } else {
                    shellCount++;
                    if (mat == IndustrialStructure.Material.PORT) portsCount++;
                    else if (mat == IndustrialStructure.Material.GLASS) anyGlass++;
                }
                queue.add(new int[]{nx, ny, nz});
            }
        }

        // Require a genuine partial structure spanning width & depth around the controller (not just 1-3 stray blocks).
        if (shellCount < 8 || minX > -1 || maxX < 1 || maxZ < 2) return Optional.empty();

        int minFoot = IndustrialStructure.minFootprint(kind);
        int width = Math.max(minFoot, maxX - minX + 1);
        int depth = Math.max(minFoot, maxZ + 1);
        int height = Math.max(IndustrialStructure.height(kind), maxY + 2);
        if (width > IndustrialStructure.MAX_SIZE || depth > IndustrialStructure.MAX_SIZE || height > IndustrialStructure.MAX_SIZE) {
            return Optional.empty();
        }
        int controllerColumn = -minX;
        if (controllerColumn < 1 || controllerColumn > width - 2) return Optional.empty();

        // Sanity-check: almost all connected parts must lie cleanly on shell/interior positions of the inferred box.
        int left = -controllerColumn;
        int right = left + width - 1;
        int roofY = height - 2;
        int rearZ = depth - 1;
        int validFit = 0;
        boolean verticalGlass = false;
        for (int i = 0; i < foundCoords.size(); i++) {
            int[] c = foundCoords.get(i);
            var mat = foundMats.get(i);
            boolean bx = c[0] == left || c[0] == right;
            boolean by = c[1] == -1 || c[1] == roofY;
            boolean bz = c[2] == 0 || c[2] == rearZ;
            int boundaries = (bx ? 1 : 0) + (by ? 1 : 0) + (bz ? 1 : 0);
            if (mat.module()) {
                if (boundaries == 0) validFit++;
            } else if (boundaries >= 2) {
                if (mat == IndustrialStructure.Material.CASING) validFit++;
            } else if (boundaries == 1) {
                validFit++;
                if (by && mat == IndustrialStructure.Material.GLASS) verticalGlass = true;
                if (!by && mat == IndustrialStructure.Material.CASING) sideWallCasing++;
            }
        }
        if (validFit * 100 < foundCoords.size() * 85) return Optional.empty();

        var def = defaultFor(kind);
        int plannedPorts = Math.clamp(Math.max(def.ports(), portsCount), 2, Math.min(MAX_CONFIGURED_PORTS, maxHorizontalWallPorts(width, height, depth)));
        ShellStyle style = verticalGlass ? ShellStyle.ALL_GLASS
                : anyGlass > 0 ? ShellStyle.SIDES_GLASS
                : sideWallCasing >= 4 ? ShellStyle.FULL_CASING
                : ShellStyle.SIDES_GLASS;

        if (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) {
            var primary = IndustrialStructure.primaryReactorModule(kind);
            var secondary = IndustrialStructure.secondaryReactorModule(kind);
            int ch = Math.max(def.chambers(), foundModules.getOrDefault(primary, 0));
            int co = Math.max(def.coils(), foundModules.getOrDefault(secondary, 0));
            return Optional.of(new IndustrialBlueprint(kind, width, height, depth, controllerColumn, plannedPorts, ch, co, 0, 0, 0, style));
        }
        int gr = Math.max(def.grinding(), foundModules.getOrDefault(IndustrialStructure.Material.GRINDING_UNIT, 0));
        int mx = Math.max(def.mixing(), foundModules.getOrDefault(IndustrialStructure.Material.MIXING_BASIN, 0));
        int sp = Math.max(def.separation(), foundModules.getOrDefault(IndustrialStructure.Material.SEPARATION_UNIT, 0));
        return Optional.of(new IndustrialBlueprint(kind, width, height, depth, controllerColumn, plannedPorts, 0, 0, gr, mx, sp, style));
    }

    private static boolean isRecognizedPart(MachineKind kind, IndustrialStructure.Material mat) {
        if (mat == IndustrialStructure.Material.CASING || mat == IndustrialStructure.Material.GLASS || mat == IndustrialStructure.Material.PORT) {
            return true;
        }
        if (kind.isEnergyMatrix()) return mat.isMatrixPart();
        return mat.module() && IndustrialStructure.requiredModules(kind).contains(mat);
    }

    static long localCoordKey(int x, int y, int depth) {
        return ((long) (x + 16) << 16) | ((long) (y + 16) << 8) | (depth + 16);
    }

    public static IndustrialBlueprint defaultFor(MachineKind kind) {
        if (kind == MachineKind.PRIMAL_REACTOR || kind == MachineKind.ENERGY_MATRIX || kind == MachineKind.ENERGY_REACTOR) {
            return new IndustrialBlueprint(kind, 5, 5, 5, 2, 2, 2, 2, 0, 0, 0);
        }
        if (kind == MachineKind.TRANSMUTATION_REACTOR) {
            return new IndustrialBlueprint(kind, 5, 5, 5, 2, 2, 2, 2, 0, 0, 0);
        }
        if (IndustrialStructure.usesReactorModules(kind)) {
            return new IndustrialBlueprint(kind, 3, 4, 3, 1, 2, 1, 1, 0, 0, 0);
        }
        if (kind == MachineKind.INDUSTRIAL_PREPARATOR) {
            return new IndustrialBlueprint(kind, 3, 5, 4, 1, 2, 0, 0, 1, 1, 1);
        }
        throw new IllegalArgumentException("Not an industrial controller: " + kind);
    }

    public static IndustrialBlueprint fromFormation(MachineKind kind, IndustrialStructure.Formation formation) {
        var shape = formation.shape();
        if (!formation.formed() || shape == null) {
            return defaultFor(kind);
        }
        var perf = formation.performance();
        int portCount = Math.max(2, formation.ports().size());
        if (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) {
            int primary = switch (kind) {
                case PRIMAL_REACTOR -> perf.condensers();
                case TRANSMUTATION_REACTOR -> perf.emitters();
                case ENERGY_REACTOR -> perf.fuelCores();
                case ENERGY_MATRIX -> perf.matrixCells();
                default -> perf.chambers();
            };
            int secondary = switch (kind) {
                case PRIMAL_REACTOR -> perf.emitters();
                case ENERGY_REACTOR -> perf.inductionCoils();
                case ENERGY_MATRIX -> perf.matrixProviders();
                default -> perf.coils();
            };
            return new IndustrialBlueprint(
                    kind, shape.width(), shape.height(), shape.depth(), shape.controllerColumn(),
                    portCount, Math.max(1, primary), Math.max(1, secondary), 0, 0, 0);
        }
        return new IndustrialBlueprint(
                kind, shape.width(), shape.height(), shape.depth(), shape.controllerColumn(),
                portCount, 0, 0, Math.max(1, perf.grinding()), Math.max(1, perf.mixing()), Math.max(1, perf.separation()));
    }

    public static int defaultColumn(int width) {
        return Math.clamp(width / 2, 1, Math.max(1, width - 2));
    }

    public static int mountCapacity(int width, int depth) {
        return 2 * Math.max(1, width - 2) * Math.max(1, depth - 2);
    }

    public static int matrixInteriorCapacity(int width, int height, int depth) {
        return Math.max(1, width - 2) * Math.max(1, height - 2) * Math.max(1, depth - 2);
    }

    public static int maxHorizontalWallPorts(int width, int height, int depth) {
        int innerH = Math.max(1, height - 2);
        int innerW = Math.max(1, width - 2);
        int innerD = Math.max(1, depth - 2);
        return Math.max(2, 2 * innerH * (innerW + innerD) - 1);
    }

    public IndustrialStructure.Shape shape() {
        return new IndustrialStructure.Shape(width, height, depth, controllerColumn);
    }

    public int slotCapacity() {
        return kind.isEnergyMatrix() ? matrixInteriorCapacity(width, height, depth) : mountCapacity(width, depth);
    }

    public int totalModules() {
        return (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) ? chambers + coils : grinding + mixing + separation;
    }

    public IndustrialPerformance performance() {
        if (kind == MachineKind.TRANSMUTATION_REACTOR) {
            return new IndustrialPerformance(0, 0, 0, coils, 0, chambers, 0);
        }
        if (kind == MachineKind.PRIMAL_REACTOR) {
            return new IndustrialPerformance(0, 0, 0, 0, 0, coils, chambers);
        }
        if (kind == MachineKind.ENERGY_REACTOR) {
            return IndustrialPerformance.energyReactor(chambers, coils);
        }
        if (kind == MachineKind.ENERGY_MATRIX) {
            return IndustrialPerformance.energyMatrixBasic(chambers, coils);
        }
        return new IndustrialPerformance(grinding, mixing, separation, coils, chambers);
    }

    public int workRate() {
        return performance().workRate(kind);
    }

    public int laneRoom() {
        return IndustrialStructure.laneRoom(kind, height);
    }

    public IndustrialBlueprint withShellStyle(ShellStyle next) {
        return new IndustrialBlueprint(kind, width, height, depth, controllerColumn, ports, chambers, coils, grinding, mixing, separation, next, Map.of());
    }

    public IndustrialBlueprint withExactLayout(Map<Long, IndustrialStructure.Material> layout) {
        if (layout == null || layout.isEmpty()) {
            return exactLayout.isEmpty() ? this
                    : new IndustrialBlueprint(kind, width, height, depth, controllerColumn, ports, chambers, coils, grinding, mixing, separation, shellStyle, Map.of());
        }
        var sanitized = new LinkedHashMap<Long, IndustrialStructure.Material>();
        var target = shape();
        for (var cell : IndustrialStructure.layout(target)) {
            if (cell.role() == IndustrialStructure.Role.CONTROLLER) continue;
            long key = localCoordKey(cell.x(), cell.y(), cell.depth());
            var mat = layout.get(key);
            if (mat != null && mat != IndustrialStructure.Material.AIR
                    && mat != IndustrialStructure.Material.CONTROLLER
                    && mat != IndustrialStructure.Material.OTHER
                    && mat != IndustrialStructure.Material.UNLOADED) {
                sanitized.put(key, mat);
            }
        }
        return new IndustrialBlueprint(kind, width, height, depth, controllerColumn, ports, chambers, coils, grinding, mixing, separation, shellStyle, sanitized);
    }

    /** Adjusts one parameter by delta, auto-growing chamber footprint when adding modules and trimming cleanly when shrinking. */
    public IndustrialBlueprint adjust(Parameter parameter, int delta) {
        if (delta == 0) return this;
        int w = width;
        int h = height;
        int d = depth;
        int p = ports;
        int ch = chambers;
        int co = coils;
        int gr = grinding;
        int mx = mixing;
        int sp = separation;

        switch (parameter) {
            case WIDTH -> {
                w = Math.clamp(w + delta, 3, IndustrialStructure.MAX_SIZE);
                if (kind == MachineKind.INDUSTRIAL_PREPARATOR && mountCapacity(w, d) < 3) {
                    if (delta < 0 && d < 4) d = 4;
                    else w = Math.max(w, 4);
                }
                return trimModulesToFit(w, h, d, defaultColumn(w), p, ch, co, gr, mx, sp);
            }
            case DEPTH -> {
                d = Math.clamp(d + delta, 3, IndustrialStructure.MAX_SIZE);
                if (kind == MachineKind.INDUSTRIAL_PREPARATOR && mountCapacity(w, d) < 3) {
                    if (delta < 0 && w < 4) w = 4;
                    else d = Math.max(d, 4);
                }
                return trimModulesToFit(w, h, d, controllerColumn, p, ch, co, gr, mx, sp);
            }
            case HEIGHT -> {
                h = Math.clamp(h + delta, IndustrialStructure.height(kind), IndustrialStructure.MAX_SIZE);
                return kind.isEnergyMatrix()
                        ? trimModulesToFit(w, h, d, controllerColumn, p, ch, co, gr, mx, sp)
                        : new IndustrialBlueprint(kind, w, h, d, controllerColumn, p, ch, co, gr, mx, sp, shellStyle);
            }
            case PORTS -> {
                p = Math.clamp(p + delta, 2, Math.min(MAX_CONFIGURED_PORTS, maxHorizontalWallPorts(w, h, d)));
                return new IndustrialBlueprint(kind, w, h, d, controllerColumn, p, ch, co, gr, mx, sp, shellStyle);
            }
            case CHAMBERS -> {
                if (!IndustrialStructure.usesReactorModules(kind) && !kind.isEnergyMatrix()) return this;
                int maxTotal = kind.isEnergyMatrix()
                        ? matrixInteriorCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE)
                        : mountCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE);
                ch = Math.clamp(ch + delta, 1, maxTotal - Math.max(1, co));
                return growFootprintToFit(w, h, d, p, ch, co, 0, 0, 0);
            }
            case COILS -> {
                if (!IndustrialStructure.usesReactorModules(kind) && !kind.isEnergyMatrix()) return this;
                int maxTotal = kind.isEnergyMatrix()
                        ? matrixInteriorCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE)
                        : mountCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE);
                co = Math.clamp(co + delta, 1, maxTotal - Math.max(1, ch));
                return growFootprintToFit(w, h, d, p, ch, co, 0, 0, 0);
            }
            case GRINDING -> {
                if (kind != MachineKind.INDUSTRIAL_PREPARATOR) return this;
                int maxTotal = mountCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE);
                gr = Math.clamp(gr + delta, 1, maxTotal - Math.max(1, mx) - Math.max(1, sp));
                return growFootprintToFit(w, h, d, p, 0, 0, gr, mx, sp);
            }
            case MIXING -> {
                if (kind != MachineKind.INDUSTRIAL_PREPARATOR) return this;
                int maxTotal = mountCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE);
                mx = Math.clamp(mx + delta, 1, maxTotal - Math.max(1, gr) - Math.max(1, sp));
                return growFootprintToFit(w, h, d, p, 0, 0, gr, mx, sp);
            }
            case SEPARATION -> {
                if (kind != MachineKind.INDUSTRIAL_PREPARATOR) return this;
                int maxTotal = mountCapacity(IndustrialStructure.MAX_SIZE, IndustrialStructure.MAX_SIZE);
                sp = Math.clamp(sp + delta, 1, maxTotal - Math.max(1, gr) - Math.max(1, mx));
                return growFootprintToFit(w, h, d, p, 0, 0, gr, mx, sp);
            }
            case SHELL_STYLE -> {
                return withShellStyle(shellStyle.step(delta));
            }
        }
        return this;
    }

    private IndustrialBlueprint growFootprintToFit(int w, int h, int d, int p, int ch, int co, int gr, int mx, int sp) {
        int needed = (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) ? ch + co : gr + mx + sp;
        boolean colWasCentered = controllerColumn == defaultColumn(w);
        if (kind.isEnergyMatrix()) {
            while (matrixInteriorCapacity(w, h, d) < needed
                    && (w < IndustrialStructure.MAX_SIZE || d < IndustrialStructure.MAX_SIZE || h < IndustrialStructure.MAX_SIZE)) {
                if (d <= w && d <= h && d < IndustrialStructure.MAX_SIZE) d++;
                else if (w <= h && w < IndustrialStructure.MAX_SIZE) w++;
                else if (h < IndustrialStructure.MAX_SIZE) h++;
                else if (w < IndustrialStructure.MAX_SIZE) w++;
                else d++;
            }
        } else {
            while (mountCapacity(w, d) < needed && (w < IndustrialStructure.MAX_SIZE || d < IndustrialStructure.MAX_SIZE)) {
                if (d <= w && d < IndustrialStructure.MAX_SIZE) {
                    d++;
                } else if (w < IndustrialStructure.MAX_SIZE) {
                    w++;
                } else {
                    d++;
                }
            }
        }
        int col = colWasCentered ? defaultColumn(w) : Math.clamp(controllerColumn, 1, w - 2);
        return new IndustrialBlueprint(kind, w, h, d, col, p, ch, co, gr, mx, sp, shellStyle);
    }

    private IndustrialBlueprint trimModulesToFit(int w, int h, int d, int col, int p, int ch, int co, int gr, int mx, int sp) {
        int cap = kind.isEnergyMatrix() ? matrixInteriorCapacity(w, h, d) : mountCapacity(w, d);
        if (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) {
            while (ch + co > cap && (ch > 1 || co > 1)) {
                if (ch >= co && ch > 1) ch--;
                else if (co > 1) co--;
            }
        } else {
            while (gr + mx + sp > cap && (gr > 1 || mx > 1 || sp > 1)) {
                if (gr >= mx && gr >= sp && gr > 1) gr--;
                else if (mx >= sp && mx > 1) mx--;
                else if (sp > 1) sp--;
            }
        }
        return new IndustrialBlueprint(kind, w, h, d, col, p, ch, co, gr, mx, sp, shellStyle);
    }

    /** Exact bill of materials required to build this configured chamber (including 1 controller). */
    public Map<IndustrialStructure.Material, Integer> requiredCounts() {
        var counts = new LinkedHashMap<IndustrialStructure.Material, Integer>();
        counts.put(IndustrialStructure.Material.CONTROLLER, 1);
        var byMat = new EnumMap<IndustrialStructure.Material, Integer>(IndustrialStructure.Material.class);
        for (var m : collectAllMismatches((x, y, depth) -> x == 0 && y == 0 && depth == 0
                ? IndustrialStructure.Material.CONTROLLER : IndustrialStructure.Material.AIR)) {
            if (m.expected() != IndustrialStructure.Material.AIR) {
                byMat.merge(m.expected(), 1, Integer::sum);
            }
        }
        for (var key : List.of(
                IndustrialStructure.Material.CASING,
                IndustrialStructure.Material.GLASS,
                IndustrialStructure.Material.PORT)) {
            int n = byMat.getOrDefault(key, 0);
            if (n > 0) counts.put(key, n);
        }
        if (!exactLayout.isEmpty()) {
            for (var entry : byMat.entrySet()) {
                var mat = entry.getKey();
                if (mat.module() && entry.getValue() > 0) {
                    counts.put(mat, entry.getValue());
                }
            }
            return Map.copyOf(counts);
        }
        if (IndustrialStructure.usesReactorModules(kind) || kind.isEnergyMatrix()) {
            counts.put(IndustrialStructure.primaryReactorModule(kind), chambers);
            counts.put(IndustrialStructure.secondaryReactorModule(kind), coils);
        } else {
            counts.put(IndustrialStructure.Material.GRINDING_UNIT, grinding);
            counts.put(IndustrialStructure.Material.MIXING_BASIN, mixing);
            counts.put(IndustrialStructure.Material.SEPARATION_UNIT, separation);
        }
        return Map.copyOf(counts);
    }

    public List<PartRequirement> billOfMaterials(List<IndustrialStructure.LocalMismatch> mismatches) {
        var missingByMat = new EnumMap<IndustrialStructure.Material, Integer>(IndustrialStructure.Material.class);
        for (var mismatch : mismatches) {
            if (mismatch.expected() != IndustrialStructure.Material.AIR) {
                missingByMat.merge(mismatch.expected(), 1, Integer::sum);
            }
        }
        var out = new ArrayList<PartRequirement>();
        for (var entry : requiredCounts().entrySet()) {
            var mat = entry.getKey();
            int req = entry.getValue();
            int miss = Math.min(req, missingByMat.getOrDefault(mat, 0));
            out.add(new PartRequirement(mat, IndustrialStructure.expectedBlockKey(kind, mat), req, miss));
        }
        return List.copyOf(out);
    }

    /** Computes up to {@link IndustrialStructure#MAX_HINTS} missing or invalid blocks for client preview hints. */
    public List<IndustrialStructure.LocalMismatch> collectMismatches(IndustrialStructure.Materials blocks) {
        var all = collectAllMismatches(blocks);
        return all.size() <= IndustrialStructure.MAX_HINTS
                ? all
                : List.copyOf(all.subList(0, IndustrialStructure.MAX_HINTS));
    }

    /** Computes all missing or invalid blocks across the entire configured chamber volume without hint-packet truncation. */
    List<IndustrialStructure.LocalMismatch> collectAllMismatches(IndustrialStructure.Materials blocks) {
        return BlueprintLayout.collect(this, blocks);
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("schema", 1);
        tag.putInt("width", width);
        tag.putInt("height", height);
        tag.putInt("depth", depth);
        tag.putInt("column", controllerColumn);
        tag.putInt("ports", ports);
        tag.putInt("chambers", chambers);
        tag.putInt("coils", coils);
        tag.putInt("grinding", grinding);
        tag.putInt("mixing", mixing);
        tag.putInt("separation", separation);
        if (shellStyle != ShellStyle.SIDES_GLASS) {
            tag.putString("shell_style", shellStyle.id());
        }
        if (!exactLayout.isEmpty()) {
            int[] packed = new int[exactLayout.size() * 4];
            int i = 0;
            for (var cell : IndustrialStructure.layout(shape())) {
                if (cell.role() == IndustrialStructure.Role.CONTROLLER) continue;
                var mat = exactLayout.get(localCoordKey(cell.x(), cell.y(), cell.depth()));
                if (mat == null) continue;
                packed[i++] = cell.x();
                packed[i++] = cell.y();
                packed[i++] = cell.depth();
                packed[i++] = mat.ordinal();
            }
            if (i > 0) {
                tag.putIntArray("exact_layout", i == packed.length ? packed : java.util.Arrays.copyOf(packed, i));
            }
        }
        return tag;
    }

    public static Optional<IndustrialBlueprint> restore(MachineKind kind, CompoundTag tag) {
        if (!IndustrialStructure.isIndustrial(kind) || tag.getIntOr("schema", 0) != 1) {
            return Optional.empty();
        }
        try {
            var defaults = defaultFor(kind);
            int w = tag.getIntOr("width", defaults.width);
            var base = new IndustrialBlueprint(
                    kind,
                    w,
                    tag.getIntOr("height", defaults.height),
                    tag.getIntOr("depth", defaults.depth),
                    tag.getIntOr("column", defaultColumn(w)),
                    tag.getIntOr("ports", defaults.ports),
                    tag.getIntOr("chambers", defaults.chambers),
                    tag.getIntOr("coils", defaults.coils),
                    tag.getIntOr("grinding", defaults.grinding),
                    tag.getIntOr("mixing", defaults.mixing),
                    tag.getIntOr("separation", defaults.separation),
                    ShellStyle.load(tag.getStringOr("shell_style", ShellStyle.SIDES_GLASS.id())));
            var rawLayout = tag.getIntArray("exact_layout").orElse(null);
            if (rawLayout != null && rawLayout.length >= 4 && (rawLayout.length & 3) == 0 && rawLayout.length <= 4 * 9 * 9 * 9) {
                var materials = IndustrialStructure.Material.values();
                var map = new LinkedHashMap<Long, IndustrialStructure.Material>(rawLayout.length / 4);
                for (int i = 0; i < rawLayout.length; i += 4) {
                    int ord = rawLayout[i + 3];
                    if (ord >= 0 && ord < materials.length) {
                        map.put(localCoordKey(rawLayout[i], rawLayout[i + 1], rawLayout[i + 2]), materials[ord]);
                    }
                }
                return Optional.of(base.withExactLayout(map));
            }
            return Optional.of(base);
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    public JsonObject toJson() {
        var json = new JsonObject();
        json.addProperty("width", width);
        json.addProperty("height", height);
        json.addProperty("depth", depth);
        json.addProperty("column", controllerColumn);
        json.addProperty("ports", ports);
        json.addProperty("chambers", chambers);
        json.addProperty("coils", coils);
        json.addProperty("grinding", grinding);
        json.addProperty("mixing", mixing);
        json.addProperty("separation", separation);
        json.addProperty("shellStyle", shellStyle.id());
        if (!exactLayout.isEmpty()) {
            var arr = new com.google.gson.JsonArray();
            for (var cell : IndustrialStructure.layout(shape())) {
                if (cell.role() == IndustrialStructure.Role.CONTROLLER) continue;
                var mat = exactLayout.get(localCoordKey(cell.x(), cell.y(), cell.depth()));
                if (mat == null) continue;
                arr.add(cell.x());
                arr.add(cell.y());
                arr.add(cell.depth());
                arr.add(mat.ordinal());
            }
            if (!arr.isEmpty()) json.add("exactLayout", arr);
        }
        return json;
    }

    public static IndustrialBlueprint fromJson(MachineKind kind, JsonObject json) {
        var defaults = defaultFor(kind);
        if (json == null) return defaults;
        int w = json.has("width") ? json.get("width").getAsInt() : defaults.width;
        var base = new IndustrialBlueprint(
                kind,
                w,
                json.has("height") ? json.get("height").getAsInt() : defaults.height,
                json.has("depth") ? json.get("depth").getAsInt() : defaults.depth,
                json.has("column") ? json.get("column").getAsInt() : defaultColumn(w),
                json.has("ports") ? json.get("ports").getAsInt() : defaults.ports,
                json.has("chambers") ? json.get("chambers").getAsInt() : defaults.chambers,
                json.has("coils") ? json.get("coils").getAsInt() : defaults.coils,
                json.has("grinding") ? json.get("grinding").getAsInt() : defaults.grinding,
                json.has("mixing") ? json.get("mixing").getAsInt() : defaults.mixing,
                json.has("separation") ? json.get("separation").getAsInt() : defaults.separation,
                json.has("shellStyle") ? ShellStyle.load(json.get("shellStyle").getAsString()) : ShellStyle.SIDES_GLASS);
        if (json.has("exactLayout") && json.get("exactLayout").isJsonArray()) {
            var arr = json.getAsJsonArray("exactLayout");
            if (arr.size() >= 4 && (arr.size() & 3) == 0 && arr.size() <= 4 * 9 * 9 * 9) {
                var materials = IndustrialStructure.Material.values();
                var map = new LinkedHashMap<Long, IndustrialStructure.Material>(arr.size() / 4);
                for (int i = 0; i < arr.size(); i += 4) {
                    int ord = arr.get(i + 3).getAsInt();
                    if (ord >= 0 && ord < materials.length) {
                        map.put(localCoordKey(arr.get(i).getAsInt(), arr.get(i + 1).getAsInt(), arr.get(i + 2).getAsInt()), materials[ord]);
                    }
                }
                return base.withExactLayout(map);
            }
        }
        return base;
    }
}
