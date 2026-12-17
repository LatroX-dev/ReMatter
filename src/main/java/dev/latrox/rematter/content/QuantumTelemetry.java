package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Nameable;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/** Bounded, viewer-specific data. Never copy device or item NBT into a menu update. */
public final class QuantumTelemetry {
    public record Network(UUID id, String name, int color, SecurityMode access) {
        public Network {
            if (!QuantumColor.valid(color)) throw new IllegalArgumentException("Invalid network color");
        }
    }
    public record Link(Block block, String deviceName, String connectorName, Mode mode, int rate, long stored,
                       long capacity, @Nullable QuantumConnectorBlockEntity editable) {}
    public record Status(@Nullable Network network, List<Link> links, int rows, int connections,
                         long input, long output, long charging, long stored, long capacity,
                         ItemStack chargingItem, long itemEnergy, long itemCapacity) {}
    private static final Status OFFLINE = new Status(null, List.of(), 0, 0, 0, 0, 0, 0, 0, ItemStack.EMPTY, 0, 0);

    private QuantumTelemetry() {}

    private static Network network(QuantumNetwork controller) {
        return new Network(controller.id(), controller.networkName(), controller.networkColor(), controller.networkAccess());
    }

    static Stream<QuantumNetwork> visibleNetworks(Player player) {
        if (!(player.level() instanceof ServerLevel level)) return Stream.empty();
        return QuantumNetworks.get(level).networks().stream()
                .filter(c -> c.permits(player.getUUID()))
                .sorted(Comparator.comparing((QuantumNetwork net) -> !net.canManage(player))
                        .thenComparing(QuantumNetwork::networkName).thenComparing(QuantumNetwork::id));
    }

    public static List<Network> networks(Player player) {
        return visibleNetworks(player).map(QuantumTelemetry::network).toList();
    }

    public static List<Network> hosted(QuantumControllerBlockEntity hub, Player viewer) {
        return hub.canUse(viewer) ? networks(viewer) : List.of();
    }

    public static List<QuantumStatistics.Second> history(QuantumNetwork net, Player viewer) {
        if (!net.online() || !net.permits(viewer.getUUID())) return List.of();
        return net.statistics.history();
    }

    /** A public network does not grant permission to read private labels at the other end. */
    private static Link describe(QuantumConnectorBlockEntity link, ServerLevel world, LevelChunk chunk, Player viewer,
                                 int rate, long stored, long capacity, boolean editable) {
        var target = link.target();
        Block block = chunk.getBlockState(target).isAir() ? link.getBlockState().getBlock() : chunk.getBlockState(target).getBlock();
        String deviceName = "", connectorName = "";
        // A remote connector may be in another dimension, so check its policy in its own world.
        if (world.mayInteract(viewer, link.getBlockPos())
                && MachineAccess.allows(world, link.owner(), link.securityMode(), viewer)) {
            connectorName = link.customName();
            if (world.mayInteract(viewer, target)) {
                var device = chunk.getBlockEntity(target);
                if (device instanceof MachinePortBlockEntity port) {
                    var machine = port.controller(link.face());
                    if (machine != null && machine.networkLive() && machine.canAccess(viewer)
                            && world.mayInteract(viewer, machine.getBlockPos())) {
                        block = machine.getBlockState().getBlock();
                        deviceName = machine.customName();
                    }
                } else {
                    deviceName = customName(device, viewer);
                }
            }
        }
        return new Link(block, CustomNames.sanitize(deviceName), CustomNames.sanitize(connectorName),
                link.mode(), rate, stored, capacity, editable ? link : null);
    }

    private static String customName(@Nullable BlockEntity device, Player viewer) {
        if (device == null || device.isRemoved()) return "";
        return switch (device) {
            case MachineBlockEntity machine -> machine.networkLive() && machine.canAccess(viewer) ? machine.customName() : "";
            case EnergyCubeBlockEntity cube -> !cube.locked() && cube.canAccess(viewer) ? cube.customName() : "";
            case WirelessAccessPointBlockEntity ap -> ap.canAccess(viewer) ? ap.customName() : "";
            case SpatialAnchorBlockEntity anchor -> anchor.canAccess(viewer) ? anchor.customName() : "";
            case ChargingPadBlockEntity pad -> pad.canAccess(viewer) ? pad.customName() : "";
            case FluidPumpBlockEntity pump -> pump.canAccess(viewer) ? pump.customName() : "";
            case MatterCableRelayBlockEntity relay -> relay.canAccess(viewer) ? relay.customName() : "";
            case Nameable named -> {
                if (named instanceof BaseContainerBlockEntity container && !container.canOpen(viewer)) yield "";
                var name = named.getCustomName();
                yield name == null ? "" : name.getString(CustomNames.MAX_LENGTH);
            }
            default -> "";
        };
    }

    public static Status read(QuantumDeviceBlockEntity device, Player player) {
        return read(device, player, device.networkId(), 0, 30);
    }

    public static Status read(QuantumDeviceBlockEntity device, Player player, @Nullable UUID view, int offset, int pageSize) {
        return read(device, player, view, offset, pageSize, null);
    }

    public static Status read(QuantumDeviceBlockEntity device, Player player, @Nullable UUID view, int offset,
                              int pageSize, @Nullable QuantumDirectory directory) {
        if (!device.canUse(player) || !(device.getLevel() instanceof ServerLevel level)) return OFFLINE;
        var registry = QuantumNetworks.get(level);
        var net = device instanceof QuantumControllerBlockEntity own ? own.network(view) :
                ((QuantumConnectorBlockEntity) device).network();
        boolean manager = device instanceof QuantumControllerBlockEntity && device.canManageSecurity(player) && net != null && net.canManage(player);
        if (net == null || registry.network(net.id()) != net || !net.permits(player.getUUID())) {
            if (!(device instanceof QuantumConnectorBlockEntity local)) return OFFLINE;
            var handler = local.attachedHandler();
            if (handler == null) return OFFLINE;
            var chunk = CablePowerAccess.loaded(level, local.target());
            if (chunk == null) return OFFLINE;
            long capacity = Math.max(0, handler.getCapacityAsLong());
            long stored = Math.clamp(handler.getAmountAsLong(), 0L, capacity);
            var link = describe(local, level, chunk, player, 0, stored, capacity, false);
            return new Status(null, List.of(link), 1, 1, 0, 0, 0, 0, 0, ItemStack.EMPTY, 0, 0);
        }
        var router = net.router;
        var links = new ArrayList<Link>();
        long stored = net.buffer.getAmountAsLong();
        long capacity = QuantumControllerBlockEntity.CAPACITY;
        record Attachment(ServerLevel level, net.minecraft.core.BlockPos pos) {}
        var batteries = new HashSet<Attachment>();
        int connections = 0, rows = 0;
        var candidates = device instanceof QuantumConnectorBlockEntity single ? List.of(single) : registry.links(net);
        for (var link : candidates) {
            if (link.network() != net || !(link.getLevel() instanceof ServerLevel world)) continue;
            boolean browsing = directory != null && directory.wants(link.mode());
            var target = link.target();
            var chunk = CablePowerAccess.loaded(world, target);
            if (chunk == null) {
                // A loaded dock can be moved even if its machine lies across an unloaded chunk boundary.
                if (manager && QuantumRemoteAccess.editable((QuantumControllerBlockEntity) device, link, player)) {
                    var row = new Link(link.getBlockState().getBlock(), "", link.customName(), link.mode(), 0, 0, 0, link);
                    if (rows++ >= offset && links.size() < pageSize) links.add(row);
                    if (browsing) directory.loaded(row, world, link);
                }
                continue;
            }
            var handler = link.attachedHandler();
            int rate = link.rate(router.tick);
            boolean connected = handler != null || rate != 0 && chunk.getBlockEntity(target) != null;
            // Keep a disconnected dock configurable without counting it as a connected machine.
            boolean visible = rows >= offset && links.size() < pageSize;
            boolean editable = manager && (!connected || visible || browsing) && QuantumRemoteAccess.editable((QuantumControllerBlockEntity) device, link, player);
            if (!connected && !editable) continue;
            if (connected) connections++;
            long max = handler == null ? 0 : Math.max(0, handler.getCapacityAsLong());
            long amount = handler == null ? 0 : Math.clamp(handler.getAmountAsLong(), 0L, max);
            if (handler != null && link.mode() == Mode.BIDIRECTIONAL && batteries.add(new Attachment(world, target))) {
                stored += Math.min(amount, Long.MAX_VALUE - stored);
                capacity += Math.min(max, Long.MAX_VALUE - capacity);
            }
            rows++;
            if (visible || browsing) {
                var row = describe(link, world, chunk, player, rate, amount, max, editable);
                if (visible) links.add(row);
                if (browsing) directory.loaded(row, world, link);
            }
        }
        if (directory != null) directory.offline(net, player);
        var charger = device instanceof QuantumControllerBlockEntity hub && player.getUUID().equals(device.owner())
                && net.id().equals(hub.chargingNetwork()) ? hub.charger : null;
        return new Status(network(net), List.copyOf(links), rows, connections, router.input, router.output, router.charging,
                stored, capacity, charger != null ? charger.item : ItemStack.EMPTY, charger != null ? charger.energy : 0, charger != null ? charger.capacity : 0);
    }
}
