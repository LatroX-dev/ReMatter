package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.PipeConnectionMode;
import dev.latrox.rematter.content.PipeConnectorConfig;
import dev.latrox.rematter.content.PipeConnectorMenu;
import dev.latrox.rematter.content.PipeSideOverride;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Authorized viewer sync and per-side configuration packets for the built-in Transport Pipe Connector UI. */
public final class PipeConnectorPayload {
    private PipeConnectorPayload() {}

    public record SideSnapshot(PipeSideOverride override, PipeConnectionMode mode, PipeConnectorConfig config) {}

    public record State(int containerId, int appliedSeq, boolean redstoneRegionLoaded, boolean redstoneActive,
                        int conduitMask, int endpointMask, List<SideSnapshot> sides) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pipe_connector_state"));

        public State {
            if (containerId < 0 || appliedSeq < 0 || sides == null || sides.size() != Direction.values().length) {
                throw new IllegalArgumentException("Invalid pipe connector state");
            }
            conduitMask &= 0x3F;
            endpointMask &= 0x3F;
            sides = List.copyOf(sides);
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = new StreamCodec<>() {
            @Override public State decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                int seq = buf.readVarInt();
                boolean regionLoaded = buf.readBoolean();
                boolean rs = buf.readBoolean();
                int cMask = buf.readVarInt();
                int eMask = buf.readVarInt();
                var list = new ArrayList<SideSnapshot>(Direction.values().length);
                for (int i = 0; i < Direction.values().length; i++) {
                    var ov = PipeSideOverride.byIndex(buf.readVarInt());
                    int mOrd = buf.readVarInt();
                    var modes = PipeConnectionMode.values();
                    var mode = mOrd >= 0 && mOrd < modes.length ? modes[mOrd] : PipeConnectionMode.NONE;
                    var cfg = PipeConnectorConfig.decode(buf);
                    list.add(new SideSnapshot(ov, mode, cfg));
                }
                return new State(cid, seq, regionLoaded, rs, cMask, eMask, list);
            }

            @Override public void encode(RegistryFriendlyByteBuf buf, State s) {
                buf.writeVarInt(s.containerId());
                buf.writeVarInt(s.appliedSeq());
                buf.writeBoolean(s.redstoneRegionLoaded());
                buf.writeBoolean(s.redstoneActive());
                buf.writeVarInt(s.conduitMask());
                buf.writeVarInt(s.endpointMask());
                for (var side : s.sides()) {
                    buf.writeVarInt(side.override().ordinal());
                    buf.writeVarInt(side.mode().ordinal());
                    side.config().encode(buf);
                }
            }
        };

        @Override public Type<State> type() { return TYPE; }
    }

    public record ConfigureSide(int containerId, int clientSeq, Direction side, PipeSideOverride override, PipeConnectorConfig config)
            implements CustomPacketPayload {
        public static final Type<ConfigureSide> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pipe_connector_configure"));

        public ConfigureSide {
            if (containerId < 0 || clientSeq < 0 || side == null || override == null || config == null) {
                throw new IllegalArgumentException("Invalid pipe connector update");
            }
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, ConfigureSide> CODEC = new StreamCodec<>() {
            @Override public ConfigureSide decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                int seq = buf.readVarInt();
                int dOrd = buf.readVarInt();
                Direction[] dirs = Direction.values();
                if (dOrd < 0 || dOrd >= dirs.length) {
                    throw new IllegalArgumentException("Invalid pipe connector direction: " + dOrd);
                }
                int ovOrd = buf.readVarInt();
                PipeSideOverride[] ovVals = PipeSideOverride.values();
                if (ovOrd < 0 || ovOrd >= ovVals.length) {
                    throw new IllegalArgumentException("Invalid pipe side override: " + ovOrd);
                }
                PipeConnectorConfig cfg = PipeConnectorConfig.decodeStrict(buf);
                return new ConfigureSide(cid, seq, dirs[dOrd], ovVals[ovOrd], cfg);
            }

            @Override public void encode(RegistryFriendlyByteBuf buf, ConfigureSide p) {
                buf.writeVarInt(p.containerId());
                buf.writeVarInt(p.clientSeq());
                buf.writeVarInt(p.side().ordinal());
                buf.writeVarInt(p.override().ordinal());
                p.config().encode(buf);
            }
        };

        @Override public Type<ConfigureSide> type() { return TYPE; }
    }

    /** Shared packet-boundary guard verifying player state, open menu class, and matching containerId. */
    public static boolean handleConfigureSide(ServerPlayer sp, ConfigureSide payload) {
        if (sp == null || payload == null || sp.isSpectator()) return false;
        if (!(sp.containerMenu instanceof PipeConnectorMenu menu) || menu.containerId != payload.containerId()) {
            return false;
        }
        menu.configureFromClient(sp, payload);
        return true;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, State.CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof PipeConnectorMenu menu && menu.containerId == payload.containerId()) {
                menu.acceptState(payload);
            }
        });
        registrar.playToServer(ConfigureSide.TYPE, ConfigureSide.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp) {
                handleConfigureSide(sp, payload);
            }
        });
    }
}
