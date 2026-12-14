package dev.latrox.rematter.chemistry;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure allowlist rules for harmless, container-free passive item metadata DataComponent IDs.
 * Items carrying only allowlisted passive components (with non-empty values in their component patch)
 * keep their exact 1:1 base material yield without any quality multiplier or state destruction.
 * Stateful, container, enchantment, durability, vanilla, and ReMatter components are always forbidden here.
 */
public final class PassiveComponents {
    public static final int MAX_ENTRIES = 512;
    public static final int MAX_ID_LENGTH = 128;

    public static final Set<String> DEFAULTS = Collections.unmodifiableSet(new TreeSet<>(Set.of(
            "quality_food:quality",
            "aquaculture:fish_weight",
            "aquaculture:fish_size",
            "starcatcher:caught_fish_info",
            "productivefarming:growth",
            "productivefarming:yield",
            "productivefarming:resistance",
            "productivefarming:mutability")));

    private static final Set<String> FORBIDDEN_NAMESPACES = Set.of("minecraft", "rematter");

    private static final Set<String> FORBIDDEN_COMPONENTS = Set.of(
            "aquaculture:rod_inventory",
            "starcatcher:bucketed_fish",
            "starcatcher:bait",
            "starcatcher:hook",
            "starcatcher:bobber",
            "starcatcher:modifiers",
            "starcatcher:netherite_upgraded",
            "productivefarming:is_lit",
            "productivefarming:charges",
            "productivefarming:pollen_block",
            "productivefarming:color");

    private static final List<String> FORBIDDEN_PREFIXES = List.of("starcatcher:tackle_box_");

    private PassiveComponents() {}

    public static boolean isValidId(String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID_LENGTH) return false;
        try {
            SubstanceId.parse(id);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static boolean isForbidden(String id) {
        if (id == null) return true;
        int colon = id.indexOf(':');
        if (colon <= 0) return true;
        String namespace = id.substring(0, colon);
        if (FORBIDDEN_NAMESPACES.contains(namespace) || FORBIDDEN_COMPONENTS.contains(id)) return true;
        for (String prefix : FORBIDDEN_PREFIXES) {
            if (id.startsWith(prefix)) return true;
        }
        return false;
    }

    public static boolean isValidAllowlistId(String id) {
        return isValidId(id) && !isForbidden(id);
    }

    public static String validateAllowlistId(String id) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("Invalid passive component ID: " + id);
        }
        if (isForbidden(id)) {
            throw new IllegalArgumentException("Forbidden passive component ID: " + id);
        }
        return id;
    }

    public static boolean isValidConfigEntry(Object value) {
        return value instanceof String id && isValidAllowlistId(id);
    }

    public static boolean isValidBlockEntry(Object value) {
        return value instanceof String id && isValidId(id);
    }
}
