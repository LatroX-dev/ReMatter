package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/** Captures the normal packets addressed to a server-side menu player without opening a socket. */
record MenuPacketCapture(ServerPlayer player, List<CustomPacketPayload> payloads, EmbeddedChannel channel) implements AutoCloseable {
    static MenuPacketCapture connect(ServerLevel level) {
        var profile = new GameProfile(UUID.randomUUID(), "TerminalTest");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var player = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation());
        var payloads = new ArrayList<CustomPacketPayload>();
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(level.getServer(), connection, player, cookie) {
            @Override public void send(Packet<?> packet) {
                if (packet instanceof ClientboundCustomPayloadPacket custom) payloads.add(custom.payload());
            }
        };
        return new MenuPacketCapture(player, payloads, channel);
    }

    @Override public void close() { channel.finishAndReleaseAll(); }

    <T extends CustomPacketPayload> List<T> ofType(Class<T> type) {
        return payloads.stream().filter(type::isInstance).map(type::cast).toList();
    }
}
