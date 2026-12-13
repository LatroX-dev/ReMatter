package dev.latrox.rematter.content;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Guards redstone signal queries against force-loading unloaded neighboring chunks across chunk edges. */
public final class RedstoneBoundary {
    private static final int SIGNAL_MARGIN = 3;

    private RedstoneBoundary() {}

    /** Returns true only when every chunk within redstone propagation margin around {@code pos} is currently loaded. */
    public static boolean signalAreaLoaded(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return true;
        var chunkSource = server.getChunkSource();
        int minCx = (pos.getX() - SIGNAL_MARGIN) >> 4;
        int maxCx = (pos.getX() + SIGNAL_MARGIN) >> 4;
        int minCz = (pos.getZ() - SIGNAL_MARGIN) >> 4;
        int maxCz = (pos.getZ() + SIGNAL_MARGIN) >> 4;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (chunkSource.getChunkNow(cx, cz) == null) return false;
            }
        }
        return true;
    }
}
