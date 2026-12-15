package dev.latrox.rematter.client;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import dev.latrox.rematter.content.TerminalBatchPlanner.CatalogTarget;
import dev.latrox.rematter.content.TerminalBatchPlanner.TargetKind;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** Catalogue search for the route finder, independent of selection and scrolling. */
final class RouteTargets {
    private RouteTargets() {}

    enum FilterMode { ALL, MATERIALS, SUBSTANCES }

    static List<CatalogTarget> list(ChemistryRegistry shownCatalogue) {
        return TerminalBatchPlanner.listTargets(
                shownCatalogue,
                id -> {
                    Identifier k = Identifier.tryParse(id);
                    return k != null && BuiltInRegistries.ITEM.containsKey(k);
                },
                id -> {
                    Identifier k = Identifier.tryParse(id);
                    return k != null && BuiltInRegistries.FLUID.containsKey(k);
                },
                ClientResearchState::known,
                ClientResearchState::knownSubstance,
                ClientResearchState.enabled()).stream()
                .sorted(Comparator.comparing(CatalogTarget::unlocked).reversed()
                        .thenComparing(t -> targetDisplayName(t).getString(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    static @Nullable CatalogTarget find(ChemistryRegistry shownCatalogue, List<CatalogTarget> allTargets,
                                        @Nullable TargetKind kind, String id, @Nullable String phase) {
        String canonical = kind == TargetKind.SYNTHESIS_ITEM
                ? shownCatalogue.synthesisPolicy().canonicalTarget(id)
                : id;
        for (CatalogTarget t : allTargets) {
            if (kind != null && t.kind() != kind) continue;
            if (t.id().equals(id) || t.id().equals(canonical)) {
                if (phase == null || phase.isEmpty() || t.phase().equalsIgnoreCase(phase)) {
                    return t;
                }
            }
        }
        return null;
    }

    static List<CatalogTarget> filter(List<CatalogTarget> allTargets, FilterMode activeFilter, String query) {
        String q = query.strip().toLowerCase(Locale.ROOT);
        return allTargets.stream()
                .filter(t -> switch (activeFilter) {
                    case ALL -> true;
                    case MATERIALS -> t.kind() != TargetKind.SUBSTANCE;
                    case SUBSTANCES -> t.kind() == TargetKind.SUBSTANCE;
                })
                .filter(t -> q.isEmpty()
                        || targetDisplayName(t).getString().toLowerCase(Locale.ROOT).contains(q)
                        || t.id().toLowerCase(Locale.ROOT).contains(q)
                        || (t.kind() == TargetKind.SUBSTANCE
                                && SubstanceLabels.matchesSymbol(SubstanceLabels.iconLabel(t.id()), q)))
                .toList();
    }

    static Component targetDisplayName(CatalogTarget t) {
        return switch (t.kind()) {
            case SUBSTANCE -> {
                SubstanceKey key = parseSubstanceKey(t.id(), t.phase());
                yield key != null ? SubstanceNames.labelled(key) : Component.literal(t.id());
            }
            case SYNTHESIS_ITEM -> SubstanceNames.item(t.id());
            case SYNTHESIS_FLUID -> SubstanceNames.fluid(t.id());
        };
    }

    static @Nullable SubstanceKey parseSubstanceKey(String id, String phase) {
        try {
            return new SubstanceKey(SubstanceId.parse(id), Phase.valueOf(phase.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
