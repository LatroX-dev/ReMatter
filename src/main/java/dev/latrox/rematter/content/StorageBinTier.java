package dev.latrox.rematter.content;

import java.util.Locale;
import org.jspecify.annotations.Nullable;

/** Four bulk single-item storage tiers matching ReMatter's Basic / Reinforced / Resonant / Primal progression. */
public enum StorageBinTier {
    BASIC("storage_bin", "", 4_096, 16),
    REINFORCED("reinforced_storage_bin", "reinforced_", 16_384, 32),
    RESONANT("resonant_storage_bin", "resonant_", 65_536, 64),
    PRIMAL("primal_storage_bin", "primal_", 1_048_576, 64);

    private final String id;
    private final String prefix;
    private final int capacity;
    private final int ejectBatchSize;

    StorageBinTier(String id, String prefix, int capacity, int ejectBatchSize) {
        this.id = id;
        this.prefix = prefix;
        this.capacity = capacity;
        this.ejectBatchSize = ejectBatchSize;
    }

    public String id() { return id; }
    public String prefix() { return prefix; }
    public int capacity() { return capacity; }
    public int ejectBatchSize() { return ejectBatchSize; }

    public @Nullable StorageBinTier next() {
        return switch (this) {
            case BASIC -> REINFORCED;
            case REINFORCED -> RESONANT;
            case RESONANT -> PRIMAL;
            case PRIMAL -> null;
        };
    }

    public static StorageBinTier byIndex(int idx) {
        var vals = values();
        return idx >= 0 && idx < vals.length ? vals[idx] : BASIC;
    }

    public static StorageBinTier byName(String raw) {
        if (raw == null || raw.isEmpty()) return BASIC;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (var t : values()) {
            if (t.id.equals(lower) || t.name().toLowerCase(Locale.ROOT).equals(lower)) return t;
        }
        return BASIC;
    }
}
