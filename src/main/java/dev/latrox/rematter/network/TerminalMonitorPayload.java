package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.MachineMenu;
import dev.latrox.rematter.content.MachineSnapshot;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/**
 * Server-authoritative Network Stock & Automation Monitor snapshot for wired and wireless Matter Terminals.
 * Summarizes cells, Drives, workers, emitters, Void Cell coverage, machine target caps, emitter thresholds,
 * and live rolling per-substance net rates (u/min).
 */
public record TerminalMonitorPayload(
        int containerId,
        int nodes,
        int drives,
        int finiteCells,
        int voidCells,
        boolean voidUnrestricted,
        int activeWorkers,
        int totalWorkers,
        int activeEmitters,
        int totalEmitters,
        long used,
        long capacity,
        Filter filter,
        int firstRow,
        int totalRows,
        List<MonitorRow> rows
) implements CustomPacketPayload {
    public static final int MAX_ROWS = 64;
    public static final TerminalMonitorPayload EMPTY = new TerminalMonitorPayload(
            -1, 0, 0, 0, 0, false, 0, 0, 0, 0, 0, 0, Filter.ALL, 0, 0, List.of());
    public static final Type<TerminalMonitorPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "terminal_monitor"));

    public enum Filter {
        ALL, RATES, RULES;

        public boolean includes(RowKind kind) {
            return switch (this) {
                case ALL -> true;
                case RATES -> kind == RowKind.RATE;
                case RULES -> kind != RowKind.RATE;
            };
        }
    }

    /** Updates only the requested view. The server sends it on the next normal menu refresh. */
    public record Query(int containerId, Filter filter, int firstRow) implements CustomPacketPayload {
        public Query {
            Objects.requireNonNull(filter);
            if (firstRow < 0) throw new IllegalArgumentException("Invalid monitor offset");
        }

        public static final Type<Query> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "terminal_monitor_query"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Query> CODEC = new StreamCodec<>() {
            @Override public Query decode(RegistryFriendlyByteBuf buf) {
                return new Query(buf.readVarInt(), buf.readEnum(Filter.class), buf.readVarInt());
            }

            @Override public void encode(RegistryFriendlyByteBuf buf, Query query) {
                buf.writeVarInt(query.containerId());
                buf.writeEnum(query.filter());
                buf.writeVarInt(query.firstRow());
            }
        };

        @Override public Type<Query> type() { return TYPE; }
    }

    public enum RowKind {
        RATE,
        TARGET_CAP,
        LEVEL_EMITTER,
        VOID_OVERFLOW
    }

    public record MonitorRow(
            RowKind kind,
            String substanceId,
            String phase,
            boolean known,
            String contextId,
            long current,
            long limit,
            boolean active,
            boolean belowMode
    ) {
        public MonitorRow {
            Objects.requireNonNull(kind);
            Objects.requireNonNull(substanceId);
            Objects.requireNonNull(phase);
            Objects.requireNonNull(contextId);
        }
    }

    public TerminalMonitorPayload {
        Objects.requireNonNull(filter);
        rows = List.copyOf(rows);
        if (firstRow < 0 || totalRows < firstRow || rows.size() != Math.min(MAX_ROWS, totalRows - firstRow)) {
            throw new IllegalArgumentException("Invalid monitor window");
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, TerminalMonitorPayload> CODEC = new StreamCodec<>() {
        @Override
        public TerminalMonitorPayload decode(RegistryFriendlyByteBuf buf) {
            int containerId = buf.readVarInt();
            int nodes = buf.readVarInt();
            int drives = buf.readVarInt();
            int finiteCells = buf.readVarInt();
            int voidCells = buf.readVarInt();
            boolean voidUnrestricted = buf.readBoolean();
            int activeWorkers = buf.readVarInt();
            int totalWorkers = buf.readVarInt();
            int activeEmitters = buf.readVarInt();
            int totalEmitters = buf.readVarInt();
            long used = buf.readVarLong();
            long capacity = buf.readVarLong();
            Filter filter = buf.readEnum(Filter.class);
            int firstRow = buf.readVarInt();
            int totalRows = buf.readVarInt();
            int count = MachineSnapshot.count(buf, MAX_ROWS);
            var rows = new ArrayList<MonitorRow>(count);
            for (int i = 0; i < count; i++) {
                rows.add(new MonitorRow(
                        buf.readEnum(RowKind.class),
                        buf.readUtf(MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH),
                        buf.readUtf(8),
                        buf.readBoolean(),
                        buf.readUtf(MachineSnapshot.MAX_CHOICE_ID_LENGTH),
                        buf.readVarLong(),
                        buf.readVarLong(),
                        buf.readBoolean(),
                        buf.readBoolean()));
            }
            return new TerminalMonitorPayload(
                    containerId, nodes, drives, finiteCells, voidCells, voidUnrestricted,
                    activeWorkers, totalWorkers, activeEmitters, totalEmitters, used, capacity, filter, firstRow, totalRows, rows);
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, TerminalMonitorPayload payload) {
            buf.writeVarInt(payload.containerId());
            buf.writeVarInt(payload.nodes());
            buf.writeVarInt(payload.drives());
            buf.writeVarInt(payload.finiteCells());
            buf.writeVarInt(payload.voidCells());
            buf.writeBoolean(payload.voidUnrestricted());
            buf.writeVarInt(payload.activeWorkers());
            buf.writeVarInt(payload.totalWorkers());
            buf.writeVarInt(payload.activeEmitters());
            buf.writeVarInt(payload.totalEmitters());
            buf.writeVarLong(payload.used());
            buf.writeVarLong(payload.capacity());
            buf.writeEnum(payload.filter());
            buf.writeVarInt(payload.firstRow());
            buf.writeVarInt(payload.totalRows());
            buf.writeVarInt(payload.rows().size());
            for (MonitorRow row : payload.rows()) {
                buf.writeEnum(row.kind());
                buf.writeUtf(row.substanceId(), MachineSnapshot.MAX_SUBSTANCE_ID_LENGTH);
                buf.writeUtf(row.phase(), 8);
                buf.writeBoolean(row.known());
                buf.writeUtf(row.contextId(), MachineSnapshot.MAX_CHOICE_ID_LENGTH);
                buf.writeVarLong(row.current());
                buf.writeVarLong(row.limit());
                buf.writeBoolean(row.active());
                buf.writeBoolean(row.belowMode());
            }
        }
    };

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar("2");
        registrar.playToServer(Query.TYPE, Query.CODEC, (query, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof MachineMenu menu
                    && menu.containerId == query.containerId()) {
                menu.acceptMonitorQuery(query);
            }
        });
        registrar.playToClient(TYPE, CODEC, (payload, context) -> {
            if (context.player().containerMenu instanceof MachineMenu menu
                    && menu.containerId == payload.containerId()) {
                menu.acceptTerminalMonitor(payload);
            }
        });
    }

    @Override
    public Type<TerminalMonitorPayload> type() {
        return TYPE;
    }
}
