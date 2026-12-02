package dev.latrox.rematter.chemistry;

import java.util.Map;

/** Exact material for a whole item batch; optional separate synthesis cost still requires synthesis >= decomposition. */
public record MaterialProfile(
        String itemId,
        int itemCount,
        Map<SubstanceKey, Long> matter,
        Map<SubstanceKey, Long> synthesisMatter,
        long decompositionEnergy,
        long synthesisEnergy,
        int ticks) {
    public MaterialProfile {
        SubstanceId.parse(itemId);
        matter = MatterAmounts.copy(matter);
        synthesisMatter = (synthesisMatter == null || synthesisMatter.isEmpty()) ? matter : MatterAmounts.copy(synthesisMatter);
        if (itemCount < 1 || itemCount > 64 || matter.isEmpty() || decompositionEnergy <= 0 || synthesisEnergy <= 0 || ticks <= 0) {
            throw new IllegalArgumentException("A material profile requires matter, positive energy, and duration");
        }
        for (var entry : matter.entrySet()) {
            if (synthesisMatter.getOrDefault(entry.getKey(), 0L) < entry.getValue()) {
                throw new IllegalArgumentException("Synthesis matter must cover decomposition recovery for " + itemId + ": " + entry.getKey());
            }
        }
    }

    /** A profile whose synthesis cost equals its recovered decomposition matter. */
    public MaterialProfile(String itemId, int itemCount, Map<SubstanceKey, Long> matter,
                           long decompositionEnergy, long synthesisEnergy, int ticks) {
        this(itemId, itemCount, matter, matter, decompositionEnergy, synthesisEnergy, ticks);
    }

    /** A profile for exactly one item whose synthesis cost equals its recovered decomposition matter. */
    public MaterialProfile(String itemId, Map<SubstanceKey, Long> matter,
                           long decompositionEnergy, long synthesisEnergy, int ticks) {
        this(itemId, 1, matter, matter, decompositionEnergy, synthesisEnergy, ticks);
    }
}
