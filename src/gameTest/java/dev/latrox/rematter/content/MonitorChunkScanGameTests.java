package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gametest.framework.GameTestHelper;

final class MonitorChunkScanGameTests {
    private MonitorChunkScanGameTests() {}

    static void denseChunkLoads(GameTestHelper h) {
        var loads = new HashSet<ChunkPos>();
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) loads.add(new ChunkPos(x, z));
        }
        for (int tick = 0; tick < 2; tick++) {
            var scans = new HashSet<ChunkPos>();
            MonitorChunkScan.visit(loads, 16, chunk -> {
                h.assertTrue(scans.add(chunk), "A chunk was scanned twice in one tick");
                return List.of();
            }, (pos, local) -> h.fail("There are no monitors"));
            h.assertTrue(scans.size() == 17 * 17, "The union of 121 adjacent load areas must contain 289 chunks");
            h.assertTrue(scans.contains(new ChunkPos(-8, -8)), "Missing negative edge");
            h.assertTrue(scans.contains(new ChunkPos(8, 8)), "Missing positive edge");
        }
        h.succeed();
    }

    static void overlappingLocalAndRemote(GameTestHelper h) {
        var panel = new BlockPos(-33, 64, 15);
        var target = panel.east(32);
        var anchor = new MonitorChunkScan.Panel(panel, target);
        var events = new ArrayList<Boolean>();
        var loads = new LinkedHashSet<>(List.of(new ChunkPos(0, 0), new ChunkPos(-2, 0)));
        MonitorChunkScan.visit(loads, 16, chunk -> chunk.equals(ChunkPos.containing(panel)) ? List.of(anchor) : List.of(),
                (pos, local) -> {
                    h.assertTrue(panel.equals(pos), "Wrong panel position");
                    events.add(local);
                });
        h.assertTrue(events.equals(List.of(false, true)), "Remote refresh must not suppress a later local alarm");
        var p = new BlockPos(16, 64, -1);
        var remote = new MonitorChunkScan.Panel(p.east(), new BlockPos(-1, 64, -1));
        var unrelated = new MonitorChunkScan.Panel(p.east(2), new BlockPos(-17, 64, 0));
        var matches = new ArrayList<BlockPos>();
        MonitorChunkScan.visit(Set.of(new ChunkPos(0, 0)), 1,
                chunk -> chunk.equals(ChunkPos.containing(p))
                        ? List.of(new MonitorChunkScan.Panel(p, null), remote, unrelated) : List.of(),
                (pos, local) -> {
                    matches.add(pos);
                    h.assertTrue(pos.equals(p) == local, "Only the panel within the margin should enqueue alarms");
                });
        h.assertTrue(matches.equals(List.of(p, p.east())), "Only local and adjacent remote targets may match");
        h.succeed();
    }
}
