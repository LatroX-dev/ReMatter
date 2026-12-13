package dev.latrox.rematter.network;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.MachineSnapshot;
import dev.latrox.rematter.content.RouteJobHandler;
import dev.latrox.rematter.content.TerminalBatchPlanner;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Client-to-server request to start a verified network job or feed inventory feedstocks + queue synthesis from the Route Finder. */
public record RouteJobPayload(
        int containerId,
        Action action,
        TerminalBatchPlanner.TargetKind targetKind,
        String targetId,
        String phase,
        int batches,
        List<FeedEntry> feeds) implements CustomPacketPayload {

    public enum Action {
        START_NETWORK_JOB,
        FEED_AND_START_JOB,
        FEED_UNLOCK_SAMPLE
    }

    public record FeedEntry(String itemId, int count) {
        /** Full 36-slot player inventory (36 * 64 = 2304). */
        public static final int MAX_FEED_COUNT = 2_304;
        public FeedEntry {
            if (itemId == null || itemId.isEmpty() || itemId.length() > MachineSnapshot.MAX_CHOICE_ID_LENGTH
                    || count <= 0 || count > MAX_FEED_COUNT) {
                throw new IllegalArgumentException("Invalid route feed entry");
            }
        }
    }

    public static final int MAX_FEEDS = 4;
    public static final Type<RouteJobPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, "route_job"));

    public RouteJobPayload {
        if (targetId == null || targetId.length() > MachineSnapshot.MAX_CHOICE_ID_LENGTH
                || phase == null || phase.length() > TerminalBatchRequestPayload.MAX_PHASE_LEN
                || batches < 1 || batches > TerminalBatchPlanner.MAX_REQUEST_BATCHES
                || feeds == null || feeds.size() > MAX_FEEDS) {
            throw new IllegalArgumentException("Invalid route job payload");
        }
        feeds = List.copyOf(feeds);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, RouteJobPayload> CODEC = new StreamCodec<>() {
        @Override
        public RouteJobPayload decode(RegistryFriendlyByteBuf buf) {
            int cid = buf.readVarInt();
            Action action = buf.readEnum(Action.class);
            var kind = buf.readEnum(TerminalBatchPlanner.TargetKind.class);
            String target = buf.readUtf(MachineSnapshot.MAX_CHOICE_ID_LENGTH);
            String phase = buf.readUtf(TerminalBatchRequestPayload.MAX_PHASE_LEN);
            int batches = buf.readVarInt();
            int feedCount = buf.readVarInt();
            if (feedCount < 0 || feedCount > MAX_FEEDS) {
                throw new IllegalArgumentException("Route feed count out of bounds: " + feedCount);
            }
            List<FeedEntry> feeds = new ArrayList<>(feedCount);
            for (int i = 0; i < feedCount; i++) {
                feeds.add(new FeedEntry(buf.readUtf(MachineSnapshot.MAX_CHOICE_ID_LENGTH), buf.readVarInt()));
            }
            return new RouteJobPayload(cid, action, kind, target, phase, batches, feeds);
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, RouteJobPayload payload) {
            buf.writeVarInt(payload.containerId());
            buf.writeEnum(payload.action());
            buf.writeEnum(payload.targetKind());
            buf.writeUtf(payload.targetId(), MachineSnapshot.MAX_CHOICE_ID_LENGTH);
            buf.writeUtf(payload.phase(), TerminalBatchRequestPayload.MAX_PHASE_LEN);
            buf.writeVarInt(payload.batches());
            buf.writeVarInt(payload.feeds().size());
            for (FeedEntry feed : payload.feeds()) {
                buf.writeUtf(feed.itemId(), MachineSnapshot.MAX_CHOICE_ID_LENGTH);
                buf.writeVarInt(feed.count());
            }
        }
    };

    @Override
    public Type<RouteJobPayload> type() {
        return TYPE;
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToServer(TYPE, CODEC, (payload, context) -> {
            if (context.player() instanceof ServerPlayer player && !player.isSpectator()) {
                RouteJobHandler.handle(player, payload);
            }
        });
    }
}
