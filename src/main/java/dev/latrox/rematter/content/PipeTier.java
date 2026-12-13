package dev.latrox.rematter.content;

import java.util.Locale;

/** Four throughput tiers shared by ReMatter Fluid Pipes (mB/t) and Gas Pipes (u/t). */
public enum PipeTier {
    BASIC("", 1_000),
    REINFORCED("reinforced_", 8_000),
    RESONANT("resonant_", 64_000),
    PRIMAL("primal_", 512_000);

    private final String prefix;
    private final int ratePerTick;

    PipeTier(String prefix, int ratePerTick) {
        this.prefix = prefix;
        this.ratePerTick = ratePerTick;
    }

    public String prefix() { return prefix; }
    public int ratePerTick() { return ratePerTick; }

    public String blockId(PipeMedium medium) {
        return prefix + (medium == PipeMedium.FLUID ? "fluid_pipe" : "gas_pipe");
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
