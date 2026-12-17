package dev.latrox.rematter.energy;

import dev.latrox.rematter.content.QuantumControllerBlockEntity;
import dev.latrox.rematter.content.QuantumDirectory;
import dev.latrox.rematter.content.QuantumRemoteAccess;
import dev.latrox.rematter.content.QuantumTelemetry;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumDevices;
import dev.latrox.rematter.network.QuantumEdit;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Action;
import dev.latrox.rematter.network.QuantumPayload.Host;
import dev.latrox.rematter.network.QuantumPayload.Sample;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/** Per-open-menu navigation. Viewing a network never rebinds a connector or the charger. */
final class QuantumConsole {
    private final QuantumControllerBlockEntity hub;
    private @Nullable UUID view;
    private int offset, networkOffset;
    private final java.util.Set<UUID> offeredNetworks = new java.util.HashSet<>();
    private boolean history, initialized;
    private @Nullable QuantumDevices query;
    // At most one offered revision per location. A new search or network invalidates the selection.
    private final Map<GlobalPos, UUID> offeredDevices = new HashMap<>();

    QuantumConsole(QuantumControllerBlockEntity hub) { this.hub = hub; }

    private boolean select(ServerPlayer player, @Nullable UUID id) {
        if (id != null || hub.consoleId() != null) {
            QuantumViewHistory.remember(player, hub.ensureConsoleId(), id);
        }
        show(id);
        return true;
    }

    private void show(@Nullable UUID id) {
        query = null;
        offeredDevices.clear();
        view = id;
        offset = 0;
    }

    private static int pageOf(List<Network> visible, @Nullable UUID id) {
        if (id != null) {
            for (int i = 0; i < visible.size(); i++) {
                if (visible.get(i).id().equals(id)) return i - i % QuantumPayload.NETWORK_PAGE;
            }
        }
        return 0;
    }

    private static boolean listed(List<Network> visible, UUID id) {
        return visible.stream().anyMatch(net -> net.id().equals(id));
    }

    record Snapshot(QuantumTelemetry.Status status, Host host, boolean online, QuantumDevices.@Nullable Page devices) {}

    Snapshot snapshot(ServerPlayer player, boolean manager) {
        var visible = QuantumTelemetry.hosted(hub, player);
        if (!initialized) {
            initialized = true;
            view = QuantumViewHistory.last(player, hub.consoleId());
            networkOffset = pageOf(visible, view);
        }
        if (view == null ? !visible.isEmpty() : !listed(visible, view)) {
            // Merely opening a console should not allocate a preference or evict an explicit selection.
            if (view != null) QuantumViewHistory.remember(player, hub.ensureConsoleId(), null);
            show(visible.isEmpty() ? null : visible.getFirst().id());
            networkOffset = 0;
        }
        if (networkOffset >= visible.size()) networkOffset = 0;
        var choices = visible.subList(networkOffset, Math.min(visible.size(), networkOffset + QuantumPayload.NETWORK_PAGE));
        for (var choice : choices) offeredNetworks.add(choice.id());
        var net = hub.network(view);
        if (!manager) offeredDevices.clear();
        var directory = query == null ? null : new QuantumDirectory(query);
        var status = QuantumTelemetry.read(hub, player, view, offset, QuantumPayload.MAX_LINKS, directory);
        if (offset > 0 && offset >= status.rows()) {
            offset = 0;
            status = QuantumTelemetry.read(hub, player, view, offset, QuantumPayload.MAX_LINKS);
        }
        var page = directory == null ? null : directory.result();
        if (page != null) {
            query = page.query();
            for (var row : page.rows()) {
                if (row.position() != null && row.link().remote() != null) {
                    offeredDevices.put(row.position(), row.link().remote().key());
                }
            }
        }
        boolean configure = manager && net != null && net.canManage(player);
        var source = player.getUUID().equals(hub.owner()) ? visible.stream()
                .filter(row -> row.id().equals(hub.chargingNetwork())).findFirst().orElse(null) : null;
        List<Sample> samples = history && net != null ? QuantumTelemetry.history(net, player).stream()
                .map(s -> new Sample(s.input(), s.output(), s.charging())).toList() : List.of();
        if (source != null) offeredNetworks.add(source.id());
        var host = new Host(choices, source, configure && hub.canRemoveNetwork(view), offset, status.rows(), samples,
                networkOffset, visible.size(), hub.canCreateNetwork(player), configure);
        return new Snapshot(status, host, net != null && net.online(), page);
    }

    private boolean offered(ServerPlayer player, QuantumPayload state, UUID id) {
        var net = hub.network(id);
        return (offeredNetworks.contains(id) || current(state, id)) && net != null && net.permits(player.getUUID());
    }

    private boolean current(QuantumPayload state, UUID id) {
        return id != null && id.equals(view) && state.network() != null && id.equals(state.network().id());
    }

    boolean browse(ServerPlayer player, QuantumPayload state, QuantumDevices request) {
        if (!current(state, request.network()) || !offered(player, state, request.network())) return false;
        if (query == null || !request.sameFilter(query)) offeredDevices.clear();
        query = request.status() == QuantumDevices.CLOSE ? null : request;
        return true;
    }

    boolean edit(ServerPlayer player, QuantumPayload state, QuantumBatch batch) {
        return state.manager() && query != null && current(state, batch.network())
                && offered(player, state, batch.network()) && QuantumRemoteAccess.apply(hub, player, batch, offeredDevices);
    }

    boolean edit(ServerPlayer player, QuantumPayload state, QuantumEdit edit) {
        if (!state.manager() || !current(state, edit.source()) || !offered(player, state, edit.destination())) return false;
        // A valid UUID from another page, menu or old revision is not sufficient.
        return state.links().stream().anyMatch(l -> l.remote() != null && l.remote().key().equals(edit.key()))
                && QuantumRemoteAccess.apply(hub, player, edit);
    }

    boolean apply(ServerPlayer player, QuantumPayload state, Action action) {
        var id = action.network();
        int value = action.value();
        switch (action.operation()) {
            case HISTORY -> {
                history = value != 0;
                return true;
            }
            case NETWORK_WINDOW -> {
                if (value % QuantumPayload.NETWORK_PAGE != 0 || value >= state.host().networkTotal()) return false;
                networkOffset = value;
                return true;
            }
            case VIEW -> { return offered(player, state, id) && select(player, id); }
            case WINDOW -> {
                if (!current(state, id) || value >= state.host().total() || !offered(player, state, id)) return false;
                offset = value;
                return true;
            }
            default -> { if (!state.manager() || !hub.canManageSecurity(player)) return false; }
        }
        if (id != null && !offered(player, state, id)) return false;
        return switch (action.operation()) {
            case CONFIGURE -> current(state, id) && hub.configureNetwork(player, id, action.name(),
                    value, SecurityMode.values()[action.option()]);
            case CREATE -> {
                if (!state.host().canCreate()) yield false;
                var created = hub.createNetwork(player, action.name(), value, SecurityMode.values()[action.option()]);
                if (created == null) yield false;
                networkOffset = pageOf(QuantumTelemetry.hosted(hub, player), created.id());
                yield select(player, created.id());
            }
            case REMOVE -> current(state, id) && state.host().removable() && hub.removeNetwork(player, id)
                    && select(player, hub.chargingNetwork());
            case CHARGE_NETWORK -> hub.assignCharging(player, id) && select(player, id);
            case CHARGING -> {
                if (!player.getUUID().equals(hub.owner()) || !current(state, hub.chargingNetwork()) || !offered(player, state, view)) yield false;
                hub.setChargingMask(hub.chargingMask() ^ (1 << value));
                yield true;
            }
            default -> false;
        };
    }
}
