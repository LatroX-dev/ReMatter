package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.RedstoneMode;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** An edit names a current server-offered connector revision. Clients never supply remote coordinates. */
public record QuantumEdit(int containerId, BlockPos position, UUID source, UUID key, UUID destination,
                          Mode mode, int limit, int priority, String label, RedstoneMode redstone)
        implements CustomPacketPayload {
    public static final Type<QuantumEdit> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_edit"));
    @Override public Type<QuantumEdit> type() { return TYPE; }

    public QuantumEdit {
        if (containerId < 0 || !QuantumPayload.validTransfer(limit, priority, redstone)) {
            throw new IllegalArgumentException("Invalid remote connector settings");
        }
        label = QuantumPayload.Link.label(label);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, QuantumEdit> CODEC = new StreamCodec<>() {
        @Override public QuantumEdit decode(RegistryFriendlyByteBuf b) {
            return new QuantumEdit(b.readVarInt(), b.readBlockPos(), b.readUUID(), b.readUUID(), b.readUUID(),
                    b.readEnum(Mode.class), b.readVarInt(), b.readVarInt(), b.readUtf(CustomNames.MAX_LENGTH),
                    b.readEnum(RedstoneMode.class));
        }

        @Override public void encode(RegistryFriendlyByteBuf b, QuantumEdit p) {
            b.writeVarInt(p.containerId);
            b.writeBlockPos(p.position);
            b.writeUUID(p.source);
            b.writeUUID(p.key);
            b.writeUUID(p.destination);
            b.writeEnum(p.mode);
            b.writeVarInt(p.limit);
            b.writeVarInt(p.priority);
            b.writeUtf(p.label, CustomNames.MAX_LENGTH);
            b.writeEnum(p.redstone);
        }
    };
}
