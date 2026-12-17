package dev.latrox.rematter.content;

/** Stable preset IDs and an explicit tag for user-selected RGB, including black. */
public final class QuantumColor {
    public static final int PRESETS = 8;
    private static final int RGB_TAG = 1 << 24;

    private QuantumColor() {}
    public static boolean valid(int value) { return value >= 0 && value < PRESETS || custom(value); }
    public static boolean custom(int value) { return (value >>> 24) == 1; }
    public static int encode(int rgb) { return RGB_TAG | (rgb & (RGB_TAG - 1)); }
}
