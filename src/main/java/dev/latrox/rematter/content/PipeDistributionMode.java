package dev.latrox.rematter.content;

import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;

/** Distribution policy used by a Transport Pipe connector arm when multiple equal-priority sinks exist. */
public enum PipeDistributionMode implements StringRepresentable {
    ROUND_ROBIN("round_robin"),
    NEAREST_FIRST("nearest_first"),
    FARTHEST_FIRST("farthest_first");

    private final String id;

    PipeDistributionMode(String id) { this.id = id; }

    @Override public String getSerializedName() { return id; }

    public Component label() {
        return Component.translatable("screen.rematter.pipe_connector.dist." + id);
    }

    public PipeDistributionMode next(boolean forward) {
        var all = values();
        return all[Math.floorMod(ordinal() + (forward ? 1 : -1), all.length)];
    }

    public static PipeDistributionMode byIndex(int idx) {
        var all = values();
        return idx >= 0 && idx < all.length ? all[idx] : ROUND_ROBIN;
    }

    public static boolean validName(String raw) {
        for (var m : values()) if (m.id.equals(raw)) return true;
        return false;
    }

    public static PipeDistributionMode load(String raw) {
        for (var m : values()) if (m.id.equals(raw)) return m;
        return ROUND_ROBIN;
    }
}
