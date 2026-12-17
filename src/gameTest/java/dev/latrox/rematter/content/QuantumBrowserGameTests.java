package dev.latrox.rematter.content;

import static dev.latrox.rematter.content.QuantumConsoleGameTests.controller;
import static dev.latrox.rematter.content.QuantumConsoleGameTests.dock;
import static dev.latrox.rematter.content.QuantumConsoleGameTests.open;
import static dev.latrox.rematter.content.QuantumConsoleGameTests.shared;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.content.QuantumConsoleGameTests.View;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.network.QuantumBatch;
import dev.latrox.rematter.network.QuantumDevices;
import dev.latrox.rematter.network.QuantumFeedback;
import dev.latrox.rematter.network.QuantumPayload.Operation;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** The browser has separate paging and authorization from the three-row overview. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumBrowserGameTests {
    private static final BlockPos DOCK = new BlockPos(2, 3, 4);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_browser_search", QuantumBrowserGameTests::search,
            "quantum_browser_pages", QuantumBrowserGameTests::pages,
            "quantum_browser_settings", QuantumBrowserGameTests::settings,
            "quantum_browser_stale", QuantumBrowserGameTests::stale,
            "quantum_browser_permissions", QuantumBrowserGameTests::permissions,
            "quantum_browser_charging", QuantumBrowserGameTests::charging);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_browser_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static QuantumDevices.Page browse(View view, String text, int status, int mode, int offset) {
        var menu = view.menu();
        menu.apply(view.player(), new QuantumDevices(menu.containerId, menu.position(), view.state().network().id(),
                text, status, mode, offset));
        menu.broadcastChanges();
        return Objects.requireNonNull(menu.devices());
    }

    private static void edit(View view, List<UUID> keys, int fields) {
        var menu = view.menu();
        menu.apply(view.player(), new QuantumBatch(menu.containerId, menu.position(), view.state().network().id(),
                keys, fields, Mode.OUTPUT, 2048, -325, RedstoneMode.LOW));
        menu.broadcastChanges();
    }

    private static void search(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            h.setBlock(DOCK.below(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
            var target = h.getBlockEntity(DOCK.below(), EnergyCubeBlockEntity.class);
            target.placedBy(a.player());
            target.setCustomName("Kühlung");
            var link = dock(h, a.player(), DOCK, hub.networkId());
            link.setCustomName("North Wing");
            link.setMode(Mode.INPUT);
            var view = open(h, a, hub);
            h.assertTrue(view.menu().devices() == null, "Directory sent before opening");
            var page = browse(view, "  KüHL  ", 1, 1, 0);
            h.assertTrue(page.total() == 1 && page.rows().getFirst().loaded(), "Device name search failed");
            var b = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.OTHER);
            try {
                QuantumDevices.Page.CODEC.encode(b, page);
                var decoded = QuantumDevices.Page.CODEC.decode(b);
                h.assertTrue(decoded.equals(page) && decoded.rows().getFirst().position().pos().equals(link.getBlockPos())
                        && b.readableBytes() == 0, "Round trip lost the dimension or position");
            } finally { b.release(); }
            h.assertTrue(browse(view, "NoRth", 0, 0, 0).total() == 1, "Alias not found");
            h.assertTrue(browse(view, "energy cube", 0, 0, 0).total() == 1, "Type not found");
            h.assertTrue(browse(view, "overworld", 0, 0, 0).total() == 1, "Dimension not found");
            h.assertTrue(browse(view, "mine", 0, 0, 0).total() == 0, "Generic search matched a namespace");
            h.assertTrue(browse(view, "minecraft:overworld", 0, 0, 0).total() == 1, "Qualified ID missing");
            link.setCustomName("Northern Mine");
            h.assertTrue(browse(view, "mine", 0, 0, 0).total() == 1, "Named mine not found");
            h.assertTrue(browse(view, "north", 0, 2, 0).total() == 0, "Wrong mode");
            h.assertTrue(browse(view, "", 2, 0, 0).total() == 0, "Loaded device counted twice");
            h.assertTrue(browse(view, "absent", 1, 0, 0).total() == 0, "Search returned unmatched rows");
            h.succeed();
        }
    }

    private static void pages(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var links = new ArrayList<QuantumConnectorBlockEntity>();
            for (int i = 0; i < 32; ++i) {
                var link = dock(h, a.player(), new BlockPos(1 + i % 6, 4, 1 + i / 6), hub.networkId());
                link.setCustomName("Pump " + i);
                links.add(link);
            }
            var view = open(h, a, hub);
            var first = links.getFirst();
            var last = links.getLast();
            h.assertTrue(browse(view, "Pump 31", 1, 0, 0).total() == 1, "Search stopped at overview window");
            var start = browse(view, "pump", 0, 0, 0);
            h.assertTrue(start.total() == 32 && start.rows().size() == 6, "Wrong browser page");
            var selection = List.of(first.remoteKey(), last.remoteKey());
            edit(view, selection, QuantumBatch.LIMIT);
            h.assertTrue(a.ofType(QuantumFeedback.class).getLast().error(), "Missing refusal in the open browser");
            h.assertTrue(first.limit() == 0 && last.limit() == 0, "Edited a row from an old search");
            var end = browse(view, "pump", 0, 0, 30);
            h.assertTrue(end.rows().size() == 2, "Wrong last page");
            edit(view, selection, QuantumBatch.LIMIT);
            var ack = a.ofType(QuantumFeedback.class).getLast();
            h.assertTrue(!ack.error() && ack.batchSize() == 2, "Wrong number of updated connectors");
            h.assertTrue(first.limit() == 2048 && last.limit() == 2048 && links.get(15).limit() == 0,
                    "Cross-page selection did not match targets");
            links.get(30).selectNetwork(a.player(), null);
            last.selectNetwork(a.player(), null);
            view.send(Operation.HISTORY, 0, null);
            var next = view.menu().devices();
            h.assertTrue(next.total() == 30 && next.query().offset() == 0 && next.rows().size() == 6, "Lost first-page fallback");
            h.succeed();
        }
    }

    private static void settings(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var left = dock(h, a.player(), DOCK, hub.networkId());
            var right = dock(h, a.player(), DOCK.east(), hub.networkId());
            left.setCustomName("Left");
            right.setCustomName("Right");
            right.setMode(Mode.BIDIRECTIONAL);
            right.setRedstoneMode(RedstoneMode.HIGH);
            var policy = left.securityMode();
            var view = open(h, a, hub);
            browse(view, "", 0, 0, 0);
            edit(view, List.of(left.remoteKey(), right.remoteKey()), QuantumBatch.LIMIT | QuantumBatch.PRIORITY);
            h.assertTrue(right.mode() == Mode.BIDIRECTIONAL && right.redstoneMode() == RedstoneMode.HIGH
                    && left.priority() == -325 && right.limit() == 2048, "An unchecked field changed");
            edit(view, List.of(left.remoteKey(), right.remoteKey()), QuantumBatch.ALL);
            for (var link : List.of(left, right)) {
                h.assertTrue(link.mode() == Mode.OUTPUT && link.redstoneMode() == RedstoneMode.LOW
                        && link.priority() == -325 && link.limit() == 2048
                        && link.network() == hub.network(hub.networkId()) && link.owner().equals(a.player().getUUID()), "Incomplete paste");
            }
            h.assertTrue(left.customName().equals("Left") && right.customName().equals("Right")
                    && left.securityMode() == policy, "Paste changed device identity");
            h.succeed();
        }
    }

    private static void stale(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var left = dock(h, a.player(), DOCK, hub.networkId());
            var right = dock(h, a.player(), DOCK.east(), hub.networkId());
            var view = open(h, a, hub);
            browse(view, "", 0, 0, 0);
            var pair = List.of(left.remoteKey(), right.remoteKey());
            right.setLimit(189);
            edit(view, pair, QuantumBatch.ALL);
            h.assertTrue(left.limit() == 0 && right.limit() == 189, "A stale batch modified another connector");
            pair = List.of(left.remoteKey(), right.remoteKey());
            right.onChunkUnloaded();
            edit(view, pair, QuantumBatch.PRIORITY);
            h.assertTrue(left.priority() == 0 && right.priority() == 0, "Unloaded dock caused partial edit");
            right.onLoad();
            browse(view, "", 0, 0, 0);
            pair = List.of(left.remoteKey(), right.remoteKey());
            var menu = view.menu();
            menu.apply(a.player(), new QuantumDevices(menu.containerId, menu.position(), hub.networkId(), "", -1, 0, 0));
            edit(view, pair, QuantumBatch.ALL);
            h.assertTrue(left.limit() == 0 && right.limit() == 189 && menu.devices() == null, "Closed browser accepted a write");
            browse(view, "", 0, 0, 0);
            var second = hub.createNetwork(a.player(), "Other", 2, SecurityMode.PRIVATE);
            view.send(Operation.HISTORY, 0, null);
            view.send(Operation.VIEW, 0, second.id());
            edit(view, pair, QuantumBatch.LIMIT);
            h.assertTrue(left.limit() == 0 && right.limit() == 189 && menu.devices() == null, "Selection survived a network change");
            h.succeed();
        }
    }

    private static void permissions(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var hub = shared(h, a.player());
            var own = dock(h, a.player(), DOCK, hub.networkId());
            var foreign = dock(h, b.player(), DOCK.east(), hub.networkId());
            own.setSecurityMode(a.player(), SecurityMode.PRIVATE);
            own.setCustomName("Hidden");
            var manager = open(h, a, hub);
            var guest = open(h, b, hub);
            h.assertTrue(manager.state().host().canConfigure() && !guest.state().host().canConfigure(),
                    "Configuration permission did not match network ownership");
            var guestList = browse(guest, "Hidden", 0, 0, 0);
            h.assertTrue(guestList.total() == 0, "Search revealed a private label");
            guestList = browse(guest, "", 0, 0, 0);
            h.assertTrue(guestList.rows().stream().noneMatch(r -> r.position() != null || r.link().remote() != null),
                    "Guest received a location or edit key");
            browse(manager, "", 0, 0, 0);
            edit(manager, List.of(own.remoteKey(), foreign.remoteKey()), QuantumBatch.ALL);
            edit(guest, List.of(foreign.remoteKey()), QuantumBatch.ALL);
            h.assertTrue(own.limit() == 0 && foreign.limit() == 0, "Ownership of only one end allowed batch editing");
            hub.configureNetwork(a.player(), hub.networkId(), "Aurora", 1, SecurityMode.PRIVATE);
            a.player().setPos(hub.getBlockPos().above(50).getCenter());
            edit(manager, List.of(own.remoteKey()), QuantumBatch.ALL);
            h.assertTrue(own.limit() == 0, "An out-of-reach controller could write");
            h.succeed();
        }
    }

    private static void charging(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var hub = controller(h, a.player());
            var view = open(h, a, hub);
            for (int i : new int[]{0, 4, 5, 1, 2, 3}) {
                view.send(Operation.CHARGING, i, null);
                h.assertTrue(hub.chargingMask() == (1 << i) && view.state().chargingMask() == (1 << i),
                        "Selection affected another charging group");
                view.send(Operation.CHARGING, i, null);
                h.assertTrue(hub.chargingMask() == 0 && view.state().chargingMask() == 0, "Toggle was not reversible");
            }
            h.succeed();
        }
    }
}
