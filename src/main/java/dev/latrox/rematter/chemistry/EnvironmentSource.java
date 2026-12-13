package dev.latrox.rematter.chemistry;

import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Explicit renewable environment input, kept separate from element-conserving reactions. */
public record EnvironmentSource(SubstanceId id, Map<SubstanceKey, Long> outputs, long energy,
                                int ticks, Set<String> dimensions, boolean requiresOpenAir, String probeBelow,
                                Set<String> biomes, Set<String> biomeTags, int minY, int maxY) {
    public static final int UNBOUNDED_MIN_Y = Integer.MIN_VALUE;
    public static final int UNBOUNDED_MAX_Y = Integer.MAX_VALUE;

    public EnvironmentSource(SubstanceId id, Map<SubstanceKey, Long> outputs, long energy,
                             int ticks, Set<String> dimensions, boolean requiresOpenAir) {
        this(id, outputs, energy, ticks, dimensions, requiresOpenAir, "", Set.of(), Set.of(), UNBOUNDED_MIN_Y, UNBOUNDED_MAX_Y);
    }

    public EnvironmentSource(SubstanceId id, Map<SubstanceKey, Long> outputs, long energy,
                             int ticks, Set<String> dimensions, boolean requiresOpenAir, String probeBelow) {
        this(id, outputs, energy, ticks, dimensions, requiresOpenAir, probeBelow, Set.of(), Set.of(), UNBOUNDED_MIN_Y, UNBOUNDED_MAX_Y);
    }

    public EnvironmentSource {
        outputs = MatterAmounts.copy(outputs);
        dimensions = Set.copyOf(dimensions);
        probeBelow = probeBelow == null ? "" : probeBelow;
        biomes = biomes == null ? Set.of() : Set.copyOf(biomes);
        biomeTags = biomeTags == null ? Set.of() : Set.copyOf(biomeTags);
        if (id == null || outputs.isEmpty() || energy <= 0 || ticks <= 0 || dimensions.isEmpty())
            throw new IllegalArgumentException("An environment source requires output, energy, duration and dimensions");
        if (!probeBelow.isEmpty() && !probeBelow.matches("[a-z0-9_]+"))
            throw new IllegalArgumentException("Invalid probe_below selector: " + probeBelow);
        if (minY > maxY)
            throw new IllegalArgumentException("Environment source min_y exceeds max_y");
        for (var entry : outputs.entrySet()) {
            if (entry.getValue() > 1_000_000)
                throw new IllegalArgumentException("Environment sources produce bounded quantities only");
            if (probeBelow.isEmpty() && entry.getKey().phase() != Phase.GAS)
                throw new IllegalArgumentException("Atmospheric environment sources produce bounded gas quantities only");
        }
        dimensions.forEach(SubstanceId::parse);
        biomes.forEach(SubstanceId::parse);
        biomeTags.forEach(SubstanceId::parse);
    }

    public boolean deepExtraction() { return !probeBelow.isEmpty(); }
    public boolean hasBiomeConstraints() { return !biomes.isEmpty() || !biomeTags.isEmpty(); }
    public boolean hasAltitudeConstraints() { return minY != UNBOUNDED_MIN_Y || maxY != UNBOUNDED_MAX_Y; }
    public boolean hasSiteConstraints() { return hasBiomeConstraints() || hasAltitudeConstraints(); }

    public boolean matchesLocation(String dimension, BooleanSupplier openAir, Predicate<String> hasProbe) {
        if (hasSiteConstraints()) return false;
        return dimensions.contains(dimension)
                && (deepExtraction() ? hasProbe.test(probeBelow) : !requiresOpenAir || openAir.getAsBoolean());
    }

    public boolean matchesLocation(String dimension, BooleanSupplier openAir, Predicate<String> hasProbe,
                                   Supplier<String> biomeId, Predicate<String> hasBiomeTag, int y) {
        if (!dimensions.contains(dimension)) return false;
        if (y < minY || y > maxY) return false;
        if (hasBiomeConstraints()) {
            boolean biomeHit = !biomes.isEmpty() && biomes.contains(biomeId.get());
            if (!biomeHit) {
                boolean tagHit = false;
                for (String tag : biomeTags) {
                    if (hasBiomeTag.test(tag)) { tagHit = true; break; }
                }
                if (!tagHit) return false;
            }
        }
        return deepExtraction() ? hasProbe.test(probeBelow) : !requiresOpenAir || openAir.getAsBoolean();
    }

    public String translationKey() { return ProcessRecipe.translationKey(id); }
}
