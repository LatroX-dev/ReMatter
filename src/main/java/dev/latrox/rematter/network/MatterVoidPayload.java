package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CellPartitionData;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.MatterVoidBlockEntity;
import dev.latrox.rematter.content.MatterVoidMenu;
import dev.latrox.rematter.content.PipeValveBlockEntity;
import dev.latrox.rematter.content.RedstoneMode;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Authorized viewer sync and filter configuration packet for the Universal Void / Matter Annihilator. */
public final class MatterVoidPayload {
    private MatterVoidPayload() {}

    public record State(int containerId, int filterRevision, int appliedSeq,
                        boolean filterWhitelist, List<Identifier> filterIds,
                        int portModes, int redstoneMode, boolean automationAllowed, boolean paused,
                        long voidedCount, String customName) implements CustomPacketPayload {
        public static final Type<State> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_void_state"));
        public State {
            if (containerId < 0 || filterRevision < 0 || appliedSeq < 0
                    || redstoneMode < 0 || redstoneMode >= RedstoneMode.values().length || voidedCount < 0L) {
                throw new IllegalArgumentException("Invalid matter void snapshot");
            }
            filterIds = PipeValveBlockEntity.sanitizeFilter(filterIds);
            customName = CustomNames.sanitize(customName);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, State> CODEC = new StreamCodec<>() {
            @Override public State decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                int rev = buf.readVarInt();
                int seq = buf.readVarInt();
                boolean wl = buf.readBoolean();
                int n = Math.clamp(buf.readVarInt(), 0, MatterVoidBlockEntity.MAX_FILTER_ENTRIES);
                var ids = new ArrayList<Identifier>(n);
                for (int i = 0; i < n; i++) {
                    Identifier id = Identifier.tryParse(buf.readUtf(CellPartitionData.MAX_ID_LENGTH));
                    if (id != null && !id.getPath().isEmpty()) ids.add(id);
                }
                return new State(cid, rev, seq, wl, ids, buf.readVarInt(), buf.readVarInt(), buf.readBoolean(),
                        buf.readBoolean(), buf.readVarLong(), buf.readUtf(CustomNames.MAX_LENGTH));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, State s) {
                buf.writeVarInt(s.containerId());
                buf.writeVarInt(s.filterRevision());
                buf.writeVarInt(s.appliedSeq());
                buf.writeBoolean(s.filterWhitelist());
                buf.writeVarInt(s.filterIds().size());
                for (Identifier id : s.filterIds()) buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
                buf.writeVarInt(s.portModes());
                buf.writeVarInt(s.redstoneMode());
                buf.writeBoolean(s.automationAllowed());
                buf.writeBoolean(s.paused());
                buf.writeVarLong(s.voidedCount());
                buf.writeUtf(s.customName(), CustomNames.MAX_LENGTH);
            }
        };
        @Override public Type<State> type() { return TYPE; }
    }

    public record Configure(int containerId, int expectedRevision, int clientSeq,
                            boolean filterWhitelist, List<Identifier> filterIds) implements CustomPacketPayload {
        public static final Type<Configure> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_void_config"));
        public Configure {
            if (containerId < 0 || expectedRevision < 0 || clientSeq < 0 || filterIds == null || filterIds.size() > MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                throw new IllegalArgumentException("Invalid matter void configure payload");
            }
            var unique = new java.util.LinkedHashSet<Identifier>(filterIds.size());
            for (Identifier id : filterIds) {
                if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH || !unique.add(id)) {
                    throw new IllegalArgumentException("Invalid or duplicate matter void filter identifier");
                }
            }
            filterIds = List.copyOf(unique);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Configure> CODEC = new StreamCodec<>() {
            @Override public Configure decode(RegistryFriendlyByteBuf buf) {
                int cid = buf.readVarInt();
                int rev = buf.readVarInt();
                int seq = buf.readVarInt();
                boolean wl = buf.readBoolean();
                int n = buf.readVarInt();
                if (n < 0 || n > MatterVoidBlockEntity.MAX_FILTER_ENTRIES) {
                    throw new IllegalArgumentException("Invalid matter void filter count: " + n);
                }
                var ids = new ArrayList<Identifier>(n);
                for (int i = 0; i < n; i++) {
                    String raw = buf.readUtf(CellPartitionData.MAX_ID_LENGTH);
                    Identifier id = raw.isEmpty() ? null : Identifier.tryParse(raw);
                    if (id == null || id.getPath().isEmpty() || id.toString().length() > CellPartitionData.MAX_ID_LENGTH) {
                        throw new IllegalArgumentException("Invalid matter void filter entry: " + raw);
                    }
                    ids.add(id);
                }
                return new Configure(cid, rev, seq, wl, ids);
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Configure c) {
                buf.writeVarInt(c.containerId());
                buf.writeVarInt(c.expectedRevision());
                buf.writeVarInt(c.clientSeq());
                buf.writeBoolean(c.filterWhitelist());
                buf.writeVarInt(c.filterIds().size());
                for (Identifier id : c.filterIds()) buf.writeUtf(id.toString(), CellPartitionData.MAX_ID_LENGTH);
            }
        };
        @Override public Type<Configure> type() { return TYPE; }
    }

    public record Rename(int containerId, String customName) implements CustomPacketPayload {
        public static final Type<Rename> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "matter_void_rename"));
        public Rename {
            if (containerId < 0) throw new IllegalArgumentException("Invalid matter void rename payload");
            customName = CustomNames.sanitize(customName);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Rename> CODEC = new StreamCodec<>() {
            @Override public Rename decode(RegistryFriendlyByteBuf buf) {
                return new Rename(buf.readVarInt(), buf.readUtf(CustomNames.MAX_LENGTH));
            }
            @Override public void encode(RegistryFriendlyByteBuf buf, Rename r) {
                buf.writeVarInt(r.containerId());
                buf.writeUtf(r.customName(), CustomNames.MAX_LENGTH);
            }
        };
        @Override public Type<Rename> type() { return TYPE; }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("1");
        registrar.playToClient(State.TYPE, State.CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof MatterVoidMenu menu && menu.containerId == payload.containerId) {
                menu.acceptState(payload);
            }
        });
        registrar.playToServer(Configure.TYPE, Configure.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && !sp.isSpectator()
                    && sp.containerMenu instanceof MatterVoidMenu menu && menu.containerId == payload.containerId) {
                menu.configureFromClient(sp, payload);
            }
        });
        registrar.playToServer(Rename.TYPE, Rename.CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer sp && !sp.isSpectator()
                    && sp.containerMenu instanceof MatterVoidMenu menu && menu.containerId == payload.containerId) {
                menu.renameFromClient(sp, payload.customName());
            }
        });
    }
}
