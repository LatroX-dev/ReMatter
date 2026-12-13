package dev.latrox.rematter.api;

import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.Optional;
import net.minecraft.resources.Identifier;

/**
 * Extension hook for third-party mods wishing to register explicit, exact-ratio chemical/gas mappings
 * to ReMatter substances without altering ReMatter's core chemistry or synthesis allowlist.
 */
public interface ExternalChemicalAdapter {
    /** Unique adapter identifier (typically the registering mod's namespace:name). */
    Identifier id();

    /** Exact positive ratio mapping an external chemical identifier to a ReMatter substance key. */
    record ChemicalMapping(Identifier externalId, SubstanceKey substance, int unitsPerExternal) {
        public ChemicalMapping {
            if (externalId == null || substance == null || unitsPerExternal <= 0) {
                throw new IllegalArgumentException("Chemical mapping requires non-null ids and positive unitsPerExternal");
            }
        }
    }

    Optional<ChemicalMapping> resolveExternal(Identifier externalId);

    Optional<ChemicalMapping> resolveSubstance(SubstanceKey substance);
}
