package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.WallRow;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import org.junit.jupiter.api.Test;

final class MonitorTelemetryTest {
    @Test
    void sourceLossAndReplacementClearBothHistoryAndPeak() {
        var history = new MonitorHistory();
        history.observe(true, "tank_a", null);
        history.recordAmount(400L, 10L, 20L);
        history.recordAmount(200L, 30L, 20L);
        assertArrayEquals(new byte[]{100, 50}, history.copy());
        assertTrue(history.stale("tank_b", null));
        history.observe(true, "tank_b", null);
        assertFalse(history.stale("tank_b", null));
        history.recordAmount(30L, 31L, 20L);
        assertArrayEquals(new byte[]{100}, history.copy());
        history.observe(false, "tank_b", null);
        assertTrue(history.isEmpty());
        history.observe(true, "tank_b", null);
        history.recordAmount(15L, 31L, 20L);
        assertArrayEquals(new byte[]{100}, history.copy());
    }

    @Test
    void graphHonorsWindowClockRollbackAndBoundedLengthWithoutMutatingPreviousPackets() {
        var history = new MonitorHistory();
        history.recordPercent(18, 30L, 10L);
        history.recordPercent(27, 39L, 10L);
        history.recordPercent(39, 40L, 10L);
        history.recordPercent(45, 0L, 10L);
        assertArrayEquals(new byte[]{18, 39, 45}, history.copy());
        int limit = MatterMonitorBlockEntity.HISTORY_SIZE;
        for (int i = 1; i <= limit; i++) history.recordPercent(i, i * 10L, 10L);
        var packet = history.copy();
        assertEquals(limit, packet.length);
        assertTrue(history.matches(packet));
        history.recordPercent(101, limit * 10L + 10, 10L);
        assertFalse(history.matches(packet));
        assertEquals(1, packet[0]);
        assertEquals(2, history.copy()[0]);
        assertEquals(100, history.copy()[limit - 1]);
        packet[1] = 50;
        assertEquals(3, history.copy()[1]);
    }

    @Test
    void packetSamplesAreUnsignedAndCannotGrowTheClientGraph() {
        var history = new MonitorHistory();
        var input = ByteBuffer.allocate(MatterMonitorBlockEntity.HISTORY_SIZE + 10);
        input.put(0, (byte) 255);
        input.put(1, (byte) 54);
        history.read(input);
        assertEquals(10, input.remaining());
        assertEquals(100, history.copy()[0]);
        assertEquals(54, history.copy()[1]);
    }

    @Test
    void updatePreservesSignedTrendsDashboardAndWallRowFields() {
        var data = new OverviewData(1, 2, -3, 4, 5, 6, 7, 8, 9, 10);
        var rows = List.of(new WallRow("Gold", "4", "-5/m", 75, 4), new WallRow("Iron", "", "", -1, 0));
        var reading = new Reading(4, 9, -5, true, "label", 42, "mB", "tank", data, rows);
        var tag = new CompoundTag();
        tag.putBoolean("ready", reading.ready());
        MonitorReadingCodec.write(tag, reading, DisplayMode.OVERVIEW);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, HolderLookup.Provider.create(Stream.empty()), tag);
        assertEquals(reading, MonitorReadingCodec.read(input));
    }

    @Test
    void incompleteOrUnknownSecurityLocksDataButRetainsRecoverableOwnership() {
        var owner = new UUID(42, 87);
        var tag = new CompoundTag();
        tag.putInt("schema", 1);
        tag.putString("owner", owner.toString());
        var header = MonitorPersistence.header(tag);
        assertEquals(owner, header.owner());
        assertEquals(SecurityMode.PUBLIC, header.mode());
        assertNull(header.rejection());

        tag.putString("security", "trusted");
        assertEquals(SecurityMode.TRUSTED, MonitorPersistence.header(tag).mode());
        tag.putString("security", "unrecognized");
        header = MonitorPersistence.header(tag);
        assertEquals(SecurityMode.PRIVATE, header.mode());
        assertEquals(owner, header.owner());
        assertNotNull(header.rejection());
        tag.putInt("schema", 999);
        assertEquals(owner, MonitorPersistence.header(tag).owner());
        assertNotNull(MonitorPersistence.header(tag).rejection());
        tag.putInt("schema", 1);
        tag.remove("security");
        tag.putInt("owner", 1);
        assertNotNull(MonitorPersistence.header(tag).rejection());
    }
}
