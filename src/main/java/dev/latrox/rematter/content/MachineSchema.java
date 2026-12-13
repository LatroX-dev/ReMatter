package dev.latrox.rematter.content;

import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** The single machine data schema. Data in any other shape is kept opaque: never interpreted, truncated or deleted. */
final class MachineSchema {
    static final int VERSION = 3;
    /** 0.8.x / 0.9.0 / 0.10.0 machines persisted 14 slots before Mass Compression (14) and Anchor Upgrade (15) were added. */
    static final int MIN_LEGACY_INVENTORY_SIZE = 14;
    private static final Set<String> POWER_KEYS = Set.of("energy");

    private MachineSchema() {}

    /** Null when stored machine data can be read; otherwise the reason it must stay opaque. */
    static @Nullable String rejection(Optional<Integer> schema, Optional<String> owner, Optional<Integer> storedItems, int inventorySize,
                                      Optional<Integer> storedTanks, int tankCount) {
        return rejection(schema, owner, storedItems, inventorySize, storedTanks, tankCount, Optional.empty());
    }

    static @Nullable String rejection(Optional<Integer> schema, Optional<String> owner, Optional<Integer> storedItems, int inventorySize,
                                      Optional<Integer> storedTanks, int tankCount, Optional<Tag> rawPower) {
        if (schema.isEmpty() || schema.get() != VERSION) return "unsupported schema " + schema.map(String::valueOf).orElse("(missing)");
        if (owner.isPresent() && owner(owner.get()) == null) return "malformed owner";
        if (storedItems.isEmpty()) return "unreadable items";
        boolean legacySlotUpgrade = inventorySize == MachineCellAccess.INVENTORY_SIZE
                && storedItems.get() >= MIN_LEGACY_INVENTORY_SIZE
                && storedItems.get() < inventorySize;
        if (storedItems.get() != inventorySize && !legacySlotUpgrade) {
            return storedItems.get() + " item slots instead of " + inventorySize;
        }
        if (storedTanks.isEmpty()) return "unreadable tank";
        if (storedTanks.get() != tankCount) return storedTanks.get() + " tanks instead of " + tankCount;
        if (rawPower.isPresent()) {
            String powerProblem = powerRejection(rawPower.get());
            if (powerProblem != null) return powerProblem;
        }
        return null;
    }

    /** Validates the persisted {@code power} compound so malformed or future energy shapes stay opaque instead of zeroing. */
    static @Nullable String powerRejection(Tag rawPower) {
        if (!(rawPower instanceof CompoundTag compound)) return "unreadable power";
        if (!POWER_KEYS.containsAll(compound.keySet())) return "unknown power fields";
        if (compound.contains("energy")) {
            if (!(compound.get("energy") instanceof IntTag) || compound.getIntOr("energy", -1) < 0) {
                return "unreadable power energy";
            }
        }
        return null;
    }

    /** Only the canonical UUID form that this mod writes. */
    static @Nullable UUID owner(String value) {
        try {
            UUID parsed = UUID.fromString(value);
            return parsed.toString().equals(value) ? parsed : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    /** A stored selection that could never be a choice identifier is dropped instead of reaching clients. */
    static String selection(String saved) {
        if (saved.isEmpty() || saved.length() > MachineSnapshot.MAX_CHOICE_ID_LENGTH) return "";
        String id = saved.startsWith(MachineChoices.FLUID_PREFIX) ? saved.substring(MachineChoices.FLUID_PREFIX.length())
                : saved.startsWith(PrimalReactorRecipes.MANIFEST_PREFIX) ? saved.substring(PrimalReactorRecipes.MANIFEST_PREFIX.length())
                : saved;
        return id.indexOf(':') > 0 && Identifier.tryParse(id) != null ? saved : "";
    }
}
