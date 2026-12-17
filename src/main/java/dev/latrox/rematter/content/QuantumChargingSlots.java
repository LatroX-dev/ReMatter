package dev.latrox.rematter.content;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;

/** Stable slot bits for both the controller and its menu. The first four bit positions predate split charging. */
public final class QuantumChargingSlots {
    public static final int COUNT = 6;
    public static final int ALL = (1 << COUNT) - 1;
    static final int MAIN_HAND = 1, INVENTORY = 2, ARMOR = 4, ACCESSORIES = 8, OFF_HAND = 16, HOTBAR = 32;
    static final String KEY = "charging_slots";
    private static final String LEGACY = "charging_mask";

    private QuantumChargingSlots() {}

    /** A missing choice is off. Invalid or ambiguous data must keep the original controller locked. */
    static int read(CompoundTag raw) {
        if (raw.contains(KEY)) {
            if (raw.contains(LEGACY) || !(raw.get(KEY) instanceof IntTag slots)) return -1;
            return (slots.value() & ~ALL) == 0 ? slots.value() : -1;
        }
        if (!raw.contains(LEGACY)) return 0;
        if (!(raw.get(LEGACY) instanceof IntTag old) || (old.value() & ~15) != 0) return -1;
        // Previously the hand switch included the offhand and inventory covered all unselected hotbar slots.
        int mask = old.value();
        if ((mask & MAIN_HAND) != 0) mask |= OFF_HAND;
        if ((mask & INVENTORY) != 0) mask |= HOTBAR;
        return mask;
    }
}
