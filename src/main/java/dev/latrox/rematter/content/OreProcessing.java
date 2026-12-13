package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.MaterialProfile;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.chemistry.SynthesisPolicy;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Tiered mechanical and chemical ore enrichment in decomposition machines.
 * Mechanical enrichment ({@code Enrichment Upgrade}) runs in both the Decomposer and Industrial Decomposer;
 * chemical leaching ({@code O₂}, {@code HCl}, {@code H₂SO₄}) is exclusive to the Industrial Decomposer
 * and defaults to {@code Off}. Applies exclusively to non-synthesizable metal ores, raw ores, raw storage
 * blocks, mineral/chemistry/gem ore blocks, and Ancient Debris without item bloat or stacking exploits:
 * at most one tier applies per batch.
 */
public final class OreProcessing {
    public static final SubstanceKey OXYGEN = BuiltinChemistry.OXYGEN;
    public static final SubstanceKey HYDROGEN_CHLORIDE = SubstanceKey.of("rematter:hydrogen_chloride", Phase.GAS);
    public static final SubstanceKey SULFURIC_ACID = SubstanceKey.of("rematter:sulfuric_acid", Phase.GAS);
    public static final SubstanceKey NITRIC_ACID = SubstanceKey.of("rematter:nitric_acid", Phase.LIQUID);
    public static final long BASE_REAGENT_COST = 250L;

    private static final Pattern TOKEN_SPLIT = Pattern.compile("[_./]+");
    private static final Set<String> PRIMARY_METALS = Set.of(
            "aluminum", "boron", "chromium", "cinnabar", "copper", "gold", "iridium", "iron",
            "lead", "nickel", "osmium", "platinum", "plutonium", "quantium", "silver", "tin",
            "titanium", "uraninite", "uranium", "zinc"
    );
    private static final Set<String> ALLOWED_ORE_SUBSTANCES = Set.of(
            "aluminum", "arcanium", "astrion", "boron", "chromium", "cinderium", "cinnabar",
            "copper", "gold", "iridium", "iron", "lead", "netherium", "nickel", "osmium",
            "platinum", "plutonium", "quantium", "silicon", "silver", "tin", "titanium",
            "uraninite", "uranium", "zinc"
    );
    private static final Set<String> PRIMARY_MINERALS = Set.of(
            "arcanium", "coal", "crystalline_silica", "diamond", "emerald",
            "fluorite", "lapis", "netherium", "peridot", "ruby", "salt", "sapphire", "sulfur"
    );
    private static final Set<String> ALLOWED_MINERAL_SUBSTANCES = Set.of(
            "arcanium", "coal", "crystalline_silica", "diamond", "emerald",
            "fluorite", "lapis", "netherium", "peridot", "ruby", "salt", "sapphire", "silica", "sulfur"
    );

    private record ByproductSpec(SubstanceKey substance, long hclAmount, long acidAmount) {}

    private static final Map<String, ByproductSpec> BYPRODUCTS = Map.ofEntries(
            Map.entry("iron", byproduct("nickel", 125L, 250L)),
            Map.entry("copper", byproduct("gold", 100L, 200L)),
            Map.entry("gold", byproduct("silver", 125L, 250L)),
            Map.entry("silver", byproduct("lead", 125L, 250L)),
            Map.entry("lead", byproduct("silver", 125L, 250L)),
            Map.entry("nickel", byproduct("platinum", 75L, 150L)),
            Map.entry("tin", byproduct("iron", 125L, 250L)),
            Map.entry("zinc", byproduct("iron", 125L, 250L)),
            Map.entry("uranium", byproduct("lead", 125L, 250L)),
            Map.entry("uraninite", byproduct("lead", 125L, 250L)),
            Map.entry("platinum", byproduct("iridium", 75L, 150L)),
            Map.entry("osmium", byproduct("platinum", 75L, 150L)),
            Map.entry("aluminum", byproduct("iron", 125L, 250L)),
            Map.entry("titanium", byproduct("iron", 125L, 250L))
    );

    private OreProcessing() {}

    private static ByproductSpec byproduct(String path, long hclAmount, long acidAmount) {
        return new ByproductSpec(SubstanceKey.of("rematter:" + path, Phase.SOLID), hclAmount, acidAmount);
    }

    public enum InputKind {
        ORE, RAW, RAW_BLOCK, MINERAL_ORE;

        public int scale() {
            return this == RAW_BLOCK ? 9 : 1;
        }

        public boolean isOreBlock() {
            return this == ORE;
        }
    }

    public enum Tier {
        BASE("base", 2, 2, 100, 0, null),
        MECHANICAL("mechanical", 3, 5, 150, 0, null),
        OXYGEN("oxygen", 4, 6, 150, 0, OreProcessing.OXYGEN),
        HCL("hcl", 5, 8, 200, 4, OreProcessing.HYDROGEN_CHLORIDE),
        SULFURIC_ACID("sulfuric_acid", 6, 10, 250, 8, OreProcessing.SULFURIC_ACID),
        AQUA_REGIA("aqua_regia", 7, 12, 300, 12, OreProcessing.NITRIC_ACID);

        private final String id;
        private final int rawHalves;
        private final int oreHalves;
        private final int energyPercent;
        private final int requiredField;
        private final @Nullable SubstanceKey reagent;

        Tier(String id, int rawHalves, int oreHalves, int energyPercent, int requiredField, @Nullable SubstanceKey reagent) {
            this.id = id;
            this.rawHalves = rawHalves;
            this.oreHalves = oreHalves;
            this.energyPercent = energyPercent;
            this.requiredField = requiredField;
            this.reagent = reagent;
        }

        public String id() { return id; }
        public int multiplierHalves(InputKind kind) { return kind.isOreBlock() ? oreHalves : rawHalves; }
        public int energyPercent() { return energyPercent; }
        public int requiredField() { return requiredField; }
        public @Nullable SubstanceKey reagent() { return reagent; }

        public long reagentCost(InputKind kind) {
            return reagent == null ? 0L : Math.multiplyExact(BASE_REAGENT_COST, kind.scale());
        }

        public Map<SubstanceKey, Long> reagentCosts(InputKind kind) {
            if (this == AQUA_REGIA) {
                long cost = Math.multiplyExact(BASE_REAGENT_COST, kind.scale());
                return Map.of(OreProcessing.HYDROGEN_CHLORIDE, cost, OreProcessing.NITRIC_ACID, cost);
            }
            return reagent == null ? Map.of() : Map.of(reagent, reagentCost(kind));
        }

        public long scaledEnergy(long baseEnergy) {
            if (energyPercent == 100) return baseEnergy;
            if (energyPercent % 50 == 0) return scaleHalves(baseEnergy, energyPercent / 50);
            return Math.multiplyExact(baseEnergy, energyPercent) / 100L;
        }
    }

    public enum LeachingMode {
        OFF("off"),
        AUTO("auto"),
        OXYGEN("oxygen"),
        HCL("hcl"),
        SULFURIC_ACID("sulfuric_acid"),
        AQUA_REGIA("aqua_regia");

        private final String id;

        LeachingMode(String id) {
            this.id = id;
        }

        public String id() { return id; }

        public static @Nullable LeachingMode tryLoad(@Nullable String raw) {
            if (raw == null || raw.isEmpty()) return null;
            String normalized = raw.toLowerCase(Locale.ROOT);
            for (var mode : values()) {
                if (mode.id.equals(normalized)) return mode;
            }
            return null;
        }

        public static LeachingMode load(@Nullable String raw) {
            LeachingMode parsed = tryLoad(raw);
            return parsed != null ? parsed : OFF;
        }

        public boolean allowed(boolean industrial) {
            return switch (this) {
                case OFF -> true;
                case AUTO, OXYGEN, HCL, SULFURIC_ACID, AQUA_REGIA -> industrial;
            };
        }

        public LeachingMode clamp(boolean industrial) {
            return allowed(industrial) ? this : OFF;
        }

        public LeachingMode next(boolean industrial) {
            if (!industrial) return OFF;
            var all = values();
            int start = ordinal();
            for (int offset = 1; offset <= all.length; offset++) {
                var candidate = all[(start + offset) % all.length];
                if (candidate.allowed(true)) return candidate;
            }
            return OFF;
        }

        public @Nullable Tier explicitTier() {
            return switch (this) {
                case OXYGEN -> Tier.OXYGEN;
                case HCL -> Tier.HCL;
                case SULFURIC_ACID -> Tier.SULFURIC_ACID;
                case AQUA_REGIA -> Tier.AQUA_REGIA;
                case AUTO, OFF -> null;
            };
        }
    }

    public record Plan(InputKind inputKind, Tier tier, Map<SubstanceKey, Long> inputs,
                       Map<SubstanceKey, Long> outputs, long energy, String restriction) {
        public Plan {
            inputs = Map.copyOf(inputs);
            outputs = Map.copyOf(outputs);
            restriction = restriction == null ? "" : restriction;
        }
    }

    /** Classifies a single-item, non-synthesizable metal ore, raw ore, raw storage block, mineral/gem ore, or debris. */
    public static Optional<InputKind> classify(MaterialProfile profile, SynthesisPolicy policy) {
        if (profile.itemCount() != 1) return Optional.empty();
        if (policy.allowsItem(profile.itemId()) || policy.allowsItem(policy.canonicalTarget(profile.itemId()))) {
            return Optional.empty();
        }
        var matter = profile.matter();
        if (matter.isEmpty()) return Optional.empty();
        boolean allMetalAllowed = true, hasPrimaryMetal = false;
        boolean allMineralAllowed = true, hasPrimaryMineral = false;
        for (var entry : matter.entrySet()) {
            var key = entry.getKey();
            if (key.phase() != Phase.SOLID || !"rematter".equals(key.id().namespace())) return Optional.empty();
            String path = key.id().path();
            if (!ALLOWED_ORE_SUBSTANCES.contains(path)) allMetalAllowed = false;
            else if (PRIMARY_METALS.contains(path)) hasPrimaryMetal = true;
            if (!ALLOWED_MINERAL_SUBSTANCES.contains(path)) allMineralAllowed = false;
            else if (PRIMARY_MINERALS.contains(path)) hasPrimaryMineral = true;
        }
        String itemId = profile.itemId();
        int sep = itemId.indexOf(':');
        String itemPath = (sep >= 0 ? itemId.substring(sep + 1) : itemId).toLowerCase(Locale.ROOT);
        List<String> tokens = List.of(TOKEN_SPLIT.split(itemPath));
        boolean hasRaw = tokens.contains("raw");
        boolean hasBlock = tokens.contains("block") || tokens.contains("blocks");
        boolean hasOre = tokens.contains("ore") || tokens.contains("ores");
        if (allMetalAllowed && hasPrimaryMetal) {
            if (hasRaw && hasBlock) return Optional.of(InputKind.RAW_BLOCK);
            if (hasRaw && (!hasOre || itemPath.endsWith("_raw_ore"))) return Optional.of(InputKind.RAW);
            if (hasOre) return Optional.of(InputKind.ORE);
            return Optional.empty();
        }
        if (allMineralAllowed && hasPrimaryMineral) {
            if ("ancient_debris".equals(itemPath) || (hasOre && !hasRaw)) {
                return Optional.of(InputKind.MINERAL_ORE);
            }
        }
        return Optional.empty();
    }

    /** Resolves the effective ore-processing batch plan, or empty if the machine/item does not qualify. */
    public static Optional<Plan> resolve(ChemistryRegistry registry, MaterialProfile profile, MachineKind kind,
                                         boolean hasUpgrade, int industrialField, LeachingMode rawMode,
                                         @Nullable MatterStore store, ToLongFunction<SubstanceKey> reserveLookup) {
        if (!kind.decomposition()) return Optional.empty();
        var kindOpt = classify(profile, registry.synthesisPolicy());
        if (kindOpt.isEmpty()) return Optional.empty();
        InputKind inputKind = kindOpt.get();
        boolean industrial = kind == MachineKind.INDUSTRIAL_DECOMPOSER;
        LeachingMode mode = rawMode.clamp(industrial);

        Tier chosen;
        String restriction = "";
        if (mode == LeachingMode.OFF) {
            chosen = hasUpgrade ? Tier.MECHANICAL : Tier.BASE;
        } else if (mode == LeachingMode.AUTO) {
            if (industrial && industrialField >= Tier.AQUA_REGIA.requiredField()
                    && hasUsableReagent(registry, Tier.AQUA_REGIA, inputKind, store, reserveLookup)) {
                chosen = Tier.AQUA_REGIA;
            } else if (industrial && industrialField >= Tier.SULFURIC_ACID.requiredField()
                    && hasUsableReagent(registry, Tier.SULFURIC_ACID, inputKind, store, reserveLookup)) {
                chosen = Tier.SULFURIC_ACID;
            } else if (industrial && industrialField >= Tier.HCL.requiredField()
                    && hasUsableReagent(registry, Tier.HCL, inputKind, store, reserveLookup)) {
                chosen = Tier.HCL;
            } else if (industrial && hasUsableReagent(registry, Tier.OXYGEN, inputKind, store, reserveLookup)) {
                chosen = Tier.OXYGEN;
            } else if (hasUpgrade) {
                chosen = Tier.MECHANICAL;
            } else {
                chosen = Tier.BASE;
            }
        } else {
            chosen = mode.explicitTier();
            if (chosen.requiredField() > 0 && (!industrial || industrialField < chosen.requiredField())) {
                restriction = "requires_field";
            }
        }

        Map<SubstanceKey, Long> inputs = chosen.reagentCosts(inputKind);
        Map<SubstanceKey, Long> outputs = computeOutputs(registry, profile, inputKind, chosen);
        long energy = chosen.scaledEnergy(profile.decompositionEnergy());
        return Optional.of(new Plan(inputKind, chosen, inputs, outputs, energy, restriction));
    }

    private static boolean hasUsableReagent(ChemistryRegistry registry, Tier tier, InputKind kind,
                                            @Nullable MatterStore store, ToLongFunction<SubstanceKey> reserveLookup) {
        var costs = tier.reagentCosts(kind);
        if (costs.isEmpty() || store == null) return false;
        for (var entry : costs.entrySet()) {
            SubstanceKey reagent = entry.getKey();
            if (!registry.isKnown(reagent)) return false;
            long reserve = Math.max(0L, reserveLookup.applyAsLong(reagent));
            long usable = Math.max(0L, store.amount(reagent) - reserve);
            if (usable < entry.getValue()) return false;
        }
        return true;
    }

    private static long scaleHalves(long amount, int halves) {
        long whole = Math.multiplyExact(amount, halves / 2L);
        return (halves & 1) == 0 ? whole : Math.addExact(whole, amount / 2L);
    }

    private static Map<SubstanceKey, Long> computeOutputs(ChemistryRegistry registry, MaterialProfile profile,
                                                          InputKind inputKind, Tier tier) {
        int halves = tier.multiplierHalves(inputKind);
        TreeMap<SubstanceKey, Long> out = new TreeMap<>();
        profile.matter().forEach((key, amount) -> out.put(key, scaleHalves(amount, halves)));
        if (tier == Tier.HCL || tier == Tier.SULFURIC_ACID || tier == Tier.AQUA_REGIA) {
            if (inputKind != InputKind.MINERAL_ORE) {
                String primary = primaryMetal(profile);
                if (primary != null) {
                    ByproductSpec spec = BYPRODUCTS.get(primary);
                    if (spec != null && registry.isKnown(spec.substance())) {
                        long base = tier == Tier.AQUA_REGIA ? Math.multiplyExact(spec.acidAmount(), 3L) / 2L
                                : tier == Tier.SULFURIC_ACID ? spec.acidAmount() : spec.hclAmount();
                        long scaled = Math.multiplyExact(base, inputKind.scale());
                        if (scaled > 0L) out.merge(spec.substance(), scaled, Math::addExact);
                    }
                }
            }
            if (inputKind.isOreBlock() && registry.isKnown(BuiltinChemistry.SILICA)) {
                long silica = tier == Tier.AQUA_REGIA ? 375L : tier == Tier.SULFURIC_ACID ? 250L : 125L;
                out.merge(BuiltinChemistry.SILICA, silica, Math::addExact);
            }
        }
        return out;
    }

    private static @Nullable String primaryMetal(MaterialProfile profile) {
        return profile.matter().entrySet().stream()
                .filter(e -> e.getKey().phase() == Phase.SOLID
                        && "rematter".equals(e.getKey().id().namespace())
                        && PRIMARY_METALS.contains(e.getKey().id().path()))
                .max(Comparator.<Map.Entry<SubstanceKey, Long>>comparingLong(Map.Entry::getValue)
                        .thenComparing(e -> e.getKey().id(), Comparator.reverseOrder()))
                .map(e -> e.getKey().id().path())
                .orElse(null);
    }
}
