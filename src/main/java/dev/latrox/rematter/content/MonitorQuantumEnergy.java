package dev.latrox.rematter.content;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.OverviewData;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.Reading;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** A monitor watches one world network. Sampling never walks connectors or calls attached machines. */
final class MonitorQuantumEnergy {
    private MonitorQuantumEnergy() {}

    static String sourceKey(MatterMonitorBlockEntity monitor) {
        return "quantum:" + monitor.quantumNetworkId();
    }

    private static boolean visible(MatterMonitorBlockEntity monitor, QuantumNetwork net, @Nullable Player viewer) {
        return MachineMatterNetwork.visible(monitor.securityMode(), net.networkAccess())
                && net.permits(monitor.owner()) && (viewer == null || net.permits(viewer.getUUID()));
    }

    /** Only explicit interaction builds a sorted directory. The monitor stores the identity, never an index. */
    static @Nullable UUID next(MatterMonitorBlockEntity monitor, Player player, boolean forward) {
        var choices = QuantumTelemetry.visibleNetworks(player)
                .filter(net -> visible(monitor, net, null))
                .map(QuantumNetwork::id).toList();
        if (choices.isEmpty()) return null;
        UUID selected = monitor.quantumNetworkId();
        int current = selected == null ? -1 : choices.indexOf(selected);
        if (current < 0) return forward ? choices.getFirst() : choices.getLast();
        return choices.get(Math.floorMod(current + (forward ? 1 : -1), choices.size()));
    }

    static @Nullable QuantumNetwork resolve(MatterMonitorBlockEntity monitor, @Nullable Player viewer) {
        if (monitor.quantumNetworkId() == null || !monitor.networkLive()
                || !(monitor.getLevel() instanceof ServerLevel server)) return null;
        var net = QuantumNetworks.get(server).network(monitor.quantumNetworkId());
        return net != null && visible(monitor, net, viewer) ? net : null;
    }

    static Reading sample(MatterMonitorBlockEntity monitor, @Nullable Player viewer) {
        var net = resolve(monitor, viewer);
        if (net == null) return Reading.EMPTY;
        var router = net.router;
        long in = router.input;
        long out = router.output + Math.min(router.charging, Long.MAX_VALUE - router.output);
        return new Reading(net.buffer.getAmountAsLong(), QuantumControllerBlockEntity.CAPACITY, in - out, true,
                net.networkName(), net.networkColor(), "FE", "IN " + rate(in) + " OUT " + rate(out) + " FE/t",
                OverviewData.EMPTY, List.of());
    }

    // Keep both rates and the unit within the 32-character detail field, even at Long.MAX_VALUE.
    private static String rate(long value) {
        if (value < 10_000) return Long.toString(value);
        int group = 0;
        while (value >= 10_000) {
            value /= 1_000;
            group++;
        }
        return Long.toString(value) + " kMGTPE".charAt(group);
    }
}
