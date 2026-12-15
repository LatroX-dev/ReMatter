package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

final class MonitorPanelSettingsTest {
    @Test
    void menuAndCardInputsAreNormalizedBeforeComparingOrApplyingThem() {
        var copper = SubstanceKey.of("rematter:copper", Phase.SOLID);
        var display = new MonitorPanelSettings.Display(null, null, null, -1, 120, true, false,
                null, Integer.MAX_VALUE, List.of(copper, copper), null);
        var panel = new MonitorPanelSettings();
        assertFalse(panel.hasCustomConfig());
        panel.apply(display);
        assertTrue(panel.hasCustomConfig());
        assertEquals(DisplayMode.SUBSTANCE, panel.displayMode);
        assertEquals(ThresholdMode.OFF, panel.thresholdMode);
        assertEquals(0, panel.warnThreshold);
        assertEquals(100, panel.critThreshold);
        assertEquals(StorageFilter.AUTO, panel.storageFilter);
        assertEquals(MatterMonitorBlockEntity.MAX_STORAGE_SLOT, panel.storageSlot);
        assertEquals(List.of(copper), panel.watchlist);
        assertEquals(MatterMonitorOptions.DEFAULT, panel.options);
        assertFalse(panel.seriesChanged(display));
        assertFalse(panel.styleChanged(display));
        assertFalse(panel.gridChanged(display));
    }

    @Test
    void styleAndWallGeometryChangesPreserveSamplesWhileTimingChangesInvalidateThem() {
        var panel = new MonitorPanelSettings();
        var options = MatterMonitorOptions.DEFAULT.withGrid(2, 1);
        var styled = new MonitorPanelSettings.Display(DisplayMode.SUBSTANCE, null, ThresholdMode.LOW_ALERT,
                20, 5, false, true, StorageFilter.AUTO, 0, List.of(), options);
        assertTrue(panel.gridChanged(styled));
        assertTrue(panel.styleChanged(styled));
        assertFalse(panel.seriesChanged(styled));
        panel.apply(styled);
        var faster = new MonitorPanelSettings.Display(DisplayMode.SUBSTANCE, null, ThresholdMode.LOW_ALERT,
                20, 5, false, true, StorageFilter.AUTO, 0, List.of(),
                options.withGraphWindow(MatterMonitorOptions.GraphWindow.FAST));
        assertFalse(panel.gridChanged(faster));
        assertTrue(panel.seriesChanged(faster));
    }

    @Test
    void wallElectionRechecksDistanceAndClearsAllStaleRemoteMetadata() {
        var source = new MonitorPanelSettings();
        source.customName = "Old master";
        var target = new BlockPos(MatterMonitorBlockEntity.MAX_REMOTE_RANGE, 0, 0);
        var block = Identifier.parse("rematter:chemical_tank");
        source.bind(target, Direction.DOWN, "  Tank  ", block, true);
        var next = new MonitorPanelSettings();
        next.customName = "New master";
        next.adopt(source, BlockPos.ZERO);
        assertEquals("New master", next.customName);
        assertEquals(DisplayMode.TANK_LEVEL, next.displayMode);
        assertEquals(target, next.remoteTargetPos);
        assertEquals(Direction.DOWN, next.remoteTargetFace);
        assertEquals("Tank", next.remoteTargetLabel);
        assertEquals(block, next.remoteTargetBlock);
        next.adopt(source, BlockPos.ZERO.west());
        assertNull(next.remoteTargetPos);
        assertEquals(Direction.UP, next.remoteTargetFace);
        assertEquals("", next.remoteTargetLabel);
        assertNull(next.remoteTargetBlock);
        next.adopt(source, target);
        assertNull(next.remoteTargetPos);
        assertEquals(target, source.remoteTargetPos);
    }

    @Test
    void bindingStorageKeepsAnExistingSubstanceWatchlist() {
        var panel = new MonitorPanelSettings();
        panel.watchlist = List.of(SubstanceKey.of("rematter:copper", Phase.SOLID));
        panel.bind(BlockPos.ZERO, Direction.SOUTH, "x".repeat(90), null, true);
        assertEquals(DisplayMode.SUBSTANCE, panel.displayMode);
        assertEquals(MatterMonitorBlockEntity.MAX_REMOTE_LABEL_LENGTH, panel.remoteTargetLabel.length());
    }
}
