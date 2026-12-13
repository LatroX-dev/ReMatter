package dev.latrox.rematter.chemistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Pure Periodic Table, Exotic Elements, Compounds/Mixtures, and mini upstream/downstream reaction graph
 * model backing the interactive Matter Atlas screen.
 */
public final class MatterAtlasData {
    public record PeriodicCell(int atomicNumber, int group, int period, int row, int col) {}

    public record GraphLink(SubstanceId id, String relationId, boolean environment) {}

    public record SubstanceEntry(
            SubstanceDefinition definition,
            @org.jspecify.annotations.Nullable PeriodicCell periodic,
            boolean exotic,
            boolean known) {
        public Phase primaryPhase() {
            if (definition.phases().contains(Phase.SOLID)) return Phase.SOLID;
            if (definition.phases().contains(Phase.LIQUID)) return Phase.LIQUID;
            return Phase.GAS;
        }

        public SubstanceKey primaryKey() {
            return new SubstanceKey(definition.id(), primaryPhase());
        }
    }

    public record Snapshot(
            List<SubstanceEntry> periodicElements,
            List<SubstanceEntry> exoticElements,
            List<SubstanceEntry> compounds,
            List<SubstanceEntry> mixtures,
            int knownCount,
            int totalCount) {
        public int completionPercent() {
            return totalCount <= 0 ? 100 : Math.clamp((knownCount * 100) / totalCount, 0, 100);
        }
    }

    public record ReactionGraph(List<GraphLink> upstream, List<GraphLink> downstream, int itemSources, int fluidSources) {}

    /** Standard IUPAC periodic positions (row 0..6 for periods 1..7, row 7 for lanthanides, row 8 for actinides; col 0..17). */
    private static final Map<String, PeriodicCell> PERIODIC_BY_PATH = buildPeriodicTable();

    private MatterAtlasData() {}

    private static Map<String, PeriodicCell> buildPeriodicTable() {
        Map<String, PeriodicCell> map = new LinkedHashMap<>();
        put(map, "hydrogen", 1, 1, 1);
        put(map, "helium", 2, 18, 1);
        put(map, "lithium", 3, 1, 2);
        put(map, "beryllium", 4, 2, 2);
        put(map, "boron", 5, 13, 2);
        put(map, "carbon", 6, 14, 2);
        put(map, "nitrogen", 7, 15, 2);
        put(map, "oxygen", 8, 16, 2);
        put(map, "fluorine", 9, 17, 2);
        put(map, "neon", 10, 18, 2);
        put(map, "sodium", 11, 1, 3);
        put(map, "magnesium", 12, 2, 3);
        put(map, "aluminum", 13, 13, 3);
        put(map, "aluminium", 13, 13, 3);
        put(map, "silicon", 14, 14, 3);
        put(map, "phosphorus", 15, 15, 3);
        put(map, "sulfur", 16, 16, 3);
        put(map, "chlorine", 17, 17, 3);
        put(map, "argon", 18, 18, 3);
        put(map, "potassium", 19, 1, 4);
        put(map, "calcium", 20, 2, 4);
        put(map, "scandium", 21, 3, 4);
        put(map, "titanium", 22, 4, 4);
        put(map, "vanadium", 23, 5, 4);
        put(map, "chromium", 24, 6, 4);
        put(map, "manganese", 25, 7, 4);
        put(map, "iron", 26, 8, 4);
        put(map, "cobalt", 27, 9, 4);
        put(map, "nickel", 28, 10, 4);
        put(map, "copper", 29, 11, 4);
        put(map, "zinc", 30, 12, 4);
        put(map, "gallium", 31, 13, 4);
        put(map, "germanium", 32, 14, 4);
        put(map, "arsenic", 33, 15, 4);
        put(map, "selenium", 34, 16, 4);
        put(map, "bromine", 35, 17, 4);
        put(map, "krypton", 36, 18, 4);
        put(map, "rubidium", 37, 1, 5);
        put(map, "strontium", 38, 2, 5);
        put(map, "yttrium", 39, 3, 5);
        put(map, "zirconium", 40, 4, 5);
        put(map, "niobium", 41, 5, 5);
        put(map, "molybdenum", 42, 6, 5);
        put(map, "technetium", 43, 7, 5);
        put(map, "ruthenium", 44, 8, 5);
        put(map, "rhodium", 45, 9, 5);
        put(map, "palladium", 46, 10, 5);
        put(map, "silver", 47, 11, 5);
        put(map, "cadmium", 48, 12, 5);
        put(map, "indium", 49, 13, 5);
        put(map, "tin", 50, 14, 5);
        put(map, "antimony", 51, 15, 5);
        put(map, "tellurium", 52, 16, 5);
        put(map, "iodine", 53, 17, 5);
        put(map, "xenon", 54, 18, 5);
        put(map, "cesium", 55, 1, 6);
        put(map, "barium", 56, 2, 6);
        put(map, "hafnium", 72, 4, 6);
        put(map, "tantalum", 73, 5, 6);
        put(map, "tungsten", 74, 6, 6);
        put(map, "rhenium", 75, 7, 6);
        put(map, "osmium", 76, 8, 6);
        put(map, "iridium", 77, 9, 6);
        put(map, "platinum", 78, 10, 6);
        put(map, "gold", 79, 11, 6);
        put(map, "mercury", 80, 12, 6);
        put(map, "thallium", 81, 13, 6);
        put(map, "lead", 82, 14, 6);
        put(map, "bismuth", 83, 15, 6);
        put(map, "polonium", 84, 16, 6);
        put(map, "astatine", 85, 17, 6);
        put(map, "radon", 86, 18, 6);
        // Actinides row (row 7 for compact display beneath period 6/7)
        map.put("thorium", new PeriodicCell(90, 4, 7, 7, 3));
        map.put("uranium", new PeriodicCell(92, 6, 7, 7, 5));
        map.put("plutonium", new PeriodicCell(94, 8, 7, 7, 7));
        return Map.copyOf(map);
    }

    private static void put(Map<String, PeriodicCell> map, String path, int z, int group, int period) {
        map.put(path, new PeriodicCell(z, group, period, period - 1, group - 1));
    }

    public static @org.jspecify.annotations.Nullable PeriodicCell periodicCell(SubstanceDefinition def) {
        if (def.kind() != SubstanceKind.ELEMENT) return null;
        return PERIODIC_BY_PATH.get(def.id().path().toLowerCase(Locale.ROOT));
    }

    public static Snapshot build(ChemistryRegistry registry, Predicate<SubstanceKey> isKnown) {
        List<SubstanceEntry> periodic = new ArrayList<>();
        List<SubstanceEntry> exotic = new ArrayList<>();
        List<SubstanceEntry> compounds = new ArrayList<>();
        List<SubstanceEntry> mixtures = new ArrayList<>();
        int knownCount = 0;
        int totalCount = 0;

        for (SubstanceDefinition def : registry.substances()) {
            boolean known = ReservedSubstances.reserved(def.id())
                    || def.phases().stream().anyMatch(p -> isKnown.test(new SubstanceKey(def.id(), p)));
            totalCount++;
            if (known) knownCount++;

            if (def.kind() == SubstanceKind.ELEMENT) {
                PeriodicCell cell = periodicCell(def);
                if (cell != null) {
                    periodic.add(new SubstanceEntry(def, cell, false, known));
                } else {
                    exotic.add(new SubstanceEntry(def, null, true, known));
                }
            } else if (def.kind() == SubstanceKind.COMPOUND) {
                compounds.add(new SubstanceEntry(def, null, false, known));
            } else {
                mixtures.add(new SubstanceEntry(def, null, false, known));
            }
        }

        periodic.sort(Comparator.comparingInt(e -> e.periodic().atomicNumber()));
        exotic.sort(Comparator.comparing(e -> e.definition().id().toString()));
        compounds.sort(Comparator.comparing(e -> e.definition().id().path()));
        mixtures.sort(Comparator.comparing(e -> e.definition().id().path()));
        return new Snapshot(
                List.copyOf(periodic),
                List.copyOf(exotic),
                List.copyOf(compounds),
                List.copyOf(mixtures),
                knownCount,
                totalCount);
    }

    public static ReactionGraph reactionGraph(ChemistryRegistry registry, SubstanceId targetId) {
        Map<SubstanceId, GraphLink> up = new LinkedHashMap<>();
        Map<SubstanceId, GraphLink> down = new LinkedHashMap<>();

        for (ProcessRecipe proc : registry.processes()) {
            boolean produces = proc.outputs().keySet().stream().anyMatch(k -> k.id().equals(targetId));
            boolean consumes = proc.inputs().keySet().stream().anyMatch(k -> k.id().equals(targetId));
            if (produces) {
                for (SubstanceKey in : proc.inputs().keySet()) {
                    if (!in.id().equals(targetId)) {
                        up.putIfAbsent(in.id(), new GraphLink(in.id(), proc.id().toString(), false));
                    }
                }
            }
            if (consumes) {
                for (SubstanceKey out : proc.outputs().keySet()) {
                    if (!out.id().equals(targetId)) {
                        down.putIfAbsent(out.id(), new GraphLink(out.id(), proc.id().toString(), false));
                    }
                }
            }
        }

        for (EnvironmentSource src : registry.environmentSources()) {
            if (src.outputs().keySet().stream().anyMatch(k -> k.id().equals(targetId))) {
                up.putIfAbsent(src.id(), new GraphLink(src.id(), src.id().toString(), true));
            }
        }

        int items = 0;
        for (MaterialProfile profile : registry.profiles()) {
            if (profile.matter().keySet().stream().anyMatch(k -> k.id().equals(targetId))) items++;
        }
        int fluids = 0;
        for (FluidProfile fluid : registry.fluidProfiles()) {
            if (fluid.matter().keySet().stream().anyMatch(k -> k.id().equals(targetId))) fluids++;
        }

        return new ReactionGraph(
                List.copyOf(up.values()),
                List.copyOf(down.values()),
                items,
                fluids);
    }

    public static Set<SubstanceId> allIds(Snapshot snapshot) {
        Set<SubstanceId> ids = new LinkedHashSet<>();
        snapshot.periodicElements().forEach(e -> ids.add(e.definition().id()));
        snapshot.exoticElements().forEach(e -> ids.add(e.definition().id()));
        snapshot.compounds().forEach(e -> ids.add(e.definition().id()));
        snapshot.mixtures().forEach(e -> ids.add(e.definition().id()));
        return ids;
    }
}
