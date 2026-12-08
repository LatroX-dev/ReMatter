package dev.latrox.rematter.network;

import dev.latrox.rematter.research.ResearchCatalogue;
import dev.latrox.rematter.research.ResearchData;
import java.util.Objects;

/** Read-only client display mirror of the server's public research family structure. */
public final class ClientResearchFamilies {
    private static volatile ResearchCatalogue current = ResearchCatalogue.EMPTY;
    private static volatile boolean synced;
    private static volatile long revision;

    private ClientResearchFamilies() {}

    public static ResearchCatalogue current() {
        return synced ? current : ResearchData.current();
    }

    public static long revision() {
        return revision;
    }

    public static void accept(ResearchCatalogue catalogue) {
        current = Objects.requireNonNull(catalogue);
        synced = true;
        revision++;
    }

    public static void clear() {
        current = ResearchCatalogue.EMPTY;
        synced = false;
        revision++;
    }
}
