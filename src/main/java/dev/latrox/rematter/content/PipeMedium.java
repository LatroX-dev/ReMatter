package dev.latrox.rematter.content;

import java.util.Locale;
import net.minecraft.util.StringRepresentable;

/** Transport medium carried by a ReMatter pipe; Fluid, Gas, and Item Pipes never cross-connect. */
public enum PipeMedium implements StringRepresentable {
    FLUID("fluid"),
    GAS("gas"),
    ITEM("item");

    private final String id;

    PipeMedium(String id) { this.id = id; }

    @Override public String getSerializedName() { return id; }
    public String id() { return id; }

    public static PipeMedium byName(String raw) {
        if (raw == null) return FLUID;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (var m : values()) if (m.id.equals(lower) || m.name().toLowerCase(Locale.ROOT).equals(lower)) return m;
        return FLUID;
    }
}
