package dev.latrox.rematter.content;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/** Server-safe hook allowing active machines and Fluid Pumps to drive seamless client-side audio loops without loading client classes. */
public final class MachineClientAudio {
    @FunctionalInterface
    public interface Listener {
        void onActiveTick(Level level, BlockPos pos, MachineKind kind);
    }

    @FunctionalInterface
    public interface FluidPumpListener {
        void onFluidPumpActiveTick(Level level, BlockPos pos);
    }

    private static volatile @Nullable Listener listener;
    private static volatile @Nullable FluidPumpListener fluidPumpListener;

    private MachineClientAudio() {}

    public static void install(Listener handler) {
        listener = handler;
    }

    public static void installFluidPump(FluidPumpListener handler) {
        fluidPumpListener = handler;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, MachineKind kind) {
        tick(level, pos, state, kind, false);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, MachineKind kind, boolean muted) {
        if (muted || !state.getValue(MachineBlock.ACTIVE)) return;
        Listener current = listener;
        if (current != null && ((level.getGameTime() + pos.asLong()) & 3L) == 0L) {
            current.onActiveTick(level, pos, kind);
        }
    }

    public static void tickFluidPump(Level level, BlockPos pos, BlockState state) {
        if (!state.hasProperty(FluidPumpBlock.ACTIVE) || !state.getValue(FluidPumpBlock.ACTIVE)) return;
        FluidPumpListener current = fluidPumpListener;
        if (current != null && ((level.getGameTime() + pos.asLong()) & 3L) == 0L) {
            current.onFluidPumpActiveTick(level, pos);
        }
    }
}
