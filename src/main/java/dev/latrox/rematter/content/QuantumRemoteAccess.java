package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumEdit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/** Only the local console needs reach. Ownership, claims and live bindings are checked in their own levels. */
public final class QuantumRemoteAccess {
    private QuantumRemoteAccess() {}

    static boolean editable(QuantumControllerBlockEntity hub, QuantumConnectorBlockEntity link, Player player) {
        return hub.canManageSecurity(player) && link.live() && link.owner() != null
                && link.getLevel() instanceof ServerLevel world && world.mayInteract(player, link.getBlockPos())
                && MachineAccess.allows(world, link.owner(), link.securityMode(), player)
                && MachineAccess.canManage(link.owner(), player);
    }

    /** Validate every destination before the first write, including earlier pages of this same search. */
    public static boolean apply(QuantumControllerBlockEntity hub, ServerPlayer player, QuantumBatch batch,
                                Map<GlobalPos, UUID> offered) {
        if (!hub.canManageSecurity(player) || !(hub.getLevel() instanceof ServerLevel level)
                || !level.mayInteract(player, hub.getBlockPos())) return false;
        var network = hub.network(batch.network());
        var registry = QuantumNetworks.get(level);
        if (network == null || !network.canManage(player) || registry.network(batch.network()) != network) return false;
        var requested = new HashSet<>(batch.keys());
        var targets = new ArrayList<Target>(requested.size());
        for (var link : registry.links(network)) {
            UUID key = link.remoteKey();
            if (!requested.remove(key)) continue;
            if (!(link.getLevel() instanceof ServerLevel world) || link.network() != network
                    || !key.equals(offered.get(GlobalPos.of(world.dimension(), link.getBlockPos())))
                    || !editable(hub, link, player)) return false;
            targets.add(new Target(link, key, link.mode()));
        }
        if (!requested.isEmpty()) return false;
        if (batch.changes(QuantumBatch.MODE) && !setModes(hub, targets, network, player, batch.mode())) return false;
        for (var target : targets) {
            var link = target.link;
            if (batch.changes(QuantumBatch.LIMIT)) link.setLimit(batch.limit());
            if (batch.changes(QuantumBatch.PRIORITY)) link.setPriority(batch.priority());
            if (batch.changes(QuantumBatch.REDSTONE) && link.redstoneMode() != batch.redstone()) {
                link.setRedstoneMode(batch.redstone());
            }
        }
        return true;
    }

    private record Target(QuantumConnectorBlockEntity link, UUID key, Mode original) {}

    /** A mode change updates the world and can trigger neighbor callbacks. Delay all other writes until it succeeds. */
    private static boolean setModes(QuantumControllerBlockEntity hub, List<Target> targets, QuantumNetwork network, ServerPlayer player, Mode mode) {
        var changed = new ArrayList<Target>();
        boolean complete = false;
        try {
            for (var target : targets) {
                var link = target.link;
                if (!link.remoteKey().equals(target.key) || link.network() != network
                        || !editable(hub, link, player)) return false;
                if (target.original != mode) {
                    link.setMode(mode);
                    if (link.mode() != mode) return false;
                    changed.add(target);
                }
            }
            for (var target : targets) {
                var link = target.link;
                if (link.network() != network || link.mode() != mode || !editable(hub, link, player)) return false;
            }
            complete = true;
            return true;
        } finally {
            if (!complete) for (var target : changed.reversed()) {
                if (target.link.live() && target.link.mode() == mode) target.link.setMode(target.original);
            }
        }
    }

    /** Re-resolve the offered UUID on the server. No coordinate lookup, chunk ticket or index fallback. */
    public static boolean apply(QuantumControllerBlockEntity hub, ServerPlayer player, QuantumEdit edit) {
        if (!hub.canManageSecurity(player) || !(hub.getLevel() instanceof ServerLevel level)
                || !level.mayInteract(player, hub.getBlockPos())) return false;
        var source = hub.network(edit.source());
        var target = hub.network(edit.destination());
        var registry = QuantumNetworks.get(level);
        if (source == null || !source.canManage(player) || target == null || !target.permits(player.getUUID()) || registry.network(source.id()) != source
                || registry.network(target.id()) != target) return false;
        for (var link : registry.links(source)) {
            if (!link.remoteKey().equals(edit.key())) continue;
            if (link.network() != source || !editable(hub, link, player) || !target.permits(link.owner())) return false;
            if (link.mode() != edit.mode()) {
                link.setMode(edit.mode());
                if (link.mode() != edit.mode() || link.network() != source || !editable(hub, link, player)) return false;
            }
            if (link.limit() != edit.limit()) link.setLimit(edit.limit());
            if (link.priority() != edit.priority()) link.setPriority(edit.priority());
            if (!link.customName().equals(edit.label())) link.setCustomName(edit.label());
            if (source != target) link.bind(target.id());
            if (link.redstoneMode() != edit.redstone()) link.setRedstoneMode(edit.redstone());
            return true;
        }
        return false;
    }
}
