package dev.latrox.rematter.content;

import net.minecraft.util.StringRepresentable;

/** Straight-vs-junction center shape for minimalist 4x4 Transport Pipes. */
public enum PipeAxisShape implements StringRepresentable {
    JUNCTION("junction"),
    STRAIGHT_X("straight_x"),
    STRAIGHT_Y("straight_y"),
    STRAIGHT_Z("straight_z");

    private final String id;

    PipeAxisShape(String id) { this.id = id; }

    @Override public String getSerializedName() { return id; }

    public static PipeAxisShape of(boolean n, boolean s, boolean e, boolean w, boolean u, boolean d) {
        int count = (n ? 1 : 0) + (s ? 1 : 0) + (e ? 1 : 0) + (w ? 1 : 0) + (u ? 1 : 0) + (d ? 1 : 0);
        if (count == 2) {
            if (n && s) return STRAIGHT_Z;
            if (e && w) return STRAIGHT_X;
            if (u && d) return STRAIGHT_Y;
        }
        return JUNCTION;
    }
}
