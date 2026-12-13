package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.ChemicalTankBlockEntity.TransferMode;
import dev.latrox.rematter.content.ChemicalTankMenu;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.PressurizedTankTier;
import dev.latrox.rematter.content.TankFilter;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Network payloads for Pressurized Tank configuration and live state synchronization. */
public final class ChemicalTankPayload {
    public static final int MAX_CONTENT_ID_LENGTH = CellPartitionData.MAX_ID_LENGTH + 8;

    private ChemicalTankPayload() {}

    /** Bounds display content ID strings safely for menu init & S2C packets without altering lossless storage. */
    public static String boundedContentId(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) return "";
        if (raw.length() <= MAX_CONTENT_ID_LENGTH) return raw;
        return raw.substring(0, MAX_CONTENT_ID_LENGTH - 3) + "...";
    }

    public record Configure(int containerId, TransferMode transferMode, TankFilter filter, boolean clearContents)
            implements CustomPacketPayload {
        public static final Type<Configure> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank_configure"));
        public Configure {
            if (transferMode == null) transferMode = TransferMode.BUFFER;
            if (filter == null) filter = TankFilter.NONE;
            if (containerId < 0) {
                throw new IllegalArgumentException("Invalid Pressurized Tank configuration");
            }
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Configure> CODEC = new StreamCodec<>() {
            @Override public Configure decode(RegistryFriendlyByteBuf buf) {
                return new Configure(buf.readVarInt(), buf.readEnum(TransferMode.class),
                        TankFilter.readBuf(buf), buf.readBoolean());
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Configure payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeEnum(payload.transferMode);
                TankFilter.writeBuf(buf, payload.filter);
                buf.writeBoolean(payload.clearContents);
            }
        };
        @Override public Type<Configure> type() { return TYPE; }
    }

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank_rename"));
        public Rename { customName = CustomNames.sanitize(customName); }
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> CODEC = new StreamCodec<>() {
            @Override public Rename decode(RegistryFriendlyByteBuf buf) { return new Rename(buf.readVarInt(), buf.readUtf(CustomNames.MAX_LENGTH)); }
            @Override public void encode(RegistryFriendlyByteBuf buf, Rename payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
            }
        };
        @Override public Type<Rename> type() { return TYPE; }
    }

    public record State(int containerId, PressurizedTankTier tier, TransferMode transferMode, TankFilter filter,
                        @Nullable SubstanceKey storedSubstance, String contentId, long storedAmount,
                        boolean networkReady, String customName, int packedPortModes, FluidResource displayFluid)
            implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "chemical_tank_state"));
        public State {
            if (tier == null) tier = PressurizedTankTier.BASIC;
            if (transferMode == null) transferMode = TransferMode.BUFFER;
            if (filter == null) filter = TankFilter.NONE;
            contentId = boundedContentId(contentId);
            storedAmount = Math.clamp(storedAmount, 0L, tier.capacity());
            customName = CustomNames.sanitize(customName);
            if (displayFluid == null || storedAmount <= 0L) displayFluid = FluidResource.EMPTY;
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = new StreamCodec<>() {
            @Override public State decode(RegistryFriendlyByteBuf buf) {
                return new State(buf.readVarInt(), buf.readEnum(PressurizedTankTier.class),
                        buf.readEnum(TransferMode.class),
                        TankFilter.readBuf(buf),
                        buf.readBoolean() ? CellTransferPayload.readKey(buf) : null,
                        buf.readUtf(MAX_CONTENT_ID_LENGTH),
                        buf.readVarLong(), buf.readBoolean(), buf.readUtf(CustomNames.MAX_LENGTH),
                        buf.readVarInt(),
                        buf.readBoolean() ? FluidResource.STREAM_CODEC.decode(buf) : FluidResource.EMPTY);
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, State payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeEnum(payload.tier);
                buf.writeEnum(payload.transferMode);
                TankFilter.writeBuf(buf, payload.filter);
                buf.writeBoolean(payload.storedSubstance != null);
                if (payload.storedSubstance != null) CellTransferPayload.writeKey(buf, payload.storedSubstance);
                buf.writeUtf(payload.contentId, MAX_CONTENT_ID_LENGTH);
                buf.writeVarLong(payload.storedAmount);
                buf.writeBoolean(payload.networkReady);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
                buf.writeVarInt(payload.packedPortModes);
                dev.latrox.rematter.content.ChemicalTankBlockEntity.writeSafeDisplayFluid(buf, payload.displayFluid);
            }
        };
        @Override public Type<State> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("4");
        registrar.playToServer(Configure.TYPE, Configure.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof ChemicalTankMenu menu
                    && menu.containerId == payload.containerId) {
                menu.configureFromClient(player, payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, ctx) -> {
            if (ctx.player() instanceof ServerPlayer player && player.containerMenu instanceof ChemicalTankMenu menu
                    && menu.containerId == payload.containerId) {
                menu.renameFromClient(player, payload.customName);
            }
        });
        registrar.playToClient(State.TYPE, State.CODEC, (payload, ctx) -> {
            if (ctx.player().containerMenu instanceof ChemicalTankMenu menu && menu.containerId == payload.containerId) {
                menu.acceptState(payload);
            }
        });
    }
}
