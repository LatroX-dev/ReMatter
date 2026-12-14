package dev.latrox.rematter.content;

import java.util.Locale;

/** Four throughput tiers shared by ReMatter Fluid Pipes (mB/t), Gas Pipes (u/t), and Item Pipes (items/cycle). */
public enum PipeTier {
    BASIC("", 1_000, 4, 20),
    REINFORCED("reinforced_", 8_000, 16, 10),
    RESONANT("resonant_", 64_000, 64, 5),
    PRIMAL("primal_", 512_000, 64, 1);

    private final String prefix;
    private final int ratePerTick;
    private final int itemBatchSize;
    private final int itemIntervalTicks;

    PipeTier(String prefix, int ratePerTick, int itemBatchSize, int itemIntervalTicks) {
        this.prefix = prefix;
        this.ratePerTick = ratePerTick;
        this.itemBatchSize = itemBatchSize;
        this.itemIntervalTicks = itemIntervalTicks;
    }

    public String prefix() { return prefix; }
    public int ratePerTick() { return ratePerTick; }
    public int itemBatchSize() { return itemBatchSize; }
    public int itemIntervalTicks() { return itemIntervalTicks; }

    public String blockId(PipeMedium medium) {
        return prefix + switch (medium) {
            case FLUID -> "fluid_pipe";
            case GAS -> "gas_pipe";
            case ITEM -> "item_pipe";
        };
    }

    public static PipeTier byName(String raw) {
        if (raw == null || raw.isEmpty()) return BASIC;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (var t : values()) {
            if (t.name().toLowerCase(Locale.ROOT).equals(lower) || t.prefix.equals(lower)) return t;
        }
        return BASIC;
    }
}
