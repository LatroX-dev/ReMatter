package dev.latrox.rematter.content;

import java.util.Locale;
import net.minecraft.network.chat.Component;

/** Per-side item port behavior on a ReMatter Storage Bin (packed 3 bits per local face). */
public enum StorageBinSideMode {
    INPUT_OUTPUT(0x57CDDB),
    INPUT(0x6794F1),
    OUTPUT(0xDC894F),
    AUTO_EJECT(0x4FE18E),
    DISABLED(0x8F9AA6);

    private final int color;

    StorageBinSideMode(int color) { this.color = color; }

    public int color() { return 0xff000000 | color; }
    public String key() { return name().toLowerCase(Locale.ROOT); }
    public Component label() { return Component.translatable("port.rematter.bin_mode." + key()).withColor(color); }
    public Component meaning() { return Component.translatable("port.rematter.bin_meaning." + key()); }

    public boolean allowsInsert() { return this == INPUT_OUTPUT || this == INPUT; }
    public boolean allowsExtract() { return this == INPUT_OUTPUT || this == OUTPUT || this == AUTO_EJECT; }
    public boolean isAutoEject() { return this == AUTO_EJECT; }

    public StorageBinSideMode step(boolean forward) {
        var v = values();
        return v[Math.floorMod(ordinal() + (forward ? 1 : -1), v.length)];
    }

    public static StorageBinSideMode byIndex(int idx) {
        var v = values();
        return idx >= 0 && idx < v.length ? v[idx] : DISABLED;
    }

    /** Default: FRONT disabled (keeps display window clean), all other 5 faces INPUT_OUTPUT. */
    public static int defaultPacked() {
        int packed = 0;
        for (var side : MachinePortMode.Side.values()) {
            StorageBinSideMode mode = side == MachinePortMode.Side.FRONT ? DISABLED : INPUT_OUTPUT;
            packed |= (mode.ordinal() & 7) << (side.ordinal() * 3);
        }
        return packed;
    }

    public static StorageBinSideMode unpack(int packed, MachinePortMode.Side side) {
        return byIndex((packed >>> (side.ordinal() * 3)) & 7);
    }

    public static int pack(int current, MachinePortMode.Side side, StorageBinSideMode next) {
        int shift = side.ordinal() * 3;
        return (current & ~(7 << shift)) | ((next.ordinal() & 7) << shift);
    }

    public static boolean validPacked(int packed) {
        if (packed < 0 || (packed >>> 18) != 0) return false;
        int len = values().length;
        for (int i = 0; i < 6; i++) {
            if (((packed >>> (i * 3)) & 7) >= len) return false;
        }
        return unpack(packed, MachinePortMode.Side.FRONT) == DISABLED;
    }
}
