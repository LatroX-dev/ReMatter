package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Independent world networks, console access, charging, migration and item ownership. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumMultiNetworkGameTests {
    private static final BlockPos HUB = new BlockPos(4, 3, 3);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("quantum_multi_simultaneous_flows", QuantumMultiNetworkGameTests::routing),
            Map.entry("quantum_multi_network_history", QuantumMultiNetworkGameTests::history),
            Map.entry("quantum_multi_roles_and_retirement", QuantumMultiNetworkGameTests::roles),
            Map.entry("quantum_multi_console_access_and_rollback", QuantumMultiNetworkGameTests::consoles),
            Map.entry("quantum_multi_external_ports", QuantumMultiNetworkGameTests::external),
            Map.entry("quantum_multi_single_charging_source", QuantumMultiNetworkGameTests::charging),
            Map.entry("quantum_multi_assignment_reload", QuantumMultiNetworkGameTests::reload),
            Map.entry("quantum_multi_ambiguous_network_id", QuantumMultiNetworkGameTests::duplicates),
            Map.entry("quantum_multi_preserve_invalid_data", QuantumMultiNetworkGameTests::invalid),
            Map.entry("quantum_multi_item_ownership", QuantumMultiNetworkGameTests::move),
            Map.entry("quantum_multi_remote_edits_expire", QuantumMultiNetworkGameTests::revisions));

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_multi_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static QuantumControllerBlockEntity controller(GameTestHelper h, Player owner) {
        h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
        var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
        h.assertTrue(hub.interact(owner), "Claim failed");
        var first = hub.createNetwork(owner, "Primary", 0, SecurityMode.PRIVATE);
        h.assertTrue(first != null && first == selected(hub) && first.online(), "Could not create the first network");
        return hub;
    }

    private static QuantumNetwork selected(QuantumControllerBlockEntity hub) {
        return Objects.requireNonNull(hub.network(hub.networkId()));
    }

    private static QuantumNetwork extra(QuantumControllerBlockEntity hub, Player owner) {
        return Objects.requireNonNull(hub.createNetwork(owner, "Test", 4, SecurityMode.PRIVATE));
    }

    private static QuantumConnectorBlockEntity link(GameTestHelper h, Player owner, BlockPos pos, QuantumNetwork net) {
        h.setBlock(pos, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState().setValue(QuantumConnectorBlock.FACING, Direction.UP));
        var link = h.getBlockEntity(pos, QuantumConnectorBlockEntity.class);
        h.assertTrue(link.interact(owner) && link.selectNetwork(owner, net.id()) && link.network() == net, "Binding failed");
        return link;
    }

    private static EnergyCubeBlockEntity cube(GameTestHelper h, Player owner, BlockPos pos) {
        h.setBlock(pos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
        var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
        cube.placedBy(owner);
        return cube;
    }

    private static EnergyCubeBlockEntity output(GameTestHelper h, Player owner, QuantumNetwork net, int x, int limit) {
        var pos = new BlockPos(x, 2, 6);
        var cube = cube(h, owner, pos);
        var connector = link(h, owner, pos.above(), net);
        connector.setMode(Mode.OUTPUT);
        connector.setLimit(limit);
        return cube;
    }

    private static void routing(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            var firstSink = output(h, owner, selected(hub), 2, 73);
            var secondSink = output(h, owner, second, 6, 290);
            selected(hub).buffer.set(10);
            second.buffer.set(800);
            var first = selected(hub);
            first.router.tick(h.getLevel());
            second.router.tick(h.getLevel());
            h.assertTrue(first.router.output == 10 && second.router.output == 290, "Rates belong to different networks");
            first.router.tick(h.getLevel());
            second.router.tick(h.getLevel());
            h.assertTrue(firstSink.energy() == 10 && secondSink.energy() == 290, "Repeated tick leaked power or bypassed quota");
            h.assertTrue(first.buffer.getAmountAsLong() == 0 && second.buffer.getAmountAsLong() == 510,
                    "Controller mixed network buffers");
            // Transfers run after world ticks. The first interval already spent the connector limit.
            h.runAfterDelay(3, () -> {
                h.assertTrue(firstSink.energy() == 10 && secondSink.energy() == 800
                        && first.buffer.getAmountAsLong() + second.buffer.getAmountAsLong() == 0,
                        "Expected isolated balances, received " + firstSink.energy() + " and " + secondSink.energy());
                h.succeed();
            });
        }
    }

    private static void history(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            output(h, owner, selected(hub), 2, 3);
            output(h, owner, second, 6, 7);
            selected(hub).buffer.set(800);
            second.buffer.set(800);
            h.runAfterDelay(21, () -> {
                h.assertTrue(selected(hub).statistics.history().getFirst().output() == 60
                        && second.statistics.history().getFirst().output() == 140, "History combined sibling networks");
                hub.setRedstoneMode(RedstoneMode.HIGH);
                h.runAfterDelay(21, () -> {
                    h.assertTrue(selected(hub).statistics.history().getLast().output() == 60
                            && second.statistics.history().getLast().output() == 140, "Console redstone paused network routing");
                    var link = h.getBlockEntity(new BlockPos(2, 3, 6), QuantumConnectorBlockEntity.class);
                    link.setRedstoneMode(RedstoneMode.HIGH);
                    h.runAfterDelay(41, () -> {
                        h.assertTrue(selected(hub).statistics.history().getLast().output() == 0
                                && second.statistics.history().getLast().output() == 140, "Inactive connector affected another network");
                        h.succeed();
                    });
                });
            });
        }
    }

    private static void roles(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var stranger = other.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            var id = second.id();
            var first = selected(hub);
            h.assertTrue(!second.permits(stranger.getUUID()) && !first.canManage(stranger), "Private network guard");
            h.assertTrue(hub.createNetwork(stranger, "Other", 2, SecurityMode.PUBLIC) == null
                    && !hub.configureNetwork(stranger, id, "Other", 3, SecurityMode.PUBLIC)
                    && !hub.assignCharging(stranger, id)
                    && !hub.removeNetwork(stranger, id), "Visitor altered a network");
            h.assertTrue(hub.configureNetwork(owner, id, "Public", 5, SecurityMode.PUBLIC), "Cannot edit sibling");
            var guest = link(h, stranger, HUB.east(3), second);
            h.assertTrue(guest.networkColor() == 5 && !selected(hub).permits(stranger.getUUID()), "Sibling policy leaked");
            hub.configureNetwork(owner, id, "Private", 2, SecurityMode.PRIVATE);
            h.assertTrue(guest.network() == null && guest.networkColor() == -1 && !hub.removeNetwork(owner, id),
                    "Denied live binding lost protection or retained color");
            guest.selectNetwork(stranger, null);
            hub.setChargingMask(1);
            h.assertTrue(hub.assignCharging(owner, id) && !hub.removeNetwork(owner, id), "Deleted an active charging source");
            hub.assignCharging(owner, first.id());
            second.buffer.set(1);
            h.assertTrue(!hub.removeNetwork(owner, id), "Deleted stored energy");
            second.buffer.set(0);
            h.assertTrue(hub.removeNetwork(owner, id) && hub.network(id) == null && !second.online(), "Empty network not removed");
            for (int i = 1; i < 32; i++) {
                h.assertTrue(hub.createNetwork(owner, "Line " + i, 0, SecurityMode.PRIVATE) != null, "Missing network " + i);
            }
            var registry = QuantumNetworks.get(h.getLevel());
            h.assertTrue(hub.createNetwork(owner, "Overflow", 0, SecurityMode.PRIVATE) == null
                    && registry.networks().stream().filter(n -> n.canManage(owner)).map(QuantumNetwork::id).distinct().count() == 32
                    && registry.canCreate(stranger.getUUID()), "The 32-network limit must apply separately per owner");
            h.succeed();
        }
    }

    private static void consoles(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var first = selected(hub);
            var second = extra(hub, owner);
            var pos = HUB.west(2);
            h.setBlock(pos, ModContent.QUANTUM_CONTROLLER.get());
            var console = h.getBlockEntity(pos, QuantumControllerBlockEntity.class);
            h.assertTrue(console.interact(owner) && console.networkId() == null && console.network(first.id()) == first
                    && console.network(second.id()) == second, "New console could not see both existing networks");
            h.assertTrue(console.assignCharging(owner, second.id()) && hub.chargingNetwork().equals(first.id()),
                    "Changing the charging source changed another console");
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(!console.assignCharging(owner, first.id()) && !console.removeNetwork(owner, first.id())
                        && !console.configureNetwork(owner, second.id(), "Changed", 1, SecurityMode.PUBLIC)
                        && console.createNetwork(owner, "Busy", 0, SecurityMode.PUBLIC) == null,
                        "Console changed network configuration in an open transaction");
            }
            h.assertTrue(console.chargingNetwork().equals(second.id()) && second.networkAccess() == SecurityMode.PRIVATE,
                    "Simulation changed the selected network or permissions");
            h.assertTrue(console.configureNetwork(owner, first.id(), "New name", 3, SecurityMode.PRIVATE)
                    && selected(hub).networkName().equals("New name"), "Editing through a second console did not propagate");
            h.assertTrue(console.removeNetwork(owner, second.id()) && console.chargingNetwork() == null
                    && hub.network(second.id()) == null && selected(hub) == first, "Retiring a network changed another one");
            h.assertTrue(hub.removeNetwork(owner, first.id()) && hub.chargingNetwork() == null
                    && !first.online(), "The last unused network could not be retired");
            h.succeed();
        }
    }

    private static void external(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            var target = HUB.east(3);
            h.setBlock(target, Blocks.FURNACE);
            var input = link(h, owner, target.above(), second);
            input.setMode(Mode.INPUT);
            input.setLimit(96);
            var energy = Capabilities.Energy.BLOCK;
            var old = Objects.requireNonNull(h.getLevel().getCapability(energy, input.getBlockPos(), Direction.DOWN));
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(old.insert(67, tx) == 67, "No passive push to secondary");
                tx.commit();
            }
            h.assertTrue(input.rate(second.registry.time()) == 67, "Secondary transfer not shown");
            h.assertTrue(input.selectNetwork(owner, hub.networkId()), "Cannot move back to primary");
            h.assertTrue(input.rate(second.registry.time()) == 0 && input.allowance(second.registry.time(), true) == 29,
                    "Old network rate leaked or rebinding reset the physical limit");
            var current = Objects.requireNonNull(h.getLevel().getCapability(energy, input.getBlockPos(), Direction.DOWN));
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(old.insert(1, tx) == 0 && current.insert(30, tx) == 29, "Rebound adapter exposed a stale handler");
                tx.commit();
            }
            h.assertTrue(input.rate(second.registry.time()) == 29 && second.buffer.getAmountAsLong() == 67
                    && selected(hub).buffer.getAmountAsLong() == 29, "Rebound passive FE mixed");
            h.succeed();
        }
    }

    private static void charging(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            var first = selected(hub);
            first.buffer.set(601);
            second.buffer.set(17);
            owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
            h.assertTrue(hub.assignCharging(owner, second.id()) && hub.chargingMask() == 0, "Source selection enabled charging");
            hub.setChargingMask(1);
            hub.setRedstoneMode(RedstoneMode.HIGH);
            second.router.tick(h.getLevel(), owner);
            h.assertTrue(second.buffer.getAmountAsLong() == 17 && second.router.charging == 0, "Redstone did not pause charging");
            hub.setRedstoneMode(RedstoneMode.IGNORED);
            first.router.tick(h.getLevel(), owner);
            second.router.tick(h.getLevel(), owner);
            h.assertTrue(first.buffer.getAmountAsLong() == 601 && second.buffer.getAmountAsLong() == 0
                    && PortableEnergyCellItem.energy(owner.getMainHandItem()) == 17 && second.router.charging == 17
                    && first.router.charging == 0, "Charging drained more than the chosen network");
            hub.assignCharging(owner, first.id());
            second.buffer.set(73);
            second.router.tick(h.getLevel(), owner);
            first.router.tick(h.getLevel(), owner);
            h.assertTrue(second.buffer.getAmountAsLong() == 73 && PortableEnergyCellItem.energy(owner.getMainHandItem()) == 618,
                    "Switching charging source left the old one active");
            h.succeed();
        }
    }

    private static void restore(GameTestHelper h, QuantumDeviceBlockEntity device, CompoundTag saved) {
        device.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, h.getLevel().registryAccess(), saved));
    }

    /** A pre-migration save with two real balances and one obsolete physical side assignment. */
    private static CompoundTag legacy(Player player, UUID main, UUID second) {
        var old = new CompoundTag();
        old.putInt("schema", 2);
        old.putString("owner", player.getUUID().toString());
        old.store("network_id", UUIDUtil.CODEC, main);
        old.putString("network_name", "Original");
        old.putInt("energy", 91);
        var entry = new CompoundTag();
        entry.store("network_id", UUIDUtil.CODEC, second);
        entry.putInt("energy", 901);
        entry.putString("network_name", "Secondary");
        entry.putString("network_access", "private");
        entry.putInt("network_color", 4);
        var extras = new ListTag();
        extras.add(entry);
        old.put("extra_networks", extras);
        var faces = new CompoundTag();
        faces.store("left", UUIDUtil.CODEC, second);
        old.put("port_networks", faces);
        old.store("charging_network", UUIDUtil.CODEC, second);
        old.putInt("charging_slots", 7);
        return old;
    }

    private static void reload(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            var main = UUID.randomUUID();
            var second = UUID.randomUUID();
            restore(h, hub, legacy(owner, main, second));
            h.assertTrue(hub.online() && second.equals(hub.chargingNetwork()) && hub.chargingMask() == 7,
                    "Legacy controller lost its charging settings");
            var first = Objects.requireNonNull(hub.network(main));
            var other = Objects.requireNonNull(hub.network(second));
            h.assertTrue(first.buffer.getAmountAsLong() == 91 && first.canManage(owner)
                    && other.buffer.getAmountAsLong() == 901 && other.canManage(owner)
                    && other.networkName().equals("Secondary") && other.networkAccess() == SecurityMode.PRIVATE
                    && other.networkColor() == 4, "Network migration changed ownership, settings or FE");
            var wire = link(h, owner, HUB.east(3), other);
            var saved = hub.saveWithoutMetadata(h.getLevel().registryAccess());
            h.assertTrue(saved.getIntOr("schema", -1) == 3 && !saved.contains("energy") && !saved.contains("extra_networks")
                    && !saved.contains("port_networks") && !saved.contains("charging_network"),
                    "A console still carried world data or physical side bindings");
            other.buffer.set(17);
            restore(h, hub, saved);
            h.assertTrue(selected(hub) == other && other.buffer.getAmountAsLong() == 17 && wire.network() == other
                    && wire.networkColor() == 4 && first.online(), "Reload changed network identity, balance or binding");
            h.assertTrue(saved.equals(hub.saveWithoutMetadata(h.getLevel().registryAccess())), "Second save changed restored data");
            h.succeed();
        }
    }

    private static void duplicates(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var main = UUID.randomUUID();
            var second = UUID.randomUUID();
            var original = legacy(owner, main, second);
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            restore(h, hub, original);
            var net = selected(hub);
            var wire = link(h, owner, HUB.east(3), net);
            net.buffer.set(13);
            h.setBlock(HUB.west(), ModContent.QUANTUM_CONTROLLER.get());
            var clone = h.getBlockEntity(HUB.west(), QuantumControllerBlockEntity.class);
            restore(h, clone, original);
            h.assertTrue(selected(clone) == net && net.buffer.getAmountAsLong() == 13 && wire.network() == net
                    && wire.networkColor() == 4, "Reimporting a duplicate save restored spent FE or disconnected the dock");
            h.setBlock(HUB.east(3), Blocks.AIR);
            hub.setChargingMask(0);
            clone.setChargingMask(0);
            net.buffer.set(0);
            h.assertTrue(hub.removeNetwork(owner, second), "Retire migrated network");
            restore(h, clone, original);
            h.assertTrue(clone.network(second) == null && !net.online() && hub.network(main).buffer.getAmountAsLong() == 91,
                    "An old save recreated a deleted network or credited a sibling twice");
            h.succeed();
        }
    }

    private static void invalid(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var existing = selected(hub);
            existing.buffer.set(501);
            var registry = h.getLevel().registryAccess();
            var saved = hub.saveWithoutMetadata(registry);
            for (int failure = 0; failure < 7; failure++) {
                var main = UUID.randomUUID();
                var second = UUID.randomUUID();
                var broken = legacy(owner, main, second);
                var entry = broken.getListOrEmpty("extra_networks").getCompoundOrEmpty(0);
                switch (failure) {
                    case 0 -> entry.putInt("energy", -1);
                    case 1 -> entry.store("network_id", UUIDUtil.CODEC, main);
                    case 2 -> broken.getCompoundOrEmpty("port_networks").store("left", UUIDUtil.CODEC, UUID.randomUUID());
                    case 3 -> broken.store("charging_network", UUIDUtil.CODEC, UUID.randomUUID());
                    case 4 -> broken.putInt("schema", 1);
                    case 5 -> entry.putLong("energy", 4_294_967_297L);
                    case 6 -> broken.putInt("schema", 3);
                }
                restore(h, hub, broken);
                var preserved = hub.saveWithoutMetadata(registry);
                h.assertTrue(hub.locked() && !hub.online() && hub.network(main) == null && hub.network(second) == null
                        && existing.online(), "Malformed save was partially imported " + failure);
                h.assertTrue(broken.keySet().stream().allMatch(key -> Objects.equals(broken.get(key), preserved.get(key))),
                        "A field of the unsupported network changed on disk " + failure + " " + preserved);
                restore(h, hub, saved);
                h.assertTrue(hub.online() && selected(hub) == existing && existing.buffer.getAmountAsLong() == 501,
                        "Valid restore failed after malformed data");
            }
            h.succeed();
        }
    }

    private static void move(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel()); var other = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var first = selected(hub);
            var second = extra(hub, owner);
            var wire = link(h, owner, HUB.east(3), second);
            hub.configureNetwork(owner, second.id(), "Former owner", 6, SecurityMode.PUBLIC);
            first.buffer.set(77);
            second.buffer.set(1_999_999);
            hub.assignCharging(owner, second.id());
            hub.setChargingMask(7);
            var moved = QuantumEnergyGameTests.placeHub(h, HUB, owner, QuantumEnergyGameTests.collect(h, HUB, hub));
            h.assertTrue(moved.online() && selected(moved) == second && moved.network(first.id()) == first
                    && wire.network() == second && moved.chargingMask() == 7, "Moving lost secondary bindings");
            var transferred = QuantumEnergyGameTests.placeHub(h, HUB, other.player(), QuantumEnergyGameTests.collect(h, HUB, moved));
            h.assertTrue(transferred.networkId() == null && transferred.chargingMask() == 0 && wire.network() == second
                    && second.networkName().equals("Former owner") && first.buffer.getAmountAsLong() == 77
                    && second.buffer.getAmountAsLong() == 1_999_999 && !transferred.assignCharging(other.player(), first.id())
                    && !transferred.configureNetwork(other.player(), second.id(), "Takeover", 2, SecurityMode.PUBLIC),
                    "Transferring the console moved FE, granted ownership or disconnected a live network");
            h.succeed();
        }
    }

    private static void revisions(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var hub = controller(h, owner);
            var second = extra(hub, owner);
            var wire = link(h, owner, HUB.east(3), second);
            var keys = new java.util.HashSet<UUID>();
            keys.add(wire.remoteKey());
            wire.setMode(Mode.INPUT);
            keys.add(wire.remoteKey());
            wire.setPriority(1);
            keys.add(wire.remoteKey());
            wire.setLimit(91);
            keys.add(wire.remoteKey());
            wire.setCustomName("Changed");
            keys.add(wire.remoteKey());
            wire.setSecurityMode(SecurityMode.PRIVATE);
            keys.add(wire.remoteKey());
            wire.setRedstoneMode(RedstoneMode.HIGH);
            keys.add(wire.remoteKey());
            wire.selectNetwork(owner, hub.networkId());
            keys.add(wire.remoteKey());
            restore(h, wire, wire.saveWithoutMetadata(h.getLevel().registryAccess()));
            keys.add(wire.remoteKey());
            h.assertTrue(keys.size() == 9, "A connector edit remained valid after a conflicting change");
            h.succeed();
        }
    }
}
