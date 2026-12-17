package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.EnergyHandlerUtil;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** One server-side pass per loaded network. Every pair of handlers shares a single FE transaction. */
final class QuantumRouter {
    static final int MAX_ATTEMPTS = 8192;
    private final QuantumNetwork network;
    private final List<Endpoint> inputs = new ArrayList<>();
    private final List<Endpoint> storage = new ArrayList<>();
    private final List<Endpoint> outputs = new ArrayList<>();
    private final java.util.Map<java.util.UUID, Integer> charged = new java.util.HashMap<>();
    long input, output, charging, tick;
    private int attempts, budget;
    private boolean running;

    private record Endpoint(@Nullable QuantumConnectorBlockEntity device, EnergyHandler energy,
                            ServerLevel level, BlockPos pos) {}

    QuantumRouter(QuantumNetwork network) {
        this.network = network;
    }

    boolean transferring() { return running; }

    void reset() { input = output = charging = 0; }

    private void beginInterval() {
        tick = network.registry.time();
        input = network.portFlow.input(tick);
        output = network.portFlow.output(tick);
        charging = 0;
    }

    void tick(ServerLevel server) { tick(server, null); }

    void tick(ServerLevel server, @Nullable Player player) {
        tick(server, player, MAX_ATTEMPTS);
    }

    int tick(ServerLevel server, @Nullable Player player, int budget) {
        if (running || !network.online() || Transaction.getLifecycle() != Transaction.Lifecycle.NONE) return 0;
        this.budget = budget;
        running = true;
        try {
            beginInterval();
            long received = input;
            long delivered = output;
            attempts = 0;
            gather();
            // Consumers see current production before drawing down reserves.
            for (var sink : outputs) supply(sink, Integer.MAX_VALUE);
            for (var hub : network.registry.chargers(network.id())) {
                hub.charger.clear();
                var owner = hub.owner();
                if (owner == null || !network.id().equals(hub.networkId()) || !hub.live()
                        || !network.permits(owner) || hub.redstonePaused()) continue;
                var user = player != null && owner.equals(player.getUUID()) ? player : server.getServer().getPlayerList().getPlayer(owner);
                if (user == null || user.isSpectator() || !user.isAlive()) continue;
                int seen = charged.getOrDefault(owner, 0);
                charged.put(owner, seen | hub.chargingMask());
                hub.charger.charge(user, hub.chargingMask() & ~seen, (receiver, amount) -> {
                    int moved = supply(new Endpoint(null, receiver, server, BlockPos.ZERO), amount);
                    charging += moved;
                    return moved;
                });
            }
            // Only surplus production goes to a battery. Never shuffle stored FE between batteries.
            var buffer = new Endpoint(null, network.buffer, server, BlockPos.ZERO);
            int surplus = (int) Math.clamp(received - delivered, 0L, network.buffer.getAmountAsLong());
            for (var sink : storage) {
                send(inputs, sink, Integer.MAX_VALUE);
                if (surplus > 0) surplus -= move(buffer, sink, surplus);
            }
            send(inputs, buffer, Integer.MAX_VALUE);
            return attempts;
        } finally {
            charged.clear();
            inputs.clear();
            storage.clear();
            outputs.clear();
            running = false;
        }
    }

    private void gather() {
        var links = network.registry.links(network);
        // Keep equal priorities fair without re-sorting or mutating the shared snapshot.
        for (int first = 0, end; first < links.size(); first = end) {
            end = first + 1;
            while (end < links.size() && links.get(end).priority() == links.get(first).priority()) end++;
            int count = end - first;
            int offset = Math.floorMod(tick, count);
            for (int i = 0; i < count; i++) gather(links.get(first + (i + offset) % count));
        }
    }

    private void gather(QuantumConnectorBlockEntity link) {
        var hub = link.network();
        // The same access check catches team changes without a separate network scan.
        link.syncFrame(hub);
        if (hub != network || !(link.getLevel() instanceof ServerLevel level)) return;
        var target = link.endpoint();
        if (target == null) return;
        var endpoint = new Endpoint(link, target, level, link.target());
        switch (link.mode()) {
            case INPUT -> inputs.add(endpoint);
            case OUTPUT -> outputs.add(endpoint);
            case BIDIRECTIONAL -> storage.add(endpoint);
        }
    }

    private int supply(Endpoint sink, int wanted) {
        int initial = sink.device == null ? wanted : Math.min(wanted, sink.device.allowance(tick, false));
        int left = initial - send(inputs, sink, initial);
        if (left > 0 && network.buffer.getAmountAsLong() > 0) {
            left -= move(new Endpoint(null, network.buffer, network.registry.level(), BlockPos.ZERO), sink, left);
        }
        if (left > 0) left -= send(storage, sink, left);
        return initial - left;
    }

    private int send(List<Endpoint> sources, Endpoint sink, int amount) {
        int left = amount;
        for (var source : sources) {
            if (left <= 0 || attempts >= budget) break;
            left -= move(source, sink, left);
        }
        return amount - left;
    }

    private boolean valid(Endpoint endpoint) {
        var link = endpoint.device;
        return link == null || (link.network() == network && !link.redstonePaused() && link.target().equals(endpoint.pos));
    }

    private int move(Endpoint source, Endpoint sink, int requested) {
        if (attempts >= budget) return 0;
        attempts++;
        if (source.energy == sink.energy) return 0;
        if (source.level == sink.level && source.pos.equals(sink.pos) && source.device != null && sink.device != null) return 0;
        if (source.device != null) requested = Math.min(requested, source.device.allowance(tick, true));
        if (sink.device != null) requested = Math.min(requested, sink.device.allowance(tick, false));
        if (requested <= 0 || !valid(source) || !valid(sink)) return 0;
        int moved;
        try (var tx = Transaction.openRoot()) {
            moved = EnergyHandlerUtil.move(source.energy, sink.energy, requested, tx);
            if (moved <= 0 || moved > requested || !network.online() || !valid(source) || !valid(sink)) return 0;
            if (source.device != null) source.device.flow.record(tick, moved, tx);
            if (sink.device != null) sink.device.flow.record(tick, -moved, tx);
            tx.commit();
        }
        if (source.device != null) {
            if (source.device.mode() == Mode.INPUT) input += moved;
        }
        if (sink.device != null) {
            if (sink.device.mode() == Mode.OUTPUT) output += moved;
        }
        return moved;
    }
}
