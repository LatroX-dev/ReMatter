package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.ChargingPadBlockEntity;
import dev.latrox.rematter.content.ChargingPadMenu;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.RedstoneMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Authorized viewer sync and rename packet for the Charging Pad. */
public record ChargingPadPayload(
        int containerId, int energy, boolean chargingActive,
        int portModes, int redstoneMode, boolean automationAllowed, String customName
) implements CustomPacketPayload {
    public static final Type<ChargingPadPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "charging_pad"));

    public ChargingPadPayload {
        if (containerId < 0 || energy < 0 || energy > ChargingPadBlockEntity.ENERGY_CAPACITY
                || redstoneMode < 0 || redstoneMode >= RedstoneMode.values().length) {
            throw new IllegalArgumentException("Invalid charging pad snapshot");
        }
        customName = CustomNames.sanitize(customName);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, ChargingPadPayload> CODEC = new StreamCodec<>() {
        @Override public ChargingPadPayload decode(RegistryFriendlyByteBuf buf) {
            return new ChargingPadPayload(buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                    buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readUtf(CustomNames.MAX_LENGTH));
        }
        @Override public void encode(RegistryFriendlyByteBuf buf, ChargingPadPayload p) {
            buf.writeVarInt(p.containerId());
            buf.writeVarInt(p.energy());
            buf.writeBoolean(p.chargingActive());
            buf.writeVarInt(p.portModes());
            buf.writeVarInt(p.redstoneMode());
            buf.writeBoolean(p.automationAllowed());
            buf.writeUtf(p.customName(), CustomNames.MAX_LENGTH);
        }
    };

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "charging_pad_rename"));
        public Rename { customName = CustomNames.sanitize(customName); }
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> CODEC = new StreamCodec<>() {
            @Override public Rename decode(RegistryFriendlyByteBuf buf) { return new Rename(buf.readVarInt(), buf.readUtf(CustomNames.MAX_LENGTH)); }
            @Override public void encode(RegistryFriendlyByteBuf buf, Rename p) { buf.writeVarInt(p.containerId()); buf.writeUtf(p.customName(), CustomNames.MAX_LENGTH); }
        };
        @Override public Type<Rename> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(TYPE, CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof ChargingPadMenu menu && menu.containerId == payload.containerId) {
                menu.accept(payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && !sp.isSpectator()
                    && sp.containerMenu instanceof ChargingPadMenu menu && menu.containerId == payload.containerId) {
                menu.renameFromClient(sp, payload.customName());
            }
        });
    }

    @Override public Type<ChargingPadPayload> type() { return TYPE; }
}
