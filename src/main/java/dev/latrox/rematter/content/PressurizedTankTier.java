package dev.latrox.rematter.content;

import java.util.Locale;

/** Four storage tiers for ReMatter Pressurized Tanks (64 B / 256 B / 1,024 B / 4,096 B). */
public enum PressurizedTankTier {
    BASIC("pressurized_tank", 64_000L, 1_000L),
    REINFORCED("reinforced_pressurized_tank", 256_000L, 4_000L),
    RESONANT("resonant_pressurized_tank", 1_024_000L, 16_000L),
    PRIMAL("primal_pressurized_tank", 4_096_000L, 64_000L);

    public static final long MAX_CAPACITY = PRIMAL.capacity;

    private final String id;
    private final long capacity;
    private final long networkRate;

    PressurizedTankTier(String id, long capacity, long networkRate) {
        this.id = id;
        this.capacity = capacity;
        this.networkRate = networkRate;
    }

    public String id() { return id; }
    public long capacity() { return capacity; }
    public long networkRate() { return networkRate; }
    public String translationKey() { return "block.rematter." + id; }

    public static PressurizedTankTier byName(String raw) {
        if (raw == null || raw.isEmpty()) return BASIC;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (PressurizedTankTier tier : values()) {
            if (tier.id.equals(lower) || tier.name().toLowerCase(Locale.ROOT).equals(lower)) return tier;
        }
        return BASIC;
    }
}
