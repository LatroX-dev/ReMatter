package dev.latrox.rematter.content;

import java.util.Locale;

/** Player-configured per-side override on a Transport Pipe, cycled with the Matter Wrench in PORTS mode. */
public enum PipeSideOverride {
    AUTO("auto"),
    EXTRACT("extract"),
    INSERT("insert"),
    DISABLED("disabled");

    private final String id;

    PipeSideOverride(String id) { this.id = id; }

    public String id() { return id; }
    public String getSerializedName() { return id; }

    public PipeSideOverride step(boolean forward) {
        var v = values();
        return v[Math.floorMod(ordinal() + (forward ? 1 : -1), v.length)];
    }

    public static PipeSideOverride byIndex(int idx) {
        var v = values();
        return idx >= 0 && idx < v.length ? v[idx] : AUTO;
    }

    public static PipeSideOverride load(String raw) {
        if (raw == null || raw.isEmpty()) return AUTO;
        String lower = raw.toLowerCase(Locale.ROOT);
        for (var v : values()) if (v.id.equals(lower)) return v;
        return AUTO;
    }
}
