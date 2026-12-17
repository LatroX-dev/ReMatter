package dev.latrox.rematter.network;

import dev.latrox.rematter.content.QuantumColor;
import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.content.CustomNames;
import dev.latrox.rematter.content.QuantumChargingSlots;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumControllerBlockEntity;
import dev.latrox.rematter.content.QuantumStatistics;
import dev.latrox.rematter.content.QuantumTelemetry;
import dev.latrox.rematter.content.QuantumTelemetry.Network;
import dev.latrox.rematter.content.RedstoneMode;
import dev.latrox.rematter.content.SecurityMode;
import dev.latrox.rematter.energy.QuantumMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

/** Per-viewer telemetry. Icons are registry keys only, never inventory contents or item components. */
public record QuantumPayload(int containerId, BlockPos position, boolean controller, boolean manager,
                             String customName, SecurityMode security, RedstoneMode redstone,
                             boolean paused, boolean online, boolean bound, @Nullable Network network,
                             int chargingMask, Mode mode, int limit, int priority,
                             int connections, long input, long output, long charging, long stored, long capacity,
                             Identifier chargingItem, long itemEnergy, long itemCapacity,
                             List<Link> links, Host host) implements CustomPacketPayload {
    public static final Type<QuantumPayload> TYPE = new Type<>(id("quantum_state"));
    public static final int COLORS = QuantumControllerBlockEntity.COLOR_COUNT, MAX_LINKS = 30, MAX_NETWORKS = 60, MAX_PRIORITY = 1000;
    public static final int NETWORK_PAGE = 8;
    private static final int ICON_LENGTH = 512;

    public QuantumPayload {
        if (containerId < 0 || chargingMask < 0 || chargingMask > QuantumChargingSlots.ALL || limit < 0
                || priority < -MAX_PRIORITY || priority > MAX_PRIORITY || connections < 0
                || input < 0 || output < 0 || charging < 0 || stored < 0 || capacity < stored
                || itemEnergy < 0 || itemCapacity < itemEnergy || links.size() > MAX_LINKS) {
            throw new IllegalArgumentException("Invalid quantum state");
        }
        customName = CustomNames.sanitize(customName);
        links = List.copyOf(links);
    }

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath(ReMatter.MOD_ID, path); }
    @Override public Type<QuantumPayload> type() { return TYPE; }

    /** Raw FE totals for each complete interval of twenty game ticks. */
    public record Sample(long input, long output, long charging) {
        public Sample {
            if (input < 0 || output < 0 || charging < 0) throw new IllegalArgumentException("Invalid energy history");
        }
    }

    public record Host(List<Network> networks, @Nullable Network charging, boolean removable, int offset,
                       int total, List<Sample> history, int networkOffset, int networkTotal,
                       boolean canCreate, boolean canConfigure) {
        public static final Host EMPTY = connector(false);
        public static Host connector(boolean canCreate) {
            return new Host(List.of(), null, false, 0, 0, List.of(), 0, 0, canCreate, false);
        }
        public Host {
            if (history.size() > QuantumStatistics.SECONDS || total < 0 || offset < 0 || offset % MAX_LINKS != 0
                    || offset > Math.max(0, total - 1) || networkTotal < 0 || networkOffset < 0
                    || networkOffset % NETWORK_PAGE != 0 || networkOffset > Math.max(0, networkTotal - 1)
                    || networks.size() != Math.min(NETWORK_PAGE, networkTotal - networkOffset)
                    || networks.stream().map(Network::id).distinct().count() != networks.size()) {
                throw new IllegalArgumentException("Invalid network window");
            }
            networks = List.copyOf(networks);
            history = List.copyOf(history);
        }
        public @Nullable UUID chargingSource() { return charging == null ? null : charging.id(); }
    }

    static boolean validTransfer(int limit, int priority, RedstoneMode redstone) {
        return limit >= 0 && priority >= -MAX_PRIORITY && priority <= MAX_PRIORITY && redstone != RedstoneMode.PULSE;
    }

    public record Remote(UUID key, int limit, int priority, RedstoneMode redstone) {
        public Remote {
            if (!validTransfer(limit, priority, redstone)) throw new IllegalArgumentException("Invalid connector transfer");
        }
    }

    public record Link(Identifier block, String deviceName, String connectorName, Mode mode, int rate, long stored,
                       long capacity, @Nullable Remote remote) {
        public Link(Identifier block, String deviceName, String connectorName, Mode mode, int rate, long stored, long capacity) {
            this(block, deviceName, connectorName, mode, rate, stored, capacity, null);
        }

        public Link {
            if (stored < 0 || capacity < stored) throw new IllegalArgumentException("Invalid link storage");
            deviceName = label(deviceName);
            connectorName = label(connectorName);
        }

        public static Link from(QuantumTelemetry.Link row) {
            var device = row.editable();
            var remote = device == null ? null : new Remote(device.remoteKey(), device.limit(), device.priority(), device.redstoneMode());
            return new Link(BuiltInRegistries.BLOCK.getKey(row.block()), row.deviceName(), row.connectorName(),
                    row.mode(), row.rate(), row.stored(), row.capacity(), remote);
        }

        static String label(String value) {
            String clean = CustomNames.sanitize(value);
            // A name at the UTF-16 limit may end halfway through a supplementary character.
            return !clean.isEmpty() && Character.isHighSurrogate(clean.charAt(clean.length() - 1))
                    ? clean.substring(0, clean.length() - 1).stripTrailing() : clean;
        }
    }

    private static void writeIcon(RegistryFriendlyByteBuf b, Identifier item) {
        String key = item.toString();
        b.writeUtf(key.length() <= ICON_LENGTH ? key : "minecraft:air", ICON_LENGTH);
    }

    static int count(RegistryFriendlyByteBuf b, int max) {
        int count = b.readVarInt();
        if (count < 0 || count > max) throw new IllegalArgumentException("Invalid quantum row count");
        return count;
    }

    static void writeNetwork(RegistryFriendlyByteBuf b, Network n) {
        b.writeUUID(n.id());
        b.writeUtf(n.name(), CustomNames.MAX_LENGTH);
        b.writeVarInt(n.color());
        b.writeEnum(n.access());
    }

    static Network readNetwork(RegistryFriendlyByteBuf b) {
        return new Network(b.readUUID(), b.readUtf(CustomNames.MAX_LENGTH), b.readVarInt(), b.readEnum(SecurityMode.class));
    }

    static Link readLink(RegistryFriendlyByteBuf b) {
        return new Link(Identifier.parse(b.readUtf(ICON_LENGTH)), b.readUtf(CustomNames.MAX_LENGTH),
                b.readUtf(CustomNames.MAX_LENGTH),
                b.readEnum(Mode.class), b.readVarInt(), b.readVarLong(), b.readVarLong(), QuantumHostCodec.readRemote(b));
    }

    static void writeLink(RegistryFriendlyByteBuf b, Link link) {
        writeIcon(b, link.block);
        b.writeUtf(link.deviceName, CustomNames.MAX_LENGTH);
        b.writeUtf(link.connectorName, CustomNames.MAX_LENGTH);
        b.writeEnum(link.mode);
        b.writeVarInt(link.rate);
        b.writeVarLong(link.stored);
        b.writeVarLong(link.capacity);
        QuantumHostCodec.writeRemote(b, link.remote);
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, QuantumPayload> CODEC = new StreamCodec<>() {
        @Override public QuantumPayload decode(RegistryFriendlyByteBuf b) {
            int id = b.readVarInt();
            BlockPos pos = b.readBlockPos();
            boolean controller = b.readBoolean(), manager = b.readBoolean();
            String name = b.readUtf(CustomNames.MAX_LENGTH);
            var security = b.readEnum(SecurityMode.class);
            var redstone = b.readEnum(RedstoneMode.class);
            boolean paused = b.readBoolean(), online = b.readBoolean(), bound = b.readBoolean();
            var network = b.readBoolean() ? readNetwork(b) : null;
            int mask = b.readVarInt();
            var mode = b.readEnum(Mode.class);
            int limit = b.readVarInt(), priority = b.readVarInt(), connections = b.readVarInt();
            long input = b.readVarLong(), output = b.readVarLong(), charging = b.readVarLong();
            long stored = b.readVarLong(), capacity = b.readVarLong();
            var icon = Identifier.parse(b.readUtf(ICON_LENGTH));
            long energy = b.readVarLong(), maximum = b.readVarLong();
            List<Link> links = new ArrayList<>();
            for (int i = count(b, MAX_LINKS); i > 0; --i) {
                links.add(readLink(b));
            }
            return new QuantumPayload(id, pos, controller, manager, name, security, redstone, paused, online, bound,
                    network, mask, mode, limit, priority, connections, input, output, charging,
                    stored, capacity, icon, energy, maximum, links, QuantumHostCodec.read(b));
        }

        @Override public void encode(RegistryFriendlyByteBuf b, QuantumPayload p) {
            b.writeVarInt(p.containerId);
            b.writeBlockPos(p.position);
            b.writeBoolean(p.controller);
            b.writeBoolean(p.manager);
            b.writeUtf(p.customName, CustomNames.MAX_LENGTH);
            b.writeEnum(p.security);
            b.writeEnum(p.redstone);
            b.writeBoolean(p.paused);
            b.writeBoolean(p.online);
            b.writeBoolean(p.bound);
            b.writeBoolean(p.network != null);
            if (p.network != null) writeNetwork(b, p.network);
            b.writeVarInt(p.chargingMask);
            b.writeEnum(p.mode);
            b.writeVarInt(p.limit);
            b.writeVarInt(p.priority);
            b.writeVarInt(p.connections);
            b.writeVarLong(p.input);
            b.writeVarLong(p.output);
            b.writeVarLong(p.charging);
            b.writeVarLong(p.stored);
            b.writeVarLong(p.capacity);
            writeIcon(b, p.chargingItem);
            b.writeVarLong(p.itemEnergy);
            b.writeVarLong(p.itemCapacity);
            b.writeVarInt(p.links.size());
            for (Link link : p.links) writeLink(b, link);
            QuantumHostCodec.write(b, p.host);
        }
    };

    /** Network choices do not have to be sent again when only a transfer rate changes. */
    public record Options(int containerId, BlockPos position, List<Network> networks, int offset, int total) implements CustomPacketPayload {
        public static final Type<Options> TYPE = new Type<>(id("quantum_networks"));
        @Override public Type<Options> type() { return TYPE; }
        public Options(int containerId, BlockPos position, List<Network> networks) {
            this(containerId, position, networks, 0, networks.size());
        }
        public Options {
            if (containerId < 0 || total < 0 || offset < 0 || offset % MAX_NETWORKS != 0
                    || offset > Math.max(0, total - 1) || networks.size() != Math.min(MAX_NETWORKS, total - offset)) {
                throw new IllegalArgumentException("Invalid network list");
            }
            networks = List.copyOf(networks);
        }
        public static final StreamCodec<RegistryFriendlyByteBuf, Options> CODEC = new StreamCodec<>() {
            @Override public Options decode(RegistryFriendlyByteBuf b) {
                int id = b.readVarInt();
                BlockPos pos = b.readBlockPos();
                List<Network> networks = new ArrayList<>();
                for (int i = count(b, MAX_NETWORKS); i > 0; --i) networks.add(readNetwork(b));
                return new Options(id, pos, networks, b.readVarInt(), b.readVarInt());
            }
            @Override public void encode(RegistryFriendlyByteBuf b, Options p) {
                b.writeVarInt(p.containerId);
                b.writeBlockPos(p.position);
                b.writeVarInt(p.networks.size());
                p.networks.forEach(n -> writeNetwork(b, n));
                b.writeVarInt(p.offset);
                b.writeVarInt(p.total);
            }
        };
    }

    public enum Operation { RENAME, SECURITY, REDSTONE, CONFIGURE, CHARGING, BROWSE, SELECT, MODE, LIMIT, PRIORITY,
        VIEW, CREATE, REMOVE, CHARGE_NETWORK, HISTORY, WINDOW, NETWORK_WINDOW }

    /** Steps are relative to authoritative state. Network selection is by stable ID, never by list position. */
    public record Action(int containerId, BlockPos position, Operation operation, int value, int option,
                         String name, @Nullable UUID network) implements CustomPacketPayload {
        public static final Type<Action> TYPE = new Type<>(id("quantum_action"));
        @Override public Type<Action> type() { return TYPE; }

        public Action {
            name = Link.label(name);
            boolean valid = switch (operation) {
                case RENAME, SELECT -> value == 0;
                case SECURITY, REDSTONE -> value == 1 || value == -1;
                case CREATE, CONFIGURE -> QuantumColor.valid(value) && option >= 0 && option < SecurityMode.values().length
                        && !name.isBlank();
                case CHARGING -> value >= 0 && value < QuantumChargingSlots.COUNT;
                case VIEW, REMOVE, CHARGE_NETWORK -> value == 0;
                case NETWORK_WINDOW -> value >= 0 && (value % MAX_NETWORKS == 0 || value % NETWORK_PAGE == 0);
                case WINDOW -> value >= 0 && value % MAX_LINKS == 0;
                case BROWSE, HISTORY -> value == 0 || value == 1;
                case MODE -> value >= 0 && value < Mode.values().length;
                case LIMIT -> value >= 0;
                case PRIORITY -> value == 1 || value == -1 || value == 10 || value == -10;
            };
            boolean scoped = switch (operation) {
                case VIEW, CONFIGURE, REMOVE, CHARGE_NETWORK, WINDOW -> true;
                default -> false;
            };
            boolean configure = operation == Operation.CONFIGURE || operation == Operation.CREATE;
            if (containerId < 0 || !valid || (operation != Operation.SELECT && scoped != (network != null))
                    || (option != 0 && !configure)
                    || (!name.isEmpty() && operation != Operation.RENAME && !configure)) {
                throw new IllegalArgumentException("Invalid quantum action");
            }
        }

        public static final StreamCodec<RegistryFriendlyByteBuf, Action> CODEC = new StreamCodec<>() {
            @Override public Action decode(RegistryFriendlyByteBuf b) {
                return new Action(b.readVarInt(), b.readBlockPos(), b.readEnum(Operation.class), b.readVarInt(),
                        b.readVarInt(), b.readUtf(CustomNames.MAX_LENGTH), b.readBoolean() ? b.readUUID() : null);
            }
            @Override public void encode(RegistryFriendlyByteBuf b, Action p) {
                b.writeVarInt(p.containerId);
                b.writeBlockPos(p.position);
                b.writeEnum(p.operation);
                b.writeVarInt(p.value);
                b.writeVarInt(p.option);
                b.writeUtf(p.name, CustomNames.MAX_LENGTH);
                b.writeBoolean(p.network != null);
                if (p.network != null) b.writeUUID(p.network);
            }
        };
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("5").playToClient(TYPE, CODEC, (state, context) -> {
            if (context.player().containerMenu instanceof QuantumMenu menu) menu.accept(state);
        });
        event.registrar("3").playToClient(Options.TYPE, Options.CODEC, (options, context) -> {
            if (context.player().containerMenu instanceof QuantumMenu menu) menu.accept(options);
        });
        event.registrar("4").playToServer(Action.TYPE, Action.CODEC, (action, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof QuantumMenu menu) {
                menu.apply(player, action);
            }
        });
        event.registrar("1").playToClient(QuantumFeedback.TYPE, QuantumFeedback.CODEC, (feedback, context) -> {
            if (context.player().containerMenu instanceof QuantumMenu menu) menu.accept(feedback);
        });
        event.registrar("1").playToClient(QuantumDevices.Page.TYPE, QuantumDevices.Page.CODEC, (page, context) -> {
            if (context.player().containerMenu instanceof QuantumMenu menu) menu.accept(page);
        });
        event.registrar("1").playToServer(QuantumDevices.TYPE, QuantumDevices.CODEC, (query, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof QuantumMenu menu) {
                menu.apply(player, query);
            }
        });
        event.registrar("1").playToServer(QuantumBatch.TYPE, QuantumBatch.CODEC, (batch, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof QuantumMenu menu) {
                menu.apply(player, batch);
            }
        });
        event.registrar("1").playToServer(QuantumEdit.TYPE, QuantumEdit.CODEC, (edit, context) -> {
            if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof QuantumMenu menu) {
                menu.apply(player, edit);
            }
        });
    }
}
