package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.AlertLevel;
import dev.latrox.rematter.content.MatterMonitorOptions.AccentTheme;
import dev.latrox.rematter.content.MatterMonitorOptions.GraphScale;
import dev.latrox.rematter.content.MatterMonitorOptions.GraphWindow;
import dev.latrox.rematter.content.MatterMonitorOptions.ListSort;
import dev.latrox.rematter.content.MatterMonitorOptions.RedstoneAlertRule;
import dev.latrox.rematter.content.MatterMonitorOptions.TextDensity;
import dev.latrox.rematter.content.MatterMonitorOptions.ValueFormat;
import dev.latrox.rematter.content.MatterMonitorWall.GridCoord;
import dev.latrox.rematter.content.MatterMonitorWall.GridSize;
import dev.latrox.rematter.content.MatterMonitorWall.WallRect;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

final class Rev7MonitorTest {

    @Test
    void customGridPartitioningIsolatesAdjacentWallsAndProtectsExplicitAnchors() {
        // 6x2 block of linked tiles: cols 0..5, rows 0..1
        Set<GridCoord> cells = new HashSet<>();
        for (int c = 0; c < 6; c++) {
            for (int r = 0; r < 2; r++) {
                cells.add(new GridCoord(c, r));
            }
        }
        // Wall A at (0,0) fixed 2x2, Wall B at (2,0) fixed 3x2, remaining col 5 auto 1x2
        Map<GridCoord, GridSize> anchors = Map.of(
                new GridCoord(0, 0), new GridSize(2, 2),
                new GridCoord(2, 0), new GridSize(3, 2));
        List<WallRect> rects = MatterMonitorWall.partitionRectangles(cells, anchors);
        assertEquals(3, rects.size());
        assertTrue(rects.contains(new WallRect(0, 0, 2, 2)));
        assertTrue(rects.contains(new WallRect(2, 0, 3, 2)));
        assertTrue(rects.contains(new WallRect(5, 0, 1, 2)));

        // Adding a new Auto tile to the LEFT (-1, 0) must NEVER steal (0, 0) from Wall A
        cells.add(new GridCoord(-1, 0));
        List<WallRect> withLeft = MatterMonitorWall.partitionRectangles(cells, anchors);
        assertEquals(4, withLeft.size());
        assertTrue(withLeft.contains(new WallRect(0, 0, 2, 2)));
        assertTrue(withLeft.contains(new WallRect(-1, 0, 1, 1)));

        // Explicit 3x1 anchor at (0,0) next to explicit 2x2 anchor at (2,0) stops cleanly at col 1 without eating (2,0)
        Set<GridCoord> collideCells = new HashSet<>();
        for (int c = 0; c < 4; c++) {
            collideCells.add(new GridCoord(c, 0));
            if (c >= 2) collideCells.add(new GridCoord(c, 1));
        }
        Map<GridCoord, GridSize> collideAnchors = Map.of(
                new GridCoord(0, 0), new GridSize(3, 1),
                new GridCoord(2, 0), new GridSize(2, 2));
        List<WallRect> nonStealing = MatterMonitorWall.partitionRectangles(collideCells, collideAnchors);
        assertEquals(2, nonStealing.size());
        assertTrue(nonStealing.contains(new WallRect(0, 0, 2, 1)));
        assertTrue(nonStealing.contains(new WallRect(2, 0, 2, 2)));
    }

    @Test
    void chartBoundsAutoZoomAndFixedBoundsBehaveDeterministically() {
        byte[] gentle = {48, 49, 50, 51, 50, 49};
        assertArrayEquals(new int[]{0, 100}, MatterMonitorOptions.computeChartBounds(gentle, GraphScale.FIXED_100));
        int[] zoomed = MatterMonitorOptions.computeChartBounds(gentle, GraphScale.AUTO_ZOOM);
        assertTrue(zoomed[0] >= 0 && zoomed[1] <= 100);
        assertTrue(zoomed[1] - zoomed[0] >= 10, "Auto-zoom keeps at least a 10% span so flat lines stay readable");
        assertTrue(zoomed[0] <= 48 && zoomed[1] >= 51);

        byte[] zeroFlat = {0, 0, 0};
        assertArrayEquals(new int[]{0, 10}, MatterMonitorOptions.computeChartBounds(zeroFlat, GraphScale.AUTO_ZOOM));
        byte[] topFlat = {100, 100};
        assertArrayEquals(new int[]{90, 100}, MatterMonitorOptions.computeChartBounds(topFlat, GraphScale.AUTO_ZOOM));
    }

    @Test
    void redstoneAlertRulesCoverStandardCritOnlyAndInverted() {
        assertEquals(0, MatterMonitorOptions.alarmStrength(AlertLevel.GOOD, RedstoneAlertRule.WARN_AND_CRIT));
        assertEquals(7, MatterMonitorOptions.alarmStrength(AlertLevel.WARN, RedstoneAlertRule.WARN_AND_CRIT));
        assertEquals(15, MatterMonitorOptions.alarmStrength(AlertLevel.CRIT, RedstoneAlertRule.WARN_AND_CRIT));

        assertEquals(0, MatterMonitorOptions.alarmStrength(AlertLevel.GOOD, RedstoneAlertRule.CRIT_ONLY));
        assertEquals(0, MatterMonitorOptions.alarmStrength(AlertLevel.WARN, RedstoneAlertRule.CRIT_ONLY));
        assertEquals(15, MatterMonitorOptions.alarmStrength(AlertLevel.CRIT, RedstoneAlertRule.CRIT_ONLY));

        assertEquals(15, MatterMonitorOptions.alarmStrength(AlertLevel.GOOD, RedstoneAlertRule.INVERTED));
        assertEquals(8, MatterMonitorOptions.alarmStrength(AlertLevel.WARN, RedstoneAlertRule.INVERTED));
        assertEquals(0, MatterMonitorOptions.alarmStrength(AlertLevel.CRIT, RedstoneAlertRule.INVERTED));
        assertEquals(0, MatterMonitorOptions.alarmStrength(AlertLevel.NONE, RedstoneAlertRule.INVERTED));
    }

    @Test
    void configurationCardMonitorOptionsRoundTripAndRejectMalformedTags() {
        var opts = new MatterMonitorOptions(
                false, AccentTheme.AMBER, ValueFormat.PERCENT_ONLY, false, TextDensity.LARGE,
                false, GraphScale.AUTO_ZOOM, GraphWindow.FAST,
                2, 3, true, ListSort.LOWEST, 4, RedstoneAlertRule.INVERTED, true);
        var setup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 40, 15,
                SecurityMode.PUBLIC, true, false, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                null, null, Direction.UP, "", opts);
        var card = ConfigurationCardData.fromMatterMonitor(setup);
        var parsed = card.matterMonitorSetup().orElseThrow();
        assertEquals(opts, parsed.options());

        // Malformed card NBT cases must fail closed (Optional.empty())
        CompoundTag halfGrid = card.copyTag();
        halfGrid.remove("grid_h");
        assertTrue(new ConfigurationCardData(halfGrid).matterMonitorSetup().isEmpty());

        CompoundTag badGridRange = card.copyTag();
        badGridRange.putInt("grid_w", 6);
        assertTrue(new ConfigurationCardData(badGridRange).matterMonitorSetup().isEmpty());

        CompoundTag mixedZeroGrid = card.copyTag();
        mixedZeroGrid.putInt("grid_w", 2);
        mixedZeroGrid.putInt("grid_h", 0);
        assertTrue(new ConfigurationCardData(mixedZeroGrid).matterMonitorSetup().isEmpty());

        CompoundTag badAccent = card.copyTag();
        badAccent.putString("accent_theme", "neon_pink");
        assertTrue(new ConfigurationCardData(badAccent).matterMonitorSetup().isEmpty());

        CompoundTag badRows = card.copyTag();
        badRows.putInt("max_rows", 2);
        assertTrue(new ConfigurationCardData(badRows).matterMonitorSetup().isEmpty());

        CompoundTag badBoolType = card.copyTag();
        badBoolType.putString("show_graph", "true");
        assertTrue(new ConfigurationCardData(badBoolType).matterMonitorSetup().isEmpty());
    }
}
