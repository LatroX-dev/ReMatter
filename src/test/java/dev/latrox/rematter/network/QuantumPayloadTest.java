package dev.latrox.rematter.network;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.network.QuantumPayload.Action;
import dev.latrox.rematter.network.QuantumPayload.Link;
import dev.latrox.rematter.network.QuantumPayload.Host;
import dev.latrox.rematter.network.QuantumPayload.Remote;
import dev.latrox.rematter.network.QuantumPayload.Sample;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import dev.latrox.rematter.network.QuantumPayload.Options;
import io.netty.buffer.Unpooled;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

class QuantumPayloadTest {
    private static final BlockPos POS = new BlockPos(-1922, 245, 81234);
    private static final UUID ID = UUID.fromString("6fbb4a43-4fd7-4547-8fd5-846c5ac499be");
    private static final String NAME = "電".repeat(CustomNames.MAX_LENGTH);
    private static final Network NETWORK = new Network(ID, NAME, 7, SecurityMode.TRUSTED);

    private static <T> void roundTrip(T value, StreamCodec<RegistryFriendlyByteBuf, T> codec, int bound) {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            codec.encode(b, value);
            assertTrue(b.readableBytes() <= bound);
            assertEquals(value, codec.decode(b));
            assertEquals(0, b.readableBytes());
        } finally {
            b.release();
        }
    }

    private static QuantumPayload status(List<Link> links) {
        return status(links, Host.EMPTY);
    }

    private static QuantumPayload status(List<Link> links, Host host) {
        return new QuantumPayload(37, POS, true, true, NAME, SecurityMode.PRIVATE, RedstoneMode.LOW,
                false, true, true, NETWORK, 63, Mode.INPUT, Integer.MAX_VALUE, -1000, 256,
                12_345_678_912L, 123, 32, Long.MAX_VALUE - 1, Long.MAX_VALUE, links.getFirst().block(), 23, 24, links, host);
    }

    @Test void boundedStatusKeepsSignedTransfersAndLongCapacity() {
        var block = Identifier.parse("external:" + "x".repeat(503));
        var link = new Link(block, NAME, NAME, Mode.BIDIRECTIONAL, -Integer.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE);
        var status = status(Collections.nCopies(QuantumPayload.MAX_LINKS, link));
        roundTrip(status, QuantumPayload.CODEC, 32_768);
        roundTrip(new Options(37, POS, Collections.nCopies(QuantumPayload.MAX_NETWORKS, NETWORK)), Options.CODEC, 16_384);
    }

    @Test void deviceAndConnectorLabelsAreIndependentAndTheDeviceTypeStaysLocalizable() {
        var block = Identifier.parse("rematter:energy_cube");
        var both = new Link(block, " §bSup\nply ", " West §6line ", Mode.INPUT, 256, 10, 100);
        var deviceOnly = new Link(block, "Load", "", Mode.OUTPUT, -128, 0, 100);
        var connectorOnly = new Link(block, "", "Reserve", Mode.BIDIRECTIONAL, 0, 1, 100);
        var neither = new Link(block, "", "", Mode.INPUT, 0, 0, 0);
        assertEquals("Supply", both.deviceName());
        assertEquals("West line", both.connectorName());
        assertEquals("", deviceOnly.connectorName());
        assertEquals("", connectorOnly.deviceName());
        assertEquals(block, neither.block());
        roundTrip(status(List.of(both, deviceOnly, connectorOnly, neither)), QuantumPayload.CODEC, 1024);
    }

    @Test void labelsHaveSeparateLimitsAndDoNotSplitSupplementaryCharacters() {
        var prefix = "A".repeat(CustomNames.MAX_LENGTH - 1);
        var link = new Link(Identifier.parse("other:bank"), prefix + "🔋", NAME + "more", Mode.OUTPUT, 0, 0, 0);
        assertEquals(prefix, link.deviceName());
        assertEquals(NAME, link.connectorName());
        roundTrip(status(List.of(link)), QuantumPayload.CODEC, 1024);
    }

    @Test void editsPreserveNetworkIdentityAndSanitizeNames() {
        roundTrip(new Action(37, POS, Operation.SELECT, 0, 0, "", ID), Action.CODEC, 256);
        roundTrip(new Action(37, POS, Operation.SELECT, 0, 0, "", null), Action.CODEC, 256);
        roundTrip(new Action(37, POS, Operation.CONFIGURE, 7, SecurityMode.TRUSTED.ordinal(), NAME, ID), Action.CODEC, 256);
        roundTrip(new Action(37, POS, Operation.NETWORK_WINDOW, 8, 0, "", null), Action.CODEC, 256);
        roundTrip(new Action(37, POS, Operation.LIMIT, Integer.MAX_VALUE, 0, "", null), Action.CODEC, 256);
        roundTrip(new Action(37, POS, Operation.LIMIT, 0, 0, "", null), Action.CODEC, 256);
        assertEquals("Works", new Action(37, POS, Operation.RENAME, 0, 0, " §cWo\nrks ", null).name());
    }

    @Test void malformedEditsAreRejectedBeforeDispatch() {
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CHARGING, 6, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.LIMIT, -1, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.MODE, 3, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CONFIGURE, 0, -1, NAME, null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CONFIGURE, 8, 0, NAME, null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CONFIGURE, 0, 1, " ", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.NETWORK_WINDOW, 6, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.REDSTONE, 0, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.SECURITY, -1, 0, "", ID));
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.PRIORITY, Integer.MAX_VALUE, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Options(1, POS, Collections.nCopies(65, NETWORK)));
    }

    @Test void oversizedNetworkListIsRefusedBeforeDecodingAnyRows() {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            b.writeVarInt(4);
            b.writeBlockPos(POS);
            b.writeVarInt(Integer.MAX_VALUE);
            assertThrows(IllegalArgumentException.class, () -> Options.CODEC.decode(b));
        } finally {
            b.release();
        }
    }

    @Test void fullHistoryAndOffPageSourceFitInsideThePacketLimit() {
        var block = Identifier.parse("external:" + "x".repeat(503));
        var remote = new Remote(ID, Integer.MAX_VALUE, -1000, RedstoneMode.LOW);
        var link = new Link(block, NAME, NAME, Mode.BIDIRECTIONAL, -Integer.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, remote);
        var nets = new java.util.ArrayList<Network>();
        for (int i = 0; i < 8; i++) nets.add(new Network(UUID.randomUUID(), NAME, i, SecurityMode.PRIVATE));
        var sample = new Sample(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE);
        var host = new Host(nets, NETWORK, false, 60, 99, Collections.nCopies(60, sample), 24, 32, false, true);
        assertEquals(ID, host.chargingSource());
        roundTrip(status(Collections.nCopies(QuantumPayload.MAX_LINKS, link), host), QuantumPayload.CODEC, 32_768);
        assertThrows(IllegalArgumentException.class, () -> new Host(nets, null, false, 0, 0,
                Collections.nCopies(61, sample), 8, 16, true, true));
        assertThrows(IllegalArgumentException.class, () -> new Host(List.of(NETWORK), null, false, 0, 0, List.of(), 8, 10, true, true));
        assertThrows(IllegalArgumentException.class, () -> new Host(List.of(NETWORK), null, true, 30, 30, List.of(), 0, 1, true, false));
        assertThrows(IllegalArgumentException.class, () -> new Host(nets, null, true, 0, 0, List.of(), 9, 18, true, true));
    }

    @Test void explicitRgbCannotBeConfusedWithAnUnknownPresetOrAStaleNetwork() {
        for (int color : new int[]{8, -1, 255, 0xffffff, 0x02000000}) {
            assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CREATE, color, 0, NAME, null));
            assertThrows(IllegalArgumentException.class, () -> new Network(ID, NAME, color, SecurityMode.PUBLIC));
        }
        assertThrows(IllegalArgumentException.class, () -> new Action(1, POS, Operation.CREATE, 1, 0, NAME, ID));
        var entry = new Network(ID, NAME, 0x01000000, SecurityMode.PUBLIC);
        roundTrip(new Options(37, POS, List.of(entry), 0, 1), Options.CODEC, 256);
    }

    @Test void editAndWindowPacketsUseExplicitIdentifiersAndBoundedValues() {
        var dest = UUID.randomUUID();
        for (Operation op : List.of(Operation.VIEW, Operation.CHARGE_NETWORK, Operation.REMOVE)) {
            roundTrip(new Action(37, POS, op, 0, 0, "", ID), Action.CODEC, 64);
            assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, op, 0, 0, "", null));
        }
        roundTrip(new Action(37, POS, Operation.HISTORY, 1, 0, "", null), Action.CODEC, 64);
        roundTrip(new Action(37, POS, Operation.WINDOW, 30, 0, "", ID), Action.CODEC, 64);
        roundTrip(new Action(37, POS, Operation.NETWORK_WINDOW, 60, 0, "", null), Action.CODEC, 64);
        roundTrip(new Options(37, POS, List.of(NETWORK), 60, 61), Options.CODEC, 256);
        assertThrows(IllegalArgumentException.class, () -> new Options(37, POS, List.of(NETWORK), 60, 62));
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.NETWORK_WINDOW, 45, 0, "", null));
        roundTrip(new Action(37, POS, Operation.CREATE, 2, 1, NAME, null), Action.CODEC, 180);
        roundTrip(new Action(37, POS, Operation.CONFIGURE, 0x01ffffff, 0, NAME, ID), Action.CODEC, 180);
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.WINDOW, -30, 0, "", ID));
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.WINDOW, 4, 0, "", ID));
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.HISTORY, 2, 0, "", null));
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.CONFIGURE, 1, 0, NAME, null));
        roundTrip(new QuantumEdit(37, POS, ID, UUID.randomUUID(), dest, Mode.OUTPUT, Integer.MAX_VALUE,
                -1000, NAME, RedstoneMode.HIGH), QuantumEdit.CODEC, 256);
        for (int priority : new int[]{Integer.MIN_VALUE, -1001, 1001, Integer.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> new QuantumEdit(37, POS, ID, ID, dest, Mode.INPUT,
                    0, priority, NAME, RedstoneMode.IGNORED));
        }
        assertThrows(IllegalArgumentException.class, () -> new QuantumEdit(37, POS, ID, ID, dest, Mode.INPUT,
                -1, 0, NAME, RedstoneMode.HIGH));
        assertThrows(IllegalArgumentException.class, () -> new QuantumEdit(37, POS, ID, ID, dest, Mode.INPUT,
                1, 0, NAME, RedstoneMode.PULSE));
    }

    @Test void controllerAcknowledgementsUseBoundedCounts() {
        for (int count : new int[]{0, 1, QuantumBatch.MAX}) {
            roundTrip(new QuantumFeedback(12, POS, false, count), QuantumFeedback.CODEC, 16);
            roundTrip(new QuantumFeedback(12, POS, true, count), QuantumFeedback.CODEC, 16);
        }
        assertThrows(IllegalArgumentException.class, () -> new QuantumFeedback(12, POS, true, 65));
    }

    @Test void sixChargingGroupsCanBeAddressedSeparately() {
        for (int i = 0; i < 6; i++) roundTrip(new Action(37, POS, Operation.CHARGING, i, 0, "", null), Action.CODEC, 64);
        assertThrows(IllegalArgumentException.class, () -> new Action(37, POS, Operation.CHARGING, -1, 0, "", null));
    }

    @Test void browserSendsBoundedPagesAndNoOfflineControls() {
        var query = new QuantumDevices(37, POS, ID, NAME, 0, 2, 60);
        var link = new Link(Identifier.parse("rematter:energy_cube"), NAME, NAME, Mode.OUTPUT, 0, 0, 0);
        var offline = new QuantumDevices.Row(link, false, null);
        var active = new Link(link.block(), NAME, NAME, Mode.OUTPUT, -3, 10, 100, new Remote(ID, 32, -40, RedstoneMode.HIGH));
        var online = new QuantumDevices.Row(active, true, null);
        roundTrip(query, QuantumDevices.CODEC, 180);
        roundTrip(new QuantumDevices.Page(query, List.of(offline, online), 62), QuantumDevices.Page.CODEC, 1200);
        roundTrip(new QuantumDevices.Page(query, Collections.nCopies(6, online), 384), QuantumDevices.Page.CODEC, 4096);
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices.Row(active, false, null));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices.Page(query, List.of(), 60));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices.Page(query, List.of(online), 62));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices.Page(query, Collections.nCopies(7, online), 67));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices(37, POS, ID, "", 3, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices(37, POS, ID, "", 0, 4, 0));
        assertThrows(IllegalArgumentException.class, () -> new QuantumDevices(37, POS, ID, "", 0, 0, -1));
    }

    @Test void allFieldCombinationsRoundTripAndInvalidSelectionsAreRejected() {
        var ids = java.util.stream.Stream.generate(UUID::randomUUID).limit(64).toList();
        for (int f = 1; f <= 15; f++) {
            var b = new QuantumBatch(37, POS, ID, ids, f, Mode.BIDIRECTIONAL, Integer.MAX_VALUE, -1000, RedstoneMode.HIGH);
            roundTrip(b, QuantumBatch.CODEC, 1100);
        }
        for (int f : new int[]{0, -1, 16, 17}) {
            assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, ids, f, Mode.INPUT, 0, 0, RedstoneMode.LOW));
        }
        assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, List.of(), 1, Mode.INPUT, 0, 0, RedstoneMode.LOW));
        assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, List.of(ID, ID), 1, Mode.INPUT, 0, 0, RedstoneMode.LOW));
        assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, ids, 1, Mode.INPUT, 0, 0, RedstoneMode.PULSE));
        assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, ids, 2, Mode.INPUT, -1, 0, RedstoneMode.LOW));
        assertThrows(IllegalArgumentException.class, () -> new QuantumBatch(37, POS, ID, ids, 4, Mode.INPUT, 0, 1001, RedstoneMode.LOW));
    }

    @Test void oversizedBatchIsRejectedBeforeReadingAnyKeys() {
        var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            b.writeVarInt(37);
            b.writeBlockPos(POS);
            b.writeUUID(ID);
            b.writeVarInt(65);
            assertThrows(IllegalArgumentException.class, () -> QuantumBatch.CODEC.decode(b));
        } finally {
            b.release();
        }
    }
}
