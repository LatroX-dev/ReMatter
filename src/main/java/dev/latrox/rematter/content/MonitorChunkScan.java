package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/** One level's chunk-load events in a single server tick. Only positions survive a chunk scan. */
final class MonitorChunkScan {
    // A remote target can be 32 blocks away; the other half of a double chest can be one chunk farther.
    private static final int RADIUS = 3;

    record Panel(BlockPos pos, @Nullable BlockPos remote) {}

    @FunctionalInterface
    interface Refresh {
        void accept(BlockPos pos, boolean local);
    }

    private MonitorChunkScan() {}

    static void visit(Set<ChunkPos> loads, int margin, Function<ChunkPos, List<Panel>> snapshot, Refresh refresh) {
        var scanned = new HashMap<ChunkPos, List<Panel>>();
        // Preserve the per-event order of telemetry refreshes and local alarm notifications.
        var matches = new ArrayList<Panel>();
        var local = new java.util.BitSet();
        for (ChunkPos loaded : loads) {
            local.clear();
            matches.clear();
            for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    var chunk = new ChunkPos(loaded.x() + dx, loaded.z() + dz);
                    var panels = scanned.computeIfAbsent(chunk, snapshot);
                    if (panels.isEmpty()) continue;
                    boolean near = Math.abs(dx) <= 1 && Math.abs(dz) <= 1;
                    for (var panel : panels) {
                        if (near && withinMargin(panel.pos, loaded, margin)) {
                            local.set(matches.size());
                            matches.add(panel);
                        } else if (panel.remote != null && Math.abs((panel.remote.getX() >> 4) - loaded.x()) <= 1
                                && Math.abs((panel.remote.getZ() >> 4) - loaded.z()) <= 1) {
                            matches.add(panel);
                        }
                    }
                }
            }
            for (int i = 0; i < matches.size(); i++) refresh.accept(matches.get(i).pos, local.get(i));
        }
    }

    private static boolean withinMargin(BlockPos pos, ChunkPos chunk, int margin) {
        return pos.getX() >= chunk.getMinBlockX() - margin && pos.getX() <= chunk.getMaxBlockX() + margin
                && pos.getZ() >= chunk.getMinBlockZ() - margin && pos.getZ() <= chunk.getMaxBlockZ() + margin;
    }
}
