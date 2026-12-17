package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** Confirmation inside the originating controller screen, even when the hotbar is obscured. */
public record QuantumFeedback(int containerId, BlockPos position, boolean error, int batchSize) implements CustomPacketPayload {
    public static final Type<QuantumFeedback> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_feedback"));
    @Override public Type<QuantumFeedback> type() { return TYPE; }

    public QuantumFeedback {
        if (containerId < 0 || batchSize < 0 || batchSize > QuantumBatch.MAX) {
            throw new IllegalArgumentException("Invalid controller feedback");
        }
    }

    public Component message() {
        String prefix = "screen.rematter.quantum.";
        if (batchSize == 0) return Component.translatable(prefix + (error ? "error_remote" : "remote_saved"));
        return error ? Component.translatable(prefix + "error_batch") : Component.translatable(prefix + "batch_saved", batchSize);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, QuantumFeedback> CODEC = new StreamCodec<>() {
        @Override public QuantumFeedback decode(RegistryFriendlyByteBuf b) {
            return new QuantumFeedback(b.readVarInt(), b.readBlockPos(), b.readBoolean(), b.readVarInt());
        }

        @Override public void encode(RegistryFriendlyByteBuf b, QuantumFeedback p) {
            b.writeVarInt(p.containerId);
            b.writeBlockPos(p.position);
            b.writeBoolean(p.error);
            b.writeVarInt(p.batchSize);
        }
    };
}
