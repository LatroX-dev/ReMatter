package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.Test;

final class MonitorWallStateTest {
    @Test
    void saveAndClientDataUseIdenticalBoundsForDimensionsAndDependentOffsets() {
        for (int w : new int[]{Integer.MIN_VALUE, 1, 3, 5, Integer.MAX_VALUE}) {
            for (int h : new int[]{Integer.MIN_VALUE, 1, 2, 3, Integer.MAX_VALUE}) {
                var saved = new CompoundTag();
                saved.putInt("wall_w", w);
                saved.putInt("wall_h", h);
                saved.putInt("wall_ox", Integer.MAX_VALUE);
                saved.putInt("wall_oy", Integer.MAX_VALUE);
                var update = new CompoundTag();
                update.putInt("ww", w);
                update.putInt("wh", h);
                update.putInt("ox", Integer.MAX_VALUE);
                update.putInt("oy", Integer.MAX_VALUE);
                var server = new MonitorWallState();
                var client = new MonitorWallState();
                server.load(saved);
                client.readUpdate(TagValueInput.create(ProblemReporter.DISCARDING, RegistryAccess.EMPTY, update));
                for (var wall : new MonitorWallState[]{server, client}) {
                    assertEquals(Math.clamp(w, 1, MatterMonitorWall.MAX_WIDTH), wall.width());
                    assertEquals(Math.clamp(h, 1, MatterMonitorWall.MAX_HEIGHT), wall.height());
                    assertEquals(wall.width() - 1, wall.offsetX());
                    assertEquals(wall.height() - 1, wall.offsetY());
                    assertEquals(!wall.multiPanel(), wall.isMaster());
                    assertEquals(1L, wall.generation());
                }
            }
        }
    }

    @Test
    void emptyUpdatesReplacePriorMembershipAndLockedPanelsCanStayDetached() {
        var wall = new MonitorWallState();
        var saved = new CompoundTag();
        saved.putInt("wall_w", 3);
        saved.putInt("wall_ox", 2);
        saved.putInt("wall_oy", -1);
        wall.load(saved);
        assertFalse(wall.isMaster());
        assertEquals(0, wall.offsetY());
        wall.reset(false);
        assertFalse(wall.linked());
        assertTrue(wall.isMaster());
        assertFalse(wall.multiPanel());
        wall.load(saved);
        wall.readUpdate(TagValueInput.create(ProblemReporter.DISCARDING, RegistryAccess.EMPTY, new CompoundTag()));
        assertTrue(wall.linked());
        assertTrue(wall.isMaster());
        assertFalse(wall.multiPanel());
    }
}
