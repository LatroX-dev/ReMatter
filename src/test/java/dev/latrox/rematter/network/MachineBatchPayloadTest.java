package dev.latrox.rematter.network;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.network.MachineActionPayload.Action;
import io.netty.buffer.Unpooled;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.junit.jupiter.api.Test;

class MachineBatchPayloadTest {
    @Test void fullLengthSelectionFitsOnlyTheNewAction() {
        String selection = "x".repeat(MachineSnapshot.MAX_CHOICE_ID_LENGTH);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            for (int amount : new int[]{1, 64, 65, 128, 4_096}) {
                var message = new MachineActionPayload(11, Action.QUEUE_BATCHES, selection, amount);
                MachineActionPayload.CODEC.encode(buffer, message);
                assertEquals(message, MachineActionPayload.CODEC.decode(buffer));
                assertEquals(0, buffer.readableBytes());
            }
            assertThrows(IllegalArgumentException.class, () -> new MachineActionPayload(11, Action.SET_CUSTOM_NAME, selection, 1));
            assertThrows(IllegalArgumentException.class, () -> new MachineActionPayload(11, Action.QUEUE_BATCHES, selection + "x", 1));
        } finally { buffer.release(); }
    }

    @Test void malformedWireAmountsAndEmptySelectionsAreRejected() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY, ConnectionType.OTHER);
        try {
            for (long amount : new long[]{-1, 0, 4_097, 1L << 32, Long.MAX_VALUE}) {
                buffer.clear();
                buffer.writeVarInt(4);
                buffer.writeEnum(Action.QUEUE_BATCHES);
                buffer.writeUtf("minecraft:glass");
                buffer.writeVarLong(amount);
                assertThrows(IllegalArgumentException.class, () -> MachineActionPayload.CODEC.decode(buffer));
            }
            assertThrows(IllegalArgumentException.class, () -> new MachineActionPayload(4, Action.QUEUE_BATCHES, " ", 1));
        } finally { buffer.release(); }
    }
}
