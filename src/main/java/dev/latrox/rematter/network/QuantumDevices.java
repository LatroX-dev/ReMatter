package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.network.QuantumPayload.Link;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

/** A filter over the whole selected network, independent of the overview's live telemetry window. */
public record QuantumDevices(int containerId, BlockPos position, UUID network, String search,
                             int status, int mode, int offset) implements CustomPacketPayload {
    public static final Type<QuantumDevices> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_devices"));
    public static final int CLOSE = -1, ALL = 0, LOADED = 1, OFFLINE = 2, PAGE = 6;

    public QuantumDevices {
        if (containerId < 0 || offset < 0 || status < CLOSE || status > OFFLINE || mode < 0 || mode > Mode.values().length) {
            throw new IllegalArgumentException("Invalid device filter");
        }
        search = Link.label(search);
    }

    @Override public Type<QuantumDevices> type() { return TYPE; }

    public boolean sameFilter(QuantumDevices other) {
        return network.equals(other.network) && mode == other.mode && status == other.status && search.equals(other.search);
    }

    public QuantumDevices firstPage() {
        return offset == 0 ? this : new QuantumDevices(containerId, position, network, search, status, mode, 0);
    }

    public record Row(Link link, boolean loaded, @Nullable GlobalPos position) {
        public Row {
            if (!loaded && (link.remote() != null || link.rate() != 0 || link.capacity() != 0)) {
                throw new IllegalArgumentException("Offline row contains live data");
            }
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, QuantumDevices> CODEC = new StreamCodec<>() {
        @Override public QuantumDevices decode(RegistryFriendlyByteBuf b) {
            return new QuantumDevices(b.readVarInt(), b.readBlockPos(), b.readUUID(), b.readUtf(CustomNames.MAX_LENGTH),
                    b.readVarInt(), b.readVarInt(), b.readVarInt());
        }

        @Override public void encode(RegistryFriendlyByteBuf b, QuantumDevices q) {
            b.writeVarInt(q.containerId);
            b.writeBlockPos(q.position);
            b.writeUUID(q.network);
            b.writeUtf(q.search, CustomNames.MAX_LENGTH);
            b.writeVarInt(q.status);
            b.writeVarInt(q.mode);
            b.writeVarInt(q.offset);
        }
    };

    public record Page(QuantumDevices query, List<Row> rows, int total) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "quantum_device_page"));
        @Override public Type<Page> type() { return TYPE; }

        public Page {
            if (query.status == CLOSE || total < 0 || query.offset > Math.max(0, total - 1)
                    || rows.size() != Math.min(PAGE, total - query.offset)) {
                throw new IllegalArgumentException("Invalid device page");
            }
            rows = List.copyOf(rows);
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = new StreamCodec<>() {
            @Override public Page decode(RegistryFriendlyByteBuf b) {
                var query = QuantumDevices.CODEC.decode(b);
                int total = b.readVarInt();
                var rows = new ArrayList<Row>();
                for (int n = QuantumPayload.count(b, PAGE); n > 0; --n) {
                    var link = QuantumPayload.readLink(b);
                    rows.add(new Row(link, b.readBoolean(), b.readBoolean() ? GlobalPos.STREAM_CODEC.decode(b) : null));
                }
                return new Page(query, rows, total);
            }

            @Override public void encode(RegistryFriendlyByteBuf b, Page page) {
                QuantumDevices.CODEC.encode(b, page.query);
                b.writeVarInt(page.total);
                b.writeVarInt(page.rows.size());
                for (var row : page.rows) {
                    QuantumPayload.writeLink(b, row.link);
                    b.writeBoolean(row.loaded);
                    b.writeBoolean(row.position != null);
                    if (row.position != null) GlobalPos.STREAM_CODEC.encode(b, row.position);
                }
            }
        };
    }
}
