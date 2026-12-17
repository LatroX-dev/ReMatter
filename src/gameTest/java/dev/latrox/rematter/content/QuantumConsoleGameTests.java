package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.energy.QuantumMenu;
import dev.latrox.rematter.network.QuantumEdit;
import dev.latrox.rematter.network.QuantumPayload;
import dev.latrox.rematter.network.QuantumPayload.Action;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Exercise the real slotless server menu, including what each connected player is actually sent. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumConsoleGameTests {
    private static final BlockPos HUB = new BlockPos(4, 2, 2);
    private static final BlockPos DOCK = new BlockPos(2, 3, 4);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("quantum_connector_create_and_manage", QuantumConsoleGameTests::connectorCreate),
            Map.entry("quantum_network_directory_overflow", QuantumConsoleGameTests::directory),
            Map.entry("quantum_paused_committed_interval", QuantumConsoleGameTests::pause),
            Map.entry("quantum_per_viewer_navigation", QuantumConsoleGameTests::navigation),
            Map.entry("quantum_charging_follows_view", QuantumConsoleGameTests::chargingSelection),
            Map.entry("quantum_remote_editor_live_revision", QuantumConsoleGameTests::editor),
            Map.entry("quantum_remote_dual_ownership", QuantumConsoleGameTests::ownership),
            Map.entry("quantum_remote_other_dimension", QuantumConsoleGameTests::dimension),
            Map.entry("quantum_remote_page_boundaries", QuantumConsoleGameTests::pages),
            Map.entry("quantum_history_per_viewer_and_network", QuantumConsoleGameTests::history),
            Map.entry("quantum_network_lifecycle_from_menu", QuantumConsoleGameTests::lifecycle),
            Map.entry("quantum_reopen_per_player_and_console", QuantumConsoleGameTests::reopen),
            Map.entry("quantum_reopen_recheck_access", QuantumConsoleGameTests::reopenFallback));

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_console_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    static QuantumControllerBlockEntity controller(GameTestHelper h, ServerPlayer player) {
        h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
        var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
        h.assertTrue(hub.interact(player), "Could not claim console");
        h.assertTrue(hub.networkId() == null && hub.chargingMask() == 0, "Placing a console selected a network");
        hub.setSecurityMode(player, SecurityMode.PUBLIC);
        var net = hub.createNetwork(player, "Aurora", 1, SecurityMode.PRIVATE);
        h.assertTrue(net != null && net.id().equals(hub.networkId()), "No charging source after creating first network");
        return hub;
    }

    static QuantumControllerBlockEntity shared(GameTestHelper h, ServerPlayer player) {
        var hub = controller(h, player);
        h.assertTrue(hub.configureNetwork(player, hub.networkId(), "Aurora", 1, SecurityMode.PUBLIC), "Cannot share fixture");
        return hub;
    }

    static QuantumConnectorBlockEntity dock(GameTestHelper h, ServerPlayer player, BlockPos pos, UUID id) {
        h.setBlock(pos, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState().setValue(QuantumConnectorBlock.FACING, Direction.UP));
        var link = h.getBlockEntity(pos, QuantumConnectorBlockEntity.class);
        h.assertTrue(link.interact(player) && link.selectNetwork(player, id), "Cannot bind test connector");
        return link;
    }

    record View(ServerPlayer player, QuantumMenu menu) {
        QuantumPayload state() { return Objects.requireNonNull(menu.state()); }

        void send(Operation operation, int value, UUID id) {
            send(new Action(menu.containerId, menu.position(), operation, value, 0, "", id));
        }

        void send(Action a) { menu.apply(player, a); menu.broadcastChanges(); }

        void view(UUID id) {
            var list = QuantumTelemetry.networks(player);
            for (int i = 0; i < list.size(); i++) {
                if (!list.get(i).id().equals(id)) continue;
                int page = i - i % QuantumPayload.NETWORK_PAGE;
                if (state().host().networkOffset() != page) send(Operation.NETWORK_WINDOW, page, null);
                send(Operation.VIEW, 0, id);
                return;
            }
            throw new AssertionError("Fixture network unavailable");
        }

        QuantumEdit edit(UUID key, UUID destination) {
            return new QuantumEdit(menu.containerId, menu.position(), state().network().id(), key, destination,
                    Mode.INPUT, 4321, -64, "South grid", RedstoneMode.LOW);
        }

        void apply(QuantumEdit edit) { menu.apply(player, edit); menu.broadcastChanges(); }
    }

    static View open(GameTestHelper h, MenuPacketCapture connection, QuantumControllerBlockEntity hub) {
        return open(h, connection, hub, true);
    }

    private static View open(GameTestHelper h, MenuPacketCapture connection, QuantumControllerBlockEntity hub,
                             boolean selectSource) {
        var player = connection.player();
        player.setPos(hub.getBlockPos().getCenter());
        var menu = new QuantumMenu(41, player.getInventory(), hub);
        player.containerMenu = menu;
        menu.broadcastChanges();
        h.assertTrue(!connection.ofType(QuantumPayload.class).isEmpty()
                && connection.ofType(QuantumPayload.class).getLast().equals(menu.state()), "No initial viewer payload");
        var view = new View(player, menu);
        if (selectSource && hub.networkId() != null && hub.network(hub.networkId()).permits(player.getUUID())
                && !hub.networkId().equals(view.state().network().id())) view.view(hub.networkId());
        return view;
    }

    private static View openConnector(ServerPlayer owner, QuantumConnectorBlockEntity link) {
        owner.setPos(link.getBlockPos().getCenter());
        var menu = new QuantumMenu(41, owner.getInventory(), link);
        owner.containerMenu = menu;
        menu.broadcastChanges();
        var view = new View(owner, menu);
        view.send(Operation.BROWSE, 1, null);
        return view;
    }

    private static void connectorCreate(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            h.setBlock(DOCK, ModContent.QUANTUM_CONNECTOR.get());
            var link = h.getBlockEntity(DOCK, QuantumConnectorBlockEntity.class);
            h.assertTrue(link.interact(owner), "Cannot claim connector");
            var connection = openConnector(owner, link);
            int custom = QuantumColor.encode(0x41b2ea);
            connection.send(new Action(41, link.getBlockPos(), Operation.CREATE, custom,
                    SecurityMode.PUBLIC.ordinal(), "Direct", null));
            var id = link.networkId();
            h.assertTrue(id != null && id.equals(connection.state().network().id()) && link.networkColor() == custom
                    && connection.state().network().color() == custom, "Connector did not join the new RGB network");
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            h.assertTrue(hub.interact(b.player()) && hub.networkId() == null, "Controller auto-created a network");
            var guest = open(h, b, hub);
            guest.view(id);
            h.assertTrue(guest.state().manager() && !guest.state().host().canConfigure()
                    && guest.state().links().stream().noneMatch(r -> r.remote() != null),
                    "A second console granted edit rights on a public network");
            guest.send(new Action(41, hub.getBlockPos(), Operation.CONFIGURE, 1, SecurityMode.PRIVATE.ordinal(), "Other", id));
            h.assertTrue(link.networkColor() == custom && link.network().networkAccess() == SecurityMode.PUBLIC,
                    "Local console ownership overwrote a public network");
            h.setBlock(HUB, Blocks.AIR);
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            h.assertTrue(hub.interact(owner), "Cannot claim second console");
            var view = open(h, a, hub);
            h.assertTrue(view.state().host().canConfigure() && id.equals(view.state().network().id())
                    && view.state().host().charging() == null && hub.chargingMask() == 0,
                    "Owner's network unavailable on a fresh console");
            view.send(new Action(41, hub.getBlockPos(), Operation.CONFIGURE, 2, SecurityMode.PRIVATE.ordinal(), "New", id));
            h.assertTrue(link.networkColor() == 2 && link.network().networkName().equals("New"),
                    "Connector did not follow its network's new color");
            h.setBlock(HUB, Blocks.AIR);
            h.assertTrue(link.online() && link.networkColor() == 2, "Network depended on its optional console");
            h.succeed();
        }
    }

    private static void directory(GameTestHelper h) {
        var registry = QuantumNetworks.get(h.getLevel());
        var shared = new ArrayList<QuantumNetwork>();
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var hub = controller(h, owner);
            var first = hub.networkId();
            var dock = dock(h, owner, DOCK, first);
            for (int i = 1; i < 32; ++i) {
                var net = hub.createNetwork(owner, "Test " + i, i % 8, SecurityMode.PRIVATE);
                h.assertTrue(net != null, "Could not create network " + (i + 1));
            }
            h.assertTrue(!hub.canCreateNetwork(owner) && hub.createNetwork(owner, "Overflow", 1, SecurityMode.PRIVATE) == null,
                    "Accepted more than 32 networks for one owner");
            // Shared networks expand the directory beyond the personal cap. Remove these fixtures after this test.
            for (int i = 0; i < 41; ++i) {
                shared.add(Objects.requireNonNull(registry.create(UUID.randomUUID(), "Shared " + i, i % 8, SecurityMode.PUBLIC)));
            }
            var console = open(h, a, hub);
            var list = QuantumTelemetry.networks(owner);
            var next = list.get(8).id();
            h.assertTrue(console.state().host().networkTotal() == list.size() && console.state().host().networks().size() == 8
                    && !console.state().host().canCreate(), "Console did not bound the first page");
            console.send(Operation.VIEW, 0, next);
            h.assertTrue(first.equals(console.state().network().id()), "Console accepted an unoffered network");
            console.send(Operation.NETWORK_WINDOW, 8, null);
            h.assertTrue(console.state().host().networkOffset() == 8 && first.equals(console.state().host().chargingSource())
                    && first.equals(console.state().network().id()), "Paging moved the view or lost the charging source");
            var remote = console.edit(dock.remoteKey(), next);
            console.send(Operation.NETWORK_WINDOW, 0, null);
            console.apply(remote);
            h.assertTrue(next.equals(dock.networkId()), "Off-page destination was lost while editing");
            h.assertTrue(dock.selectNetwork(owner, first), "Could not restore first connection");
            console.send(Operation.CHARGE_NETWORK, 0, next);
            console.view(first);
            owner.closeContainer();
            var reopened = open(h, a, hub, false);
            h.assertTrue(next.equals(reopened.state().host().chargingSource()) && reopened.state().host().networkOffset() == 0,
                    "An off-page charging source was lost");
            reopened.send(Operation.VIEW, 0, next);
            h.assertTrue(next.equals(reopened.state().network().id()), "Could not jump directly to charging source");
            var view = openConnector(owner, dock);
            var menu = view.menu();
            h.assertTrue(menu.networkTotal() >= 73 && menu.networks().size() == 60 && !view.state().host().canCreate(),
                    "Connector directory truncated or player limit bypassed");
            int start = (list.size() - 1) / 60 * 60;
            var target = list.getLast().id();
            view.send(Operation.SELECT, 0, target);
            h.assertTrue(first.equals(dock.networkId()), "Accepted selection from an unseen page");
            view.send(Operation.NETWORK_WINDOW, start, null);
            h.assertTrue(menu.networkOffset() == start && menu.networks().getLast().id().equals(target),
                    "Last page of network list unreachable");
            view.send(Operation.SELECT, 0, target);
            h.assertTrue(target.equals(dock.networkId()), "Offered network beyond the old cap could not be selected");
            view.send(Operation.NETWORK_WINDOW, 0, null);
            h.assertTrue(menu.networkOffset() == 0, "Previous page did not return");
            view.send(Operation.SELECT, 0, null);
            h.succeed();
        } finally {
            shared.forEach(registry::remove);
        }
    }

    private static void pause(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var net = hub.network(hub.networkId());
            h.setBlock(DOCK.south(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
            var cube = h.getBlockEntity(DOCK.south(), EnergyCubeBlockEntity.class);
            cube.placedBy(a.player());
            h.setBlock(DOCK, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState()
                    .setValue(QuantumConnectorBlock.FACING, Direction.NORTH));
            var link = h.getBlockEntity(DOCK, QuantumConnectorBlockEntity.class);
            h.assertTrue(link.interact(a.player()) && link.selectNetwork(a.player(), net.id()), "Cannot bind source");
            link.setMode(Mode.INPUT);
            var input = Objects.requireNonNull(cube.sidedEnergy(Direction.UP));
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(input.insert(123, tx) == 123, "External input failed");
                tx.commit();
            }
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(input.insert(17, tx) == 17, "Speculative input failed");
            }
            hub.setRedstoneMode(RedstoneMode.HIGH);
            h.runAfterDelay(42, () -> {
                var history = net.statistics.history();
                h.assertTrue(history.size() == 2 && history.getFirst().input() == 123 && history.getLast().input() == 0
                        && net.buffer.getAmountAsLong() == 123 && cube.energy() == 0,
                        "Pausing a console blocked the network or lost committed power");
                h.succeed();
            });
        }
    }

    private static void chargingSelection(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var source = hub.chargingNetwork();
            var other = hub.createNetwork(a.player(), "Workshop", 2, SecurityMode.PUBLIC).id();
            var owner = open(h, a, hub);
            owner.send(Operation.CHARGING, 0, null);
            h.assertTrue(owner.menu().isControllerOwner() && owner.state().chargingMask() == 1, "Main hand was not enabled");
            owner.view(other);
            var choice = owner.state();
            h.assertTrue(other.equals(choice.network().id()) && source.equals(choice.host().chargingSource())
                    && choice.chargingMask() == 0 && hub.chargingMask() == 1, "Another network inherited the active groups");
            owner.send(Operation.CHARGING, 1, null);
            h.assertTrue(source.equals(hub.chargingNetwork()) && hub.chargingMask() == 1, "Browsing redirected charging");
            a.player().closeContainer();

            var reopened = open(h, a, hub, false);
            h.assertTrue(other.equals(reopened.state().network().id()) && source.equals(reopened.state().host().chargingSource())
                    && reopened.state().chargingMask() == 0, "Reopening changed the view or the charger");
            reopened.send(Operation.CHARGE_NETWORK, 0, other);
            h.assertTrue(other.equals(hub.chargingNetwork()) && other.equals(reopened.state().host().chargingSource())
                    && reopened.state().chargingMask() == 1, "Explicit switch lost the main hand group");
            var guest = open(h, b, hub);
            guest.view(source);
            guest.send(Operation.CHARGE_NETWORK, 0, source);
            guest.send(Operation.CHARGING, 0, null);
            h.assertTrue(!guest.menu().isControllerOwner() && guest.state().host().chargingSource() == null
                    && guest.state().chargingMask() == 0 && other.equals(hub.chargingNetwork()) && hub.chargingMask() == 1,
                    "Guest read or changed the owner's charging settings");
            reopened.view(source);
            reopened.send(Operation.CHARGE_NETWORK, 0, source);
            reopened.send(Operation.CHARGING, 0, null);
            h.assertTrue(source.equals(hub.chargingNetwork()) && hub.chargingMask() == 0, "Could not switch back and disable charging");
            h.succeed();
        }
    }

    private static void navigation(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var first = hub.network(hub.networkId());
            var second = hub.createNetwork(a.player(), "Aurora", 3, SecurityMode.PUBLIC);
            var hidden = hub.createNetwork(a.player(), "Private", 4, SecurityMode.PRIVATE);
            first.buffer.set(101);
            second.buffer.set(202);
            hidden.buffer.set(303);
            h.assertTrue(hub.assignCharging(a.player(), hidden.id()), "Could not choose private charging source");
            var owner = open(h, a, hub);
            var guest = open(h, b, hub);
            owner.view(first.id());
            guest.view(second.id());
            h.assertTrue(guest.state().host().networks().stream().noneMatch(n -> n.id().equals(hidden.id()))
                    && guest.state().host().chargingSource() == null && !guest.state().host().canConfigure(),
                    "Private assignment or network management exposed");
            h.assertTrue(guest.state().stored() == 202 && owner.state().stored() == 101, "Two viewers changed each other's selection");
            guest.send(Operation.VIEW, 0, hidden.id());
            guest.send(Operation.CHARGE_NETWORK, 0, second.id());
            h.assertTrue(guest.state().network().id().equals(second.id()) && hub.chargingNetwork().equals(hidden.id()),
                    "Read-only selection changed the charger");
            hub.configureNetwork(a.player(), second.id(), "Hidden", 5, SecurityMode.PRIVATE);
            guest.send(Operation.HISTORY, 1, null);
            h.assertTrue((guest.state().network() == null || !second.id().equals(guest.state().network().id()))
                    && guest.state().host().networks().stream().noneMatch(n -> n.id().equals(second.id())), "Revoked view survived");
            guest.view(first.id());
            h.assertTrue(guest.state().stored() == 101, "Public network became inaccessible");
            owner.view(second.id());
            h.assertTrue(owner.state().stored() == 202 && hub.chargingNetwork().equals(hidden.id()),
                    "Viewing a network moved the charger");
            hub.configureNetwork(a.player(), first.id(), "Aurora", 1, SecurityMode.PRIVATE);
            h.succeed();
        }
    }

    private static QuantumControllerBlockEntity otherConsole(GameTestHelper h, ServerPlayer player) {
        var pos = HUB.east(2);
        h.setBlock(pos, ModContent.QUANTUM_CONTROLLER.get());
        var other = h.getBlockEntity(pos, QuantumControllerBlockEntity.class);
        h.assertTrue(other.interact(player), "Could not claim second console");
        return other;
    }

    private static void reopen(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var other = otherConsole(h, a.player());
            var source = hub.chargingNetwork();
            var shared = hub.createNetwork(a.player(), "Guest choice", 2, SecurityMode.PUBLIC);
            for (int i = 0; i < 9; i++) hub.createNetwork(a.player(), "Private " + i, 3, SecurityMode.PRIVATE);

            // Never use the fixture's optional auto-selection when testing what the menu itself restores.
            var owner = open(h, a, hub, false);
            owner.send(Operation.NETWORK_WINDOW, QuantumPayload.NETWORK_PAGE, null);
            var chosen = owner.state().host().networks().getFirst().id();
            owner.send(Operation.VIEW, 0, chosen);
            h.assertTrue(chosen.equals(owner.state().network().id()) && !chosen.equals(source), "Wrong second-page fixture");
            a.player().closeContainer();

            var guest = open(h, b, hub, false);
            guest.view(shared.id());
            b.player().closeContainer();
            var second = open(h, a, other, false);
            var separate = second.state().host().networks().get(2).id();
            second.view(separate);
            a.player().closeContainer();

            var restored = open(h, a, hub, false).state();
            h.assertTrue(chosen.equals(restored.network().id()) && restored.host().networkOffset() == QuantumPayload.NETWORK_PAGE
                    && restored.host().networks().stream().anyMatch(n -> n.id().equals(chosen)),
                    "Reopening lost the owner's selected network or its directory page");
            h.assertTrue(source.equals(restored.host().chargingSource()) && source.equals(hub.chargingNetwork())
                    && restored.chargingMask() == 0, "Restoring the view changed charging");
            a.player().closeContainer();
            var visitor = open(h, b, hub, false).state();
            h.assertTrue(shared.id().equals(visitor.network().id()) && !visitor.host().canConfigure()
                    && visitor.host().charging() == null, "Guest view was replaced or granted owner access");
            b.player().closeContainer();
            var independent = open(h, a, other, false).state();
            h.assertTrue(separate.equals(independent.network().id()) && independent.host().charging() == null,
                    "The second console inherited another console's view or charging source");
            a.player().closeContainer();

            var registry = h.getLevel().registryAccess();
            var saved = hub.saveWithoutMetadata(registry);
            hub.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                    net.minecraft.util.ProblemReporter.DISCARDING, registry, saved));
            h.assertTrue(hub.configureNetwork(a.player(), chosen, "000 Moved", 3, SecurityMode.PRIVATE), "Rename failed");
            var resorted = open(h, a, hub, false).state();
            h.assertTrue(chosen.equals(resorted.network().id()) && resorted.host().networkOffset() == 0,
                    "Reload or rename lost the network or restored the obsolete page");
            a.player().closeContainer();
            hub.configureNetwork(a.player(), source, "Aurora", 1, SecurityMode.PRIVATE);
            hub.configureNetwork(a.player(), shared.id(), "Guest choice", 2, SecurityMode.PRIVATE);
            h.succeed();
        }
    }

    private static void reopenFallback(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var other = otherConsole(h, a.player());
            var source = hub.chargingNetwork();
            var temporary = hub.createNetwork(a.player(), "Temporary", 6, SecurityMode.PUBLIC).id();
            var guest = open(h, b, hub, false);
            guest.view(temporary);
            h.assertTrue(temporary.equals(guest.state().network().id()), "Guest never selected temporary network");
            b.player().closeContainer();
            var owner = open(h, a, hub, false);
            owner.view(temporary);
            h.assertTrue(temporary.equals(owner.state().network().id()), "Owner never selected temporary network");
            a.player().closeContainer();

            var editor = open(h, a, other, false);
            editor.view(temporary);
            editor.send(new Action(editor.menu().containerId, other.getBlockPos(), Operation.CONFIGURE, 6,
                    SecurityMode.PRIVATE.ordinal(), "Restricted", temporary));
            h.assertTrue(editor.state().network().access() == SecurityMode.PRIVATE, "Revocation failed");
            var revoked = open(h, b, hub, false).state();
            h.assertTrue(revoked.network() != null && !temporary.equals(revoked.network().id())
                    && revoked.host().networks().stream().noneMatch(n -> n.id().equals(temporary))
                    && revoked.host().networks().contains(revoked.network()) && !revoked.host().canConfigure(),
                    "A revoked network survived closing and reopening");
            b.player().closeContainer();

            editor.send(Operation.REMOVE, 0, temporary);
            h.assertTrue(hub.network(temporary) == null, "Deletion from the second controller failed");
            a.player().closeContainer();
            var deleted = open(h, a, hub, false).state();
            h.assertTrue(deleted.network() != null && !temporary.equals(deleted.network().id())
                    && deleted.host().networks().stream().noneMatch(n -> n.id().equals(temporary))
                    && deleted.host().networks().contains(deleted.network()) && source.equals(deleted.host().chargingSource()),
                    "Deleted network was restored or fallback changed the charging source");
            a.player().closeContainer();

            hub.configureNetwork(a.player(), source, "Aurora", 1, SecurityMode.PRIVATE);
            h.succeed();
        }
    }

    private static void editor(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var second = hub.createNetwork(a.player(), "Next", 2, SecurityMode.PRIVATE);
            var link = dock(h, a.player(), DOCK, hub.networkId());
            var owner = open(h, a, hub);
            var first = owner.edit(owner.state().links().getFirst().remote().key(), second.id());
            link.setLimit(44);
            owner.apply(first);
            h.assertTrue(link.limit() == 44 && link.networkId().equals(hub.networkId()), "Concurrent local edit overwritten");
            var correct = owner.edit(owner.state().links().getFirst().remote().key(), second.id());
            owner.apply(owner.edit(link.remoteKey(), UUID.randomUUID()));
            h.assertTrue(link.limit() == 44 && link.priority() == 0 && link.customName().isBlank(), "Partial invalid edit");
            owner.apply(correct);
            h.assertTrue(link.network() == second && link.mode() == Mode.INPUT && link.limit() == 4321
                    && link.priority() == -64 && link.redstoneMode() == RedstoneMode.LOW && link.customName().equals("South grid")
                    && link.networkColor() == 2 && owner.state().links().isEmpty(), "Remote connector edit incomplete");
            owner.send(Operation.VIEW, 0, second.id());
            var stale = owner.edit(link.remoteKey(), hub.networkId());
            h.setBlock(DOCK, Blocks.AIR);
            var fresh = dock(h, a.player(), DOCK, second.id());
            owner.apply(stale);
            h.assertTrue(fresh.mode() == Mode.BIDIRECTIONAL && fresh.network() == second && fresh.limit() == 0,
                    "An old row edited a replacement block");
            var far = owner.edit(fresh.remoteKey(), hub.networkId());
            a.player().setPos(hub.getBlockPos().above(30).getCenter());
            owner.apply(far);
            h.assertTrue(fresh.network() == second, "Out-of-reach console accepted an edit");
            h.succeed();
        }
    }

    private static void ownership(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var foreign = dock(h, b.player(), DOCK, hub.networkId());
            var own = dock(h, a.player(), DOCK.east(), hub.networkId());
            var owner = open(h, a, hub);
            var guest = open(h, b, hub);
            h.assertTrue(guest.state().links().stream().noneMatch(row -> row.remote() != null),
                    "Public viewer received an edit key");
            owner.apply(owner.edit(foreign.remoteKey(), hub.networkId()));
            guest.apply(guest.edit(own.remoteKey(), hub.networkId()));
            h.assertTrue(foreign.limit() == 0 && own.limit() == 0, "One-sided ownership allowed a remote edit");
            h.assertTrue(!QuantumRemoteAccess.apply(hub, a.player(), owner.edit(foreign.remoteKey(), hub.networkId())),
                    "Hub ownership bypassed connector ownership");
            hub.configureNetwork(a.player(), hub.networkId(), "Aurora", 1, SecurityMode.PRIVATE);
            h.succeed();
        }
    }

    private static void dimension(GameTestHelper h) {
        var nether = Objects.requireNonNull(h.getLevel().getServer().getLevel(Level.NETHER));
        var pos = new BlockPos(229, 169, 236);
        nether.getChunk(pos);
        h.assertTrue(nether.isEmptyBlock(pos), "Nether fixture is in use");
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var second = hub.createNetwork(a.player(), "Other", 6, SecurityMode.PRIVATE);
            nether.setBlock(pos, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState(), Block.UPDATE_ALL);
            var link = (QuantumConnectorBlockEntity) nether.getBlockEntity(pos);
            link.placedBy(a.player(), ItemStack.EMPTY);
            link.bind(hub.networkId());
            var view = open(h, a, hub);
            view.apply(view.edit(view.state().links().getFirst().remote().key(), second.id()));
            h.assertTrue(link.network() == second && link.limit() == 4321 && link.priority() == -64,
                    "Loaded cross-dimension edit failed");
            h.succeed();
        } finally {
            nether.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
    }

    private static void pages(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            QuantumConnectorBlockEntity last = null;
            for (int i = 0; i <= 30; i++) {
                last = dock(h, a.player(), new BlockPos(1 + i % 6, 4, 1 + i / 6), hub.networkId());
                last.setCustomName("Link " + i);
            }
            var owner = open(h, a, hub);
            h.assertTrue(owner.state().host().total() == 31 && owner.state().links().size() == 30, "Window not capped");
            var outOfPage = owner.edit(last.remoteKey(), hub.networkId());
            owner.apply(outOfPage);
            h.assertTrue(last.limit() == 0, "Off-page edit accepted");
            owner.send(Operation.WINDOW, 30, hub.networkId());
            h.assertTrue(owner.state().links().size() == 1 && owner.state().links().getFirst().connectorName().equals("Link 30"),
                    "Last page did not expose the remaining dock");
            owner.apply(outOfPage);
            h.assertTrue(last.limit() == 4321, "Visible last row was not editable");
            last.selectNetwork(a.player(), null);
            owner.send(Operation.HISTORY, 0, null);
            h.assertTrue(owner.state().host().offset() == 0 && owner.state().links().size() == 30, "Empty final page remained selected");
            h.succeed();
        }
    }

    private static void history(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var first = hub.network(hub.networkId());
            var second = hub.createNetwork(a.player(), "Other", 2, SecurityMode.PRIVATE);
            for (int i = 0; i < 20; i++) {
                first.statistics.record(123, 11, 6);
                second.statistics.record(42, 17, 0);
            }
            var owner = open(h, a, hub);
            var guest = open(h, b, hub);
            h.assertTrue(owner.state().host().history().isEmpty(), "History sent outside statistics");
            owner.send(Operation.HISTORY, 1, null);
            h.assertTrue(owner.state().host().history().equals(java.util.List.of(new QuantumPayload.Sample(2460, 220, 120))),
                    "Bad per-channel energy totals");
            owner.send(Operation.VIEW, 0, second.id());
            h.assertTrue(owner.state().host().history().equals(java.util.List.of(new QuantumPayload.Sample(840, 340, 0))),
                    "Previous network's history leaked");
            guest.send(Operation.HISTORY, 1, null);
            h.assertTrue(guest.state().host().history().size() == 1, "Public history not sent");
            hub.configureNetwork(a.player(), first.id(), "Hidden", 1, SecurityMode.PRIVATE);
            guest.send(Operation.HISTORY, 1, null);
            h.assertTrue((guest.state().network() == null || !guest.state().network().id().equals(first.id()))
                    && guest.state().host().history().stream().noneMatch(sample -> sample.input() == 2460),
                    "Revoked history remained visible");
            owner.send(Operation.HISTORY, 0, null);
            h.assertTrue(owner.state().host().history().isEmpty(), "History not unsubscribed");
            h.succeed();
        }
    }

    private static void lifecycle(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
            h.assertTrue(hub.interact(a.player()) && hub.networkId() == null, "Claim implicitly created a network");
            var owner = open(h, a, hub);
            owner.send(new Action(41, hub.getBlockPos(), Operation.CREATE, 1, SecurityMode.PRIVATE.ordinal(), "Aurora", null));
            var first = owner.state().network().id();
            h.assertTrue(first.equals(hub.chargingNetwork()) && hub.chargingMask() == 0, "First network did not default to idle");
            owner.send(new Action(41, hub.getBlockPos(), Operation.CREATE, 2, SecurityMode.PRIVATE.ordinal(), "Farm", null));
            var next = owner.state().network().id();
            h.assertTrue(!next.equals(first) && first.equals(hub.chargingNetwork()) && owner.state().host().removable(),
                    "New network not independently selected");
            owner.send(new Action(41, hub.getBlockPos(), Operation.CONFIGURE, 5, SecurityMode.PRIVATE.ordinal(), "Farm II", next));
            h.assertTrue(hub.network(next).networkName().equals("Farm II") && hub.network(first).networkColor() == 1,
                    "Changed wrong network");
            owner.send(Operation.CHARGING, 1, null);
            h.assertTrue(hub.chargingMask() == 0, "Charged from inactive source");
            owner.send(Operation.CHARGE_NETWORK, 0, next);
            owner.send(Operation.CHARGING, 2, null);
            h.assertTrue(hub.chargingMask() == 4 && hub.chargingNetwork().equals(next), "Charging source not assigned");
            owner.send(Operation.REMOVE, 0, next);
            h.assertTrue(hub.network(next) != null, "Removed active charging network");
            owner.send(Operation.CHARGE_NETWORK, 0, first);
            owner.send(Operation.VIEW, 0, next);
            hub.network(next).buffer.set(41);
            owner.send(Operation.REMOVE, 0, next);
            h.assertTrue(hub.network(next).buffer.getAmountAsLong() == 41, "Deletion lost stored FE");
            hub.network(next).buffer.set(0);
            owner.send(Operation.HISTORY, 0, null);
            owner.send(Operation.REMOVE, 0, next);
            h.assertTrue(hub.network(next) == null && owner.state().network().id().equals(first),
                    "Removal did not return to selected charging source");
            owner.send(Operation.CHARGING, 2, null);
            owner.send(Operation.REMOVE, 0, first);
            h.assertTrue(hub.network(first) == null && hub.chargingNetwork() == null && owner.state().host().canCreate(),
                    "Could not remove the last network or create a replacement");
            h.succeed();
        }
    }
}
