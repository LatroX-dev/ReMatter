package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.FluidPumpBlockEntity;
import dev.latrox.rematter.content.FluidPumpMenu;
import dev.latrox.rematter.content.RedstoneMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Authorized viewer sync and rename packet for the Fluid Pump. */
public record FluidPumpPayload(
        int containerId, int energy, int fluidAmount, String fluidId,
        int portModes, int redstoneMode, boolean automationAllowed,
        boolean replaceDrainedWithCobble, boolean paused, int intakeDepth,
        String statusKey, String customName
) implements CustomPacketPayload {
    public static final Type<FluidPumpPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "fluid_pump"));

    public FluidPumpPayload {
        if (containerId < 0 || energy < 0 || energy > FluidPumpBlockEntity.ENERGY_CAPACITY
                || fluidAmount < 0 || fluidAmount > FluidPumpBlockEntity.TANK_CAPACITY
                || intakeDepth < 0 || intakeDepth > FluidPumpBlockEntity.MAX_INTAKE_DEPTH
                || redstoneMode < 0 || redstoneMode >= RedstoneMode.values().length) {
            throw new IllegalArgumentException("Invalid fluid pump snapshot");
        }
        fluidId = fluidId == null ? "" : (fluidId.length() > 256 ? fluidId.substring(0, 256) : fluidId);
        statusKey = statusKey == null ? "idle" : (statusKey.length() > 64 ? statusKey.substring(0, 64) : statusKey);
        customName = CustomNames.sanitize(customName);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, FluidPumpPayload> CODEC = new StreamCodec<>() {
        @Override public FluidPumpPayload decode(RegistryFriendlyByteBuf buf) {
            return new FluidPumpPayload(buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readUtf(256),
                    buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                    buf.readBoolean(), buf.readBoolean(), buf.readVarInt(),
                    buf.readUtf(64), buf.readUtf(CustomNames.MAX_LENGTH));
        }
        @Override public void encode(RegistryFriendlyByteBuf buf, FluidPumpPayload p) {
            buf.writeVarInt(p.containerId());
            buf.writeVarInt(p.energy());
            buf.writeVarInt(p.fluidAmount());
            buf.writeUtf(p.fluidId(), 256);
            buf.writeVarInt(p.portModes());
            buf.writeVarInt(p.redstoneMode());
            buf.writeBoolean(p.automationAllowed());
            buf.writeBoolean(p.replaceDrainedWithCobble());
            buf.writeBoolean(p.paused());
            buf.writeVarInt(p.intakeDepth());
            buf.writeUtf(p.statusKey(), 64);
            buf.writeUtf(p.customName(), CustomNames.MAX_LENGTH);
        }
    };

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "fluid_pump_rename"));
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
            if (context.player().containerMenu instanceof FluidPumpMenu menu && menu.containerId == payload.containerId) {
                menu.accept(payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && !sp.isSpectator()
                    && sp.containerMenu instanceof FluidPumpMenu menu && menu.containerId == payload.containerId) {
                menu.renameFromClient(sp, payload.customName());
            }
        });
    }

    @Override public Type<FluidPumpPayload> type() { return TYPE; }
}
