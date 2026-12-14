package dev.latrox.rematter.content;

import dev.latrox.rematter.content.MachinePortMode.Side;
import net.neoforged.neoforge.model.data.ModelProperty;
import org.jspecify.annotations.Nullable;

/**
 * Which sides of a device can be a connection at all. Cables, every capability, direct neighbour links, the side
 * configuration, the saved data, the update tag and the drawn port plates read this one table.
 */
public final class PortSides {
    /** How the closed top of a sealed device behaves. */
    public enum SealedTop {
        /** A normal connection that starts as Automatic, like the other sides. */
        CONNECTION,
        /** A normal connection that starts Disabled: the top stays a plain face until the owner enables it. */
        OPT_IN,
        /** Never a connection. */
        CLOSED
    }
    /** The one switch for the top of sealed devices. The asset generators read this line. */
    public static final SealedTop SEALED_TOP = SealedTop.OPT_IN;

    /** Why a side carries no connection; the settings screen names the reason. */
    public enum Closed { FRONT, OPEN_TOP, CLOSED_TOP, BACK_ONLY, STRUCTURE, ENVIRONMENTAL }

    /** Appearance of all six sides: four bits per side, the ordinal of its {@link PortAppearance}. */
    public static final ModelProperty<Integer> PLATES = new ModelProperty<>();

    private PortSides() {}

    public static boolean available(MachineKind kind, Side side) { return closed(kind, side) == null; }

    /** The reason a side is closed, or null for a side that can be a connection. */
    public static @Nullable Closed closed(MachineKind kind, Side side) {
        if (IndustrialStructure.isIndustrial(kind)) return Closed.STRUCTURE;
        if (side == Side.FRONT) return Closed.FRONT;
        if (kind == MachineKind.TERMINAL) return side == Side.BACK ? null : Closed.BACK_ONLY;
        if (kind == MachineKind.THERMAL_GRADIENT_GENERATOR) {
            return (side == Side.TOP || side == Side.BOTTOM) ? Closed.ENVIRONMENTAL : null;
        }
        if (kind == MachineKind.PHOTOVOLTAIC_GENERATOR) {
            if (side == Side.TOP) return Closed.ENVIRONMENTAL;
            return side == Side.BOTTOM ? null : Closed.STRUCTURE;
        }
        if (kind == MachineKind.WIND_GENERATOR || kind == MachineKind.RESONANCE_GENERATOR) {
            return side == Side.TOP ? Closed.STRUCTURE : null;
        }
        if (side != Side.TOP) return null;
        if (kind.openTop()) return Closed.OPEN_TOP;
        return SEALED_TOP == SealedTop.CLOSED ? Closed.CLOSED_TOP : null;
    }

    /** The role of a side nobody has configured. */
    public static MachinePortMode initial(MachineKind kind, Side side) {
        if (!available(kind, side)) return MachinePortMode.DISABLED;
        boolean optIn = side == Side.TOP && SEALED_TOP == SealedTop.OPT_IN && kind != MachineKind.TERMINAL;
        return optIn ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC;
    }

    /** Energy Cubes are the exception: their four identical sides, top and bottom are all connections. */
    public static boolean energyCube(Side side) { return true; }

    /** Allowed per-side port modes for non-front faces of a Pressurized Tank. */
    public static final java.util.List<MachinePortMode> TANK_PORT_MODES = java.util.List.of(
            MachinePortMode.AUTOMATIC,
            MachinePortMode.FLUID_INPUT,
            MachinePortMode.FLUID_OUTPUT,
            MachinePortMode.CHEMICAL,
            MachinePortMode.MATTER,
            MachinePortMode.DISABLED);

    /** Strict validator for packed Pressurized Tank port nibbles (rejects upper bits, out-of-range ordinals, non-DISABLED front). */
    public static boolean validPackedTankPorts(int packed) {
        if ((packed & ~0x00FFFFFF) != 0) return false;
        MachinePortMode[] modes = MachinePortMode.values();
        for (Side side : Side.values()) {
            int rawIdx = (packed >>> (side.ordinal() * 4)) & 0xF;
            if (rawIdx >= modes.length) return false;
            MachinePortMode mode = modes[rawIdx];
            if (side == Side.FRONT) {
                if (mode != MachinePortMode.DISABLED) return false;
            } else if (!TANK_PORT_MODES.contains(mode)) {
                return false;
            }
        }
        return true;
    }

    public static final java.util.List<MachinePortMode> FLUID_PUMP_PORT_MODES = java.util.List.of(
            MachinePortMode.AUTOMATIC, MachinePortMode.POWER, MachinePortMode.FLUID_OUTPUT,
            MachinePortMode.REDSTONE, MachinePortMode.DISABLED);

    public static final java.util.List<MachinePortMode> CHARGING_PAD_PORT_MODES = java.util.List.of(
            MachinePortMode.AUTOMATIC, MachinePortMode.POWER, MachinePortMode.ITEM_INPUT,
            MachinePortMode.ITEM_OUTPUT, MachinePortMode.REDSTONE, MachinePortMode.DISABLED);

    public static final java.util.List<MachinePortMode> MATTER_VOID_PORT_MODES = java.util.List.of(
            MachinePortMode.AUTOMATIC, MachinePortMode.ITEM_INPUT, MachinePortMode.FLUID_INPUT,
            MachinePortMode.CHEMICAL, MachinePortMode.REDSTONE, MachinePortMode.DISABLED);

    public static int sanitizeFluidPumpPorts(int raw) {
        return pack(side -> {
            if (side == Side.BOTTOM || side == Side.FRONT || side == Side.TOP) return MachinePortMode.DISABLED;
            var mode = unpack(raw, side);
            return FLUID_PUMP_PORT_MODES.contains(mode) ? mode : MachinePortMode.AUTOMATIC;
        });
    }

    public static int sanitizeChargingPadPorts(int raw) {
        return pack(side -> {
            if (side != Side.BOTTOM) return MachinePortMode.DISABLED;
            var mode = unpack(raw, side);
            return CHARGING_PAD_PORT_MODES.contains(mode) ? mode : MachinePortMode.AUTOMATIC;
        });
    }

    public static int sanitizeMatterVoidPorts(int raw) {
        return pack(side -> {
            if (side == Side.FRONT) return MachinePortMode.DISABLED;
            var mode = unpack(raw, side);
            return MATTER_VOID_PORT_MODES.contains(mode) ? mode : MachinePortMode.AUTOMATIC;
        });
    }

    /** Strict canonical validator for Fluid Pump packed port nibbles (rejects upper bits, invalid ordinals, non-DISABLED front/top/bottom). */
    public static boolean validPackedFluidPumpPorts(int packed) {
        if ((packed & ~0x00FFFFFF) != 0) return false;
        MachinePortMode[] modes = MachinePortMode.values();
        for (Side side : Side.values()) {
            int rawIdx = (packed >>> (side.ordinal() * 4)) & 0xF;
            if (rawIdx >= modes.length) return false;
            MachinePortMode mode = modes[rawIdx];
            if (side == Side.FRONT || side == Side.TOP || side == Side.BOTTOM) {
                if (mode != MachinePortMode.DISABLED) return false;
            } else if (!FLUID_PUMP_PORT_MODES.contains(mode)) {
                return false;
            }
        }
        return true;
    }

    /** Strict canonical validator for Charging Pad packed port nibbles (only BOTTOM may be non-DISABLED). */
    public static boolean validPackedChargingPadPorts(int packed) {
        if ((packed & ~0x00FFFFFF) != 0) return false;
        MachinePortMode[] modes = MachinePortMode.values();
        for (Side side : Side.values()) {
            int rawIdx = (packed >>> (side.ordinal() * 4)) & 0xF;
            if (rawIdx >= modes.length) return false;
            MachinePortMode mode = modes[rawIdx];
            if (side != Side.BOTTOM) {
                if (mode != MachinePortMode.DISABLED) return false;
            } else if (!CHARGING_PAD_PORT_MODES.contains(mode)) {
                return false;
            }
        }
        return true;
    }

    /** Strict canonical validator for Matter Annihilator packed port nibbles (FRONT permanently DISABLED). */
    public static boolean validPackedMatterVoidPorts(int packed) {
        if ((packed & ~0x00FFFFFF) != 0) return false;
        MachinePortMode[] modes = MachinePortMode.values();
        for (Side side : Side.values()) {
            int rawIdx = (packed >>> (side.ordinal() * 4)) & 0xF;
            if (rawIdx >= modes.length) return false;
            MachinePortMode mode = modes[rawIdx];
            if (side == Side.FRONT) {
                if (mode != MachinePortMode.DISABLED) return false;
            } else if (!MATTER_VOID_PORT_MODES.contains(mode)) {
                return false;
            }
        }
        return true;
    }

    public static int pack(java.util.function.Function<Side, MachinePortMode> roles) {
        int packed = 0;
        for (Side side : Side.values()) packed |= roles.apply(side).ordinal() << (4 * side.ordinal());
        return packed;
    }
    public static MachinePortMode unpack(int packed, Side side) {
        return MachinePortMode.byIndex(packed >>> (4 * side.ordinal()) & 15);
    }
    public static int with(int packed, Side side, MachinePortMode next) {
        int shift = 4 * side.ordinal();
        return (packed & ~(15 << shift)) | ((next.ordinal() & 15) << shift);
    }
    public static int packAppearances(java.util.function.Function<Side, PortAppearance> appearances) {
        int packed = 0;
        for (Side side : Side.values()) packed |= appearances.apply(side).ordinal() << (4 * side.ordinal());
        return packed;
    }
    public static PortAppearance appearance(int packed, Side side) {
        return PortAppearance.byIndex(packed >>> (4 * side.ordinal()) & 15);
    }
}
