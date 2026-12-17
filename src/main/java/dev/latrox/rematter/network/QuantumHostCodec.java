package dev.latrox.rematter.network;

import dev.latrox.rematter.content.QuantumStatistics;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.network.QuantumPayload.Host;
import dev.latrox.rematter.network.QuantumPayload.Remote;
import dev.latrox.rematter.network.QuantumPayload.Sample;
import java.util.ArrayList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.jspecify.annotations.Nullable;

/** The charging source can be outside the visible page. */
final class QuantumHostCodec {
    private QuantumHostCodec() {}

    static void writeRemote(RegistryFriendlyByteBuf b, @Nullable Remote remote) {
        b.writeBoolean(remote != null);
        if (remote != null) {
            b.writeUUID(remote.key());
            b.writeVarInt(remote.limit());
            b.writeVarInt(remote.priority());
            b.writeEnum(remote.redstone());
        }
    }

    static @Nullable Remote readRemote(RegistryFriendlyByteBuf b) {
        return b.readBoolean() ? new Remote(b.readUUID(), b.readVarInt(), b.readVarInt(), b.readEnum(RedstoneMode.class)) : null;
    }

    static void write(RegistryFriendlyByteBuf b, Host host) {
        b.writeVarInt(host.networks().size());
        for (var n : host.networks()) QuantumPayload.writeNetwork(b, n);
        b.writeBoolean(host.charging() != null);
        if (host.charging() != null) QuantumPayload.writeNetwork(b, host.charging());
        b.writeVarInt(host.networkOffset());
        b.writeVarInt(host.networkTotal());
        b.writeBoolean(host.canCreate());
        b.writeBoolean(host.canConfigure());
        b.writeBoolean(host.removable());
        b.writeVarInt(host.offset());
        b.writeVarInt(host.total());
        b.writeVarInt(host.history().size());
        for (Sample sample : host.history()) {
            b.writeVarLong(sample.input());
            b.writeVarLong(sample.output());
            b.writeVarLong(sample.charging());
        }
    }

    static Host read(RegistryFriendlyByteBuf b) {
        var networks = new ArrayList<Network>();
        for (int n = QuantumPayload.count(b, QuantumPayload.NETWORK_PAGE); n > 0; --n) {
            networks.add(QuantumPayload.readNetwork(b));
        }
        var source = b.readBoolean() ? QuantumPayload.readNetwork(b) : null;
        int start = b.readVarInt(), size = b.readVarInt();
        boolean create = b.readBoolean(), configure = b.readBoolean();
        boolean removable = b.readBoolean();
        int offset = b.readVarInt(), total = b.readVarInt();
        var history = new ArrayList<Sample>();
        for (int n = QuantumPayload.count(b, QuantumStatistics.SECONDS); n > 0; --n) {
            history.add(new Sample(b.readVarLong(), b.readVarLong(), b.readVarLong()));
        }
        return new Host(networks, source, removable, offset, total, history, start, size, create, configure);
    }
}
