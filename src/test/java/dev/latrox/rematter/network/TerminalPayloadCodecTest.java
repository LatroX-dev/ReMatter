package dev.latrox.rematter.network;

import dev.latrox.rematter.content.MachineKind;
import dev.latrox.rematter.content.MachineRunState;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.StockQuery;
import io.netty.buffer.Unpooled;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerminalPayloadCodecTest {
    private static final BlockPos POSITION = new BlockPos(12, -40, 300_000);
    private static final String RECIPE = "rematter:water_electrolysis";

    private static <T> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            codec.encode(buffer, value);
            T decoded = codec.decode(buffer);
            assertEquals(0, buffer.readableBytes());
            return decoded;
        } finally { buffer.release(); }
    }

    private static void assertRejected(StreamCodec<RegistryFriendlyByteBuf, ?> codec, java.util.function.Consumer<RegistryFriendlyByteBuf> writer) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            writer.accept(buffer);
            assertThrows(RuntimeException.class, () -> codec.decode(buffer));
        } finally { buffer.release(); }
    }

    private static TerminalDevicesPayload.Device device(BlockPos position) {
        return new TerminalDevicesPayload.Device(position, MachineKind.REACTOR, "working", RECIPE, 30, 40, 2, true);
    }

    @Test void reserveSelectionAndBalanceRoundTrip() {
        var key = new MachineSnapshot.StockKey("rematter:primal_matter", "solid");
        var watch = new NetworkReservesPayload.Watch(9, Optional.of(key));
        var stop = new NetworkReservesPayload.Watch(9, Optional.empty());
        assertEquals(watch, roundTrip(NetworkReservesPayload.Watch.CODEC, watch));
        assertEquals(stop, roundTrip(NetworkReservesPayload.Watch.CODEC, stop));
        for (long amount : List.of(-1L, 0L, 1_300L)) {
            var balance = new NetworkReservesPayload.Balance(9, key, amount);
            assertEquals(balance, roundTrip(NetworkReservesPayload.Balance.CODEC, balance));
        }
    }

    @Test void monitorQueriesAndScrolledWindowsRoundTrip() {
        var query = new TerminalMonitorPayload.Query(9, TerminalMonitorPayload.Filter.RULES, 64);
        assertEquals(query, roundTrip(TerminalMonitorPayload.Query.CODEC, query));
        var row = new TerminalMonitorPayload.MonitorRow(TerminalMonitorPayload.RowKind.TARGET_CAP,
                "rematter:hydrogen", "gas", true, "chemical_processor", 30, 50, true, false);
        var view = new TerminalMonitorPayload(9, 6, 1, 2, 0, false, 1, 1, 0, 0, 30, 100,
                query.filter(), 64, 65, List.of(row));
        assertEquals(view, roundTrip(TerminalMonitorPayload.CODEC, view));
        assertRejected(TerminalMonitorPayload.Query.CODEC, buf -> {
            buf.writeVarInt(9);
            buf.writeEnum(TerminalMonitorPayload.Filter.RULES);
            buf.writeVarInt(-1);
        });
    }

    @Test void clientRequestsRoundTripAndOnlyQueuesNameARecipe() {
        var queue = new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.QUEUE_BATCH, RECIPE);
        assertEquals(queue, roundTrip(TerminalDeviceActionPayload.CODEC, queue));
        var open = new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.OPEN, "");
        assertEquals(open, roundTrip(TerminalDeviceActionPayload.CODEC, open));
        var cancel = new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.CANCEL_JOB, "");
        assertEquals(cancel, roundTrip(TerminalDeviceActionPayload.CODEC, cancel));
        assertThrows(IllegalArgumentException.class,
                () -> new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.QUEUE_BATCH, ""));
        assertThrows(IllegalArgumentException.class,
                () -> new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.OPEN, RECIPE));
        assertThrows(IllegalArgumentException.class,
                () -> new TerminalDeviceActionPayload(4, POSITION, TerminalDeviceActionPayload.Action.CANCEL_JOB, RECIPE));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDeviceActionPayload(4, POSITION,
                TerminalDeviceActionPayload.Action.QUEUE_BATCH, "rematter:" + "x".repeat(MachineSnapshot.MAX_CHOICE_ID_LENGTH)));
    }

    @Test void oversizedOrUnknownClientRequestsAreRejectedWhileDecoding() {
        assertRejected(TerminalDeviceActionPayload.CODEC, buffer -> {
            buffer.writeVarInt(4); TerminalDevicesPayload.writeLocation(buffer, TerminalDevicesPayload.locationOf("minecraft:overworld", POSITION)); buffer.writeVarInt(TerminalDeviceActionPayload.Action.values().length);
            buffer.writeUtf("");
        });
        assertRejected(TerminalDeviceActionPayload.CODEC, buffer -> {
            buffer.writeVarInt(4); TerminalDevicesPayload.writeLocation(buffer, TerminalDevicesPayload.locationOf("minecraft:overworld", POSITION)); buffer.writeEnum(TerminalDeviceActionPayload.Action.QUEUE_BATCH);
            buffer.writeUtf("a".repeat(MachineSnapshot.MAX_CHOICE_ID_LENGTH + 1));
        });
    }

    @Test void deviceChangesRoundTripWithTheirTotalAndRemovals() {
        var change = new TerminalDevicesPayload(9, false, 700, List.of(device(POSITION)), List.of(TerminalDevicesPayload.locationOf("minecraft:the_nether", POSITION.above())));
        var decoded = roundTrip(TerminalDevicesPayload.CODEC, change);
        assertEquals(change, decoded);
        assertEquals(700, decoded.total());
        var listing = new TerminalDevicesPayload.Listing(9, 700, decoded.changed());
        assertTrue(listing.truncated());
        assertFalse(new TerminalDevicesPayload.Listing(9, 1, decoded.changed()).truncated());
    }

    @Test void deviceListRetainsMultiStackQueues() {
        var row = new TerminalDevicesPayload.Device(POSITION, MachineKind.SYNTHESIZER, "working", RECIPE,
                30, 40, 4_096, false);
        var packet = new TerminalDevicesPayload(9, true, 1, List.of(row), List.of());
        assertEquals(packet, roundTrip(TerminalDevicesPayload.CODEC, packet));
    }

    @Test void sameCoordinatesInTwoDimensionsStayDistinctAcrossChangesAndRemoval() {
        var local = device(POSITION);
        var other = TerminalDevicesPayload.locationOf("minecraft:the_nether", POSITION);
        var remote = new TerminalDevicesPayload.Device(other, MachineKind.REACTOR, "paused", RECIPE,
                0, 40, 0, true, 0, 0, false, 0, 1, "Nether Reactor");
        var server = new dev.latrox.rematter.content.SyncedRows<>(TerminalDevicesPayload.Device::location);
        var client = new dev.latrox.rematter.content.SyncedRows<>(TerminalDevicesPayload.Device::location);
        var both = server.update(List.of(remote, local));
        var first = roundTrip(TerminalDevicesPayload.CODEC,
                new TerminalDevicesPayload(5, true, 2, both.changed(), both.removed()));
        client.apply(first.reset(), first.changed(), first.removed());
        assertEquals(List.of(local, remote), client.values());
        assertTrue(server.update(List.of(local, remote)).isEmpty());

        var change = server.update(List.of(remote));
        var delta = roundTrip(TerminalDevicesPayload.CODEC,
                new TerminalDevicesPayload(5, false, 1, change.changed(), change.removed()));
        assertEquals(List.of(local.location()), delta.removed());
        client.apply(delta.reset(), delta.changed(), delta.removed());
        assertEquals(List.of(remote), client.values());
        for (var action : TerminalDeviceActionPayload.Action.values()) {
            var request = new TerminalDeviceActionPayload(5, remote.location(), action,
                    action == TerminalDeviceActionPayload.Action.QUEUE_BATCH ? RECIPE : "");
            assertEquals(request, roundTrip(TerminalDeviceActionPayload.CODEC, request));
        }
    }

    @Test void deviceListsAndRowsStayWithinTheirBounds() {
        var row = device(POSITION);
        assertThrows(IllegalArgumentException.class, () -> new TerminalDevicesPayload(9, true, 0,
                Collections.nCopies(TerminalDevicesPayload.MAX_DEVICES + 1, row), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDevicesPayload(9, true, -1, List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR,
                "working", "", 0, 0, 0, true));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR,
                "", RECIPE, 0, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () -> new TerminalDevicesPayload.Device(POSITION, MachineKind.REACTOR,
                "working", RECIPE, 0, 0, MachineRunState.MAX_QUEUED_BATCHES + 1, false));
        assertRejected(TerminalDevicesPayload.CODEC, buffer -> {
            buffer.writeVarInt(9); buffer.writeBoolean(true); buffer.writeVarInt(0);
            buffer.writeVarInt(TerminalDevicesPayload.MAX_DEVICES + 1);
        });
    }
    @Test void stockQueriesRoundTripAndRejectOversizedLists() {
        var favorites = Set.of(new MachineSnapshot.StockKey("rematter:iron", "solid"), new MachineSnapshot.StockKey("example:removed", "gas"));
        var query = new StockQuery("Eisen", Set.of("solid", "gas"), true, favorites, Set.of("rematter:iron"));
        var payload = new StockQueryPayload(9, query);
        assertEquals(payload, roundTrip(StockQueryPayload.CODEC, payload));
        assertRejected(StockQueryPayload.CODEC, buffer -> {
            buffer.writeVarInt(9); buffer.writeUtf(""); buffer.writeByte(8);
        });
        assertRejected(StockQueryPayload.CODEC, buffer -> {
            buffer.writeVarInt(9); buffer.writeUtf(""); buffer.writeByte(0); buffer.writeBoolean(false);
            buffer.writeVarInt(StockQuery.MAX_FAVORITES + 1);
        });
        assertRejected(StockQueryPayload.CODEC, buffer -> {
            buffer.writeVarInt(9); buffer.writeUtf(""); buffer.writeByte(0); buffer.writeBoolean(false); buffer.writeVarInt(0);
            buffer.writeVarInt(StockQuery.MAX_NAMED + 1);
        });
        assertRejected(StockQueryPayload.CODEC, buffer -> {
            buffer.writeVarInt(9); buffer.writeUtf("x".repeat(StockQuery.MAX_TEXT + 1));
        });
    }

    @Test void releaseRequestsCarryTheExactOrder() {
        var payload = new ReleaseHeldOrderPayload(3, UUID.randomUUID());
        assertEquals(payload, roundTrip(ReleaseHeldOrderPayload.CODEC, payload));
    }
}
