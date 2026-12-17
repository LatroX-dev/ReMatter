package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.RedstoneMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Only operating settings can be pasted. Labels, membership and permissions belong to the destination. */
public record QuantumBatch(int containerId, BlockPos position, UUID network, List<UUID> keys, int fields,
                           Mode mode, int limit, int priority, RedstoneMode redstone) implements CustomPacketPayload {
    public static final Type<QuantumBatch> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_batch"));
    public static final int MAX = 64;
    public static final int MODE = 1, LIMIT = 2, PRIORITY = 4, REDSTONE = 8, ALL = MODE | LIMIT | PRIORITY | REDSTONE;

    public QuantumBatch {
        if (containerId < 0 || keys.isEmpty() || keys.size() > MAX || new HashSet<>(keys).size() != keys.size()
                || fields == 0 || (fields & ~ALL) != 0 || !QuantumPayload.validTransfer(limit, priority, redstone)) {
            throw new IllegalArgumentException("Invalid connector selection or settings");
        }
        keys = List.copyOf(keys);
    }

    public boolean changes(int field) { return (fields & field) != 0; }
    @Override public Type<QuantumBatch> type() { return TYPE; }

    public static final StreamCodec<RegistryFriendlyByteBuf, QuantumBatch> CODEC = new StreamCodec<>() {
        @Override public QuantumBatch decode(RegistryFriendlyByteBuf b) {
            int id = b.readVarInt();
            var pos = b.readBlockPos();
            var network = b.readUUID();
            var keys = new ArrayList<UUID>();
            for (int n = QuantumPayload.count(b, MAX); n > 0; n--) keys.add(b.readUUID());
            return new QuantumBatch(id, pos, network, keys, b.readVarInt(), b.readEnum(Mode.class),
                    b.readVarInt(), b.readVarInt(), b.readEnum(RedstoneMode.class));
        }

        @Override public void encode(RegistryFriendlyByteBuf b, QuantumBatch p) {
            b.writeVarInt(p.containerId);
            b.writeBlockPos(p.position);
            b.writeUUID(p.network);
            b.writeVarInt(p.keys.size());
            p.keys.forEach(b::writeUUID);
            b.writeVarInt(p.fields);
            b.writeEnum(p.mode);
            b.writeVarInt(p.limit);
            b.writeVarInt(p.priority);
            b.writeEnum(p.redstone);
        }
    };
}
