package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.PipeValveBlockEntity;
import dev.latrox.rematter.content.PipeValveBlockEntity.DirectionMode;
import dev.latrox.rematter.content.PipeValveBlockEntity.GateMode;
import dev.latrox.rematter.content.PipeValveMenu;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Payloads for Pipe Valve C2S configuration and S2C live gate/direction/filter state sync. */
public final class PipeValvePayload {
    private PipeValvePayload() {}

    private static List<Identifier> readFilterStrict(RegistryFriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > PipeValveBlockEntity.MAX_FILTER_ENTRIES) {
            throw new IllegalArgumentException("Invalid Pipe Valve filter count: " + count);
        }
        var list = new ArrayList<Identifier>(count);
        for (int i = 0; i < count; i++) {
            String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
            Identifier id = raw.isEmpty() ? null : Identifier.tryParse(raw);
            if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                throw new IllegalArgumentException("Invalid Pipe Valve filter identifier: " + raw);
            }
            list.add(id);
        }
        return PipeValveBlockEntity.sanitizeFilter(list);
    }

    private static Direction readDirectionStrict(RegistryFriendlyByteBuf buf) {
        int ord = buf.readVarInt();
        Direction[] dirs = Direction.values();
        if (ord < 0 || ord >= dirs.length) {
            throw new IllegalArgumentException("Invalid Direction ordinal: " + ord);
        }
        return dirs[ord];
    }

    private static void writeFilter(RegistryFriendlyByteBuf buf, List<Identifier> ids) {
        buf.writeVarInt(ids.size());
        for (var id : ids) {
            buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
        }
    }

    public record Configure(int containerId, GateMode gateMode, DirectionMode directionMode,
                            int rateLimit, boolean filterWhitelist, List<Identifier> filterIds, String customName)
            implements CustomPacketPayload {
        public static final Type<Configure> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pipe_valve_configure"));

        public Configure {
            if (containerId < 0 || gateMode == null || directionMode == null
                    || rateLimit < 0 || rateLimit > PipeValveBlockEntity.MAX_RATE_LIMIT
                    || filterIds == null || filterIds.size() > PipeValveBlockEntity.MAX_FILTER_ENTRIES) {
                throw new IllegalArgumentException("Invalid Pipe Valve configuration");
            }
            for (var id : filterIds) {
                if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                    throw new IllegalArgumentException("Invalid Pipe Valve filter entry");
                }
            }
            filterIds = PipeValveBlockEntity.sanitizeFilter(filterIds);
            customName = CustomNames.sanitize(customName);
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, Configure> CODEC = new StreamCodec<>() {
            @Override
            public Configure decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                GateMode g = GateMode.byIndexStrict(buf.readVarInt());
                DirectionMode d = DirectionMode.byIndexStrict(buf.readVarInt());
                int rate = buf.readVarInt();
                boolean wl = buf.readBoolean();
                List<Identifier> ids = readFilterStrict(buf);
                String name = buf.readUtf(CustomNames.MAX_LENGTH);
                return new Configure(cid, g, d, rate, wl, ids, name);
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, Configure payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeVarInt(payload.gateMode.ordinal());
                buf.writeVarInt(payload.directionMode.ordinal());
                buf.writeVarInt(payload.rateLimit);
                buf.writeBoolean(payload.filterWhitelist);
                writeFilter(buf, payload.filterIds);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
            }
        };

        @Override public Type<Configure> type() { return TYPE; }
    }

    public record State(int containerId, GateMode gateMode, DirectionMode directionMode, Direction facing,
                        int rateLimit, boolean filterWhitelist, List<Identifier> filterIds,
                        boolean open, boolean powered, String customName)
            implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(
                Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "pipe_valve_state"));

        public State {
            if (containerId < 0 || gateMode == null || directionMode == null || facing == null
                    || rateLimit < 0 || rateLimit > PipeValveBlockEntity.MAX_RATE_LIMIT
                    || filterIds == null || filterIds.size() > PipeValveBlockEntity.MAX_FILTER_ENTRIES) {
                throw new IllegalArgumentException("Invalid Pipe Valve state");
            }
            for (var id : filterIds) {
                if (id == null || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                    throw new IllegalArgumentException("Invalid Pipe Valve state filter entry");
                }
            }
            filterIds = PipeValveBlockEntity.sanitizeFilter(filterIds);
            customName = CustomNames.sanitize(customName);
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = new StreamCodec<>() {
            @Override
            public State decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                GateMode g = GateMode.byIndexStrict(buf.readVarInt());
                DirectionMode d = DirectionMode.byIndexStrict(buf.readVarInt());
                Direction f = readDirectionStrict(buf);
                int rate = buf.readVarInt();
                boolean wl = buf.readBoolean();
                List<Identifier> ids = readFilterStrict(buf);
                boolean open = buf.readBoolean();
                boolean powered = buf.readBoolean();
                String name = buf.readUtf(CustomNames.MAX_LENGTH);
                return new State(cid, g, d, f, rate, wl, ids, open, powered, name);
            }

            @Override
            public void encode(RegistryFriendlyByteBuf buf, State payload) {
                buf.writeVarInt(payload.containerId);
                buf.writeVarInt(payload.gateMode.ordinal());
                buf.writeVarInt(payload.directionMode.ordinal());
                buf.writeVarInt(payload.facing.ordinal());
                buf.writeVarInt(payload.rateLimit);
                buf.writeBoolean(payload.filterWhitelist);
                writeFilter(buf, payload.filterIds);
                buf.writeBoolean(payload.open);
                buf.writeBoolean(payload.powered);
                buf.writeUtf(payload.customName, CustomNames.MAX_LENGTH);
            }
        };

        @Override public Type<State> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToServer(Configure.TYPE, Configure.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player
                    && player.containerMenu instanceof PipeValveMenu menu
                    && menu.containerId == payload.containerId()) {
                menu.configureFromClient(player, payload);
            }
        });
        registrar.playToClient(State.TYPE, State.CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof PipeValveMenu menu
                    && menu.containerId == payload.containerId()) {
                menu.acceptState(payload);
            }
        });
    }
}
