package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.ConfigurationCardData;
import dev.latrox.rematter.content.ConfigurationCardMenu;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

/** Typed C2S actions and S2C state sync for the Configuration Card editor screen (never accepts raw client NBT). */
public final class ConfigurationCardPayload {
    private ConfigurationCardPayload() {}

    public enum Action {
        TOGGLE_MASK_BIT,
        RESET_MASK,
        CLEAR_CARD,
        CYCLE_SECURITY,
        CYCLE_REDSTONE,
        CYCLE_MODE,
        TOGGLE_SECONDARY,
        TOGGLE_TERTIARY,
        TOGGLE_QUATERNARY,
        STEP_SIDE
    }

    public record Command(int containerId, Action action, int arg) implements CustomPacketPayload {
        public static final Type<Command> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "config_card_command"));
        public Command {
            if (action == null) throw new IllegalArgumentException("Missing Configuration Card action");
            if (containerId < 0) throw new IllegalArgumentException("Invalid containerId");
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Command> CODEC = new StreamCodec<>() {
            @Override public Command decode(RegistryFriendlyByteBuf buf) {
                return new Command(buf.readVarInt(), buf.readEnum(Action.class), buf.readVarInt());
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Command payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeEnum(payload.action);
                buf.writeVarInt(payload.arg);
            }
        };
        @Override public Type<Command> type() { return TYPE; }
    }

    public record Sync(int containerId, @Nullable ConfigurationCardData data) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "config_card_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = new StreamCodec<>() {
            @Override public Sync decode(RegistryFriendlyByteBuf buf) {
                int id = buf.readVarInt();
                var data = buf.readBoolean() ? ConfigurationCardData.STREAM_CODEC.decode(buf) : null;
                return new Sync(id, data);
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Sync payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeBoolean(payload.data != null);
                if (payload.data != null) ConfigurationCardData.STREAM_CODEC.encode(buf, payload.data);
            }
        };
        @Override public Type<Sync> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Command.TYPE, Command.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof ConfigurationCardMenu menu
                    && menu.containerId == payload.containerId) {
                menu.handleAction(player, payload.action, payload.arg);
            }
        });
        registrar.playToClient(Sync.TYPE, Sync.CODEC, (payload, ctx) -> {
            if (ctx.player().containerMenu instanceof ConfigurationCardMenu menu
                    && menu.containerId == payload.containerId) {
                menu.acceptSync(payload.data);
            }
        });
    }
}
