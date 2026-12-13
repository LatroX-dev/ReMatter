package dev.latrox.rematter.api;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceDefinition;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKind;
import java.util.Map;
import java.util.Set;

/** Immutable public view of a registered ReMatter substance definition. */
public record SubstanceView(
        SubstanceId id,
        String translationKey,
        String symbol,
        SubstanceKind kind,
        Set<Phase> phases,
        Map<SubstanceId, Long> composition) {
    public SubstanceView {
        phases = Set.copyOf(phases);
        composition = Map.copyOf(composition);
    }

    public static SubstanceView of(SubstanceDefinition definition) {
        return new SubstanceView(
                definition.id(),
                definition.translationKey(),
                definition.symbol(),
                definition.kind(),
                definition.phases(),
                definition.composition().elements());
    }
}
