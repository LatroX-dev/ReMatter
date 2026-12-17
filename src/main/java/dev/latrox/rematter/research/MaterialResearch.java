package dev.latrox.rematter.research;

import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Exact, curated family membership. This grants knowledge, never synthesis permission. */
public record MaterialResearch(String id, String name, Set<String> items, Set<SubstanceKey> substances,
                               boolean derive, boolean startingKnowledge, @Nullable DiscoveryTier discoveryTier,
                               String requiredDimension, long derivePrimal) {
    public static final int MAX_ID_LENGTH = 256;
    public static final int MAX_NAME_LENGTH = 512;
    public static final int MAX_ITEMS = 8_192;
    public static final int MAX_SUBSTANCES = 4_096;
    public MaterialResearch {
        SubstanceId.parse(id); items = Set.copyOf(items); substances = Set.copyOf(substances);
        if (id.length() > MAX_ID_LENGTH || utfLength(id) > MAX_ID_LENGTH
                || name.isBlank() || name.length() > MAX_NAME_LENGTH || utfLength(name) > MAX_NAME_LENGTH
                || items.isEmpty() || items.size() > MAX_ITEMS
                || substances.isEmpty() || substances.size() > MAX_SUBSTANCES
                || requiredDimension.length() > MAX_ID_LENGTH || utfLength(requiredDimension) > MAX_ID_LENGTH
                || derivePrimal < 4_000 || derivePrimal > 16_000)
            throw new IllegalArgumentException("Incomplete or out-of-bounds material research " + id);
        for (var item : items) {
            SubstanceId.parse(item);
            if (item.length() > MAX_ID_LENGTH || utfLength(item) > MAX_ID_LENGTH) {
                throw new IllegalArgumentException("Research item ID exceeds limit in " + id);
            }
        }
        if (!requiredDimension.isEmpty()) SubstanceId.parse(requiredDimension);
        for (var key : substances) {
            if (key.id().toString().equals("rematter:primal_matter")) {
                throw new IllegalArgumentException("Primal Matter cannot be learned as an ordinary material");
            }
            if (key.id().toString().length() > MAX_ID_LENGTH || utfLength(key.id().toString()) > MAX_ID_LENGTH) {
                throw new IllegalArgumentException("Research substance ID exceeds limit in " + id);
            }
        }
    }
    private static int utfLength(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }
    /** Multiplication saturates before clamp; even a malicious large profile cannot wrap to a cheap price. */
    public static long derivePrice(long matterSum) {
        if (matterSum <= 0) throw new IllegalArgumentException("Empty derivation");
        return matterSum >= 4_000 ? 16_000 : Math.max(4_000, Math.multiplyExact(4, matterSum));
    }
}
