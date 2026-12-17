package dev.latrox.rematter.content;

import dev.latrox.rematter.content.MatterMonitorBlockEntity.DisplayMode;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.StorageFilter;
import dev.latrox.rematter.content.MatterMonitorBlockEntity.ThresholdMode;
import dev.latrox.rematter.network.MatterMonitorPayload;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;

/** Wireless telemetry is read-only and bound to a network, independent of any console or player view. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumMonitorGameTests {
    private static final BlockPos PANEL = new BlockPos(4, 2, 4);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_monitor_menu", QuantumMonitorGameTests::menu,
            "quantum_monitor_persistence", QuantumMonitorGameTests::persistence,
            "quantum_monitor_flow", QuantumMonitorGameTests::flow,
            "quantum_monitor_wall_privacy", QuantumMonitorGameTests::wall);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_monitor_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MatterMonitorBlockEntity place(GameTestHelper h, ServerPlayer player, BlockPos pos) {
        h.setBlock(pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var panel = h.getBlockEntity(pos, MatterMonitorBlockEntity.class);
        player.setPos(panel.getBlockPos().getCenter());
        panel.placedBy(player, ItemStack.EMPTY);
        MatterMonitorWall.recomputeAround(h.getLevel(), panel.getBlockPos(), Direction.NORTH);
        return panel;
    }

    private static MatterMonitorMenu init(GameTestHelper h, MatterMonitorBlockEntity panel, ServerPlayer player) {
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.OTHER);
        try {
            panel.writeMenuInit(buf);
            var client = new MatterMonitorMenu(42, player.getInventory(), buf);
            h.assertTrue(buf.readableBytes() == 0 && client.displayMode() == DisplayMode.QUANTUM_ENERGY,
                    "Quantum monitor initialization did not round-trip");
            return client;
        } finally { buf.release(); }
    }

    private static void menu(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var player = a.player();
            var hub = QuantumConsoleGameTests.controller(h, player);
            var source = hub.chargingNetwork();
            var other = hub.createNetwork(player, "Sunset", QuantumColor.encode(123456), SecurityMode.PRIVATE);
            other.buffer.set(56789);
            var panel = place(h, player, PANEL);
            h.assertTrue(panel.setSecurityMode(player, SecurityMode.PRIVATE), "Could not restrict monitor");
            var menu = new MatterMonitorMenu(41, player.getInventory(), panel);
            player.containerMenu = menu;
            menu.configureFromClient(player, new MatterMonitorPayload.Configure(menu.containerId, DisplayMode.QUANTUM_ENERGY,
                    null, ThresholdMode.LOW_ALERT, 30, 10, true, true, StorageFilter.AUTO, 0, List.of()));
            h.assertTrue(source.equals(panel.quantumNetworkId()) && menu.networkReady() && menu.detailLabel().equals("Aurora"),
                    "Switching modes did not select the first allowed network");
            h.assertTrue(menu.clickMenuButton(player, MatterMonitorMenu.NEXT_QUANTUM), "Next network rejected");
            var state = a.ofType(MatterMonitorPayload.State.class).getLast();
            h.assertTrue(other.id().equals(panel.quantumNetworkId()) && state.networkReady() && state.primaryValue() == 56789
                    && state.secondaryValue() == QuantumControllerBlockEntity.CAPACITY && state.detailLabel().equals("Sunset")
                    && state.detailColor() == other.networkColor() && state.detailUnit().equals("FE"),
                    "The owner's menu packet lost the network, color or energy reading");
            b.player().setPos(panel.getBlockPos().getCenter());
            h.assertTrue(!panel.cycleQuantumNetwork(b.player(), false) && !panel.jadeReading(b.player()).ready()
                    && panel.jadeReading(player).primary() == 56789 && other.id().equals(panel.quantumNetworkId()),
                    "Private monitor allowed another player to browse or read it");
            var tag = panel.getUpdateTag(h.getLevel().registryAccess());
            var initial = init(h, panel, player);
            h.assertTrue(!tag.contains("dl") && !tag.contains("p") && !tag.contains("quantum_network")
                    && !initial.networkReady() && initial.detailLabel().isEmpty() && panel.alarmSignal() == 0,
                    "Private telemetry escaped via a world packet, unauthenticated initialization or redstone");
            h.assertTrue(menu.clickMenuButton(player, MatterMonitorMenu.PREVIOUS_QUANTUM)
                    && source.equals(panel.quantumNetworkId()) && menu.detailLabel().equals("Aurora"),
                    "Previous network did not return to the original reading");
            player.setPos(panel.getBlockPos().above(30).getCenter());
            h.assertTrue(!menu.clickMenuButton(player, MatterMonitorMenu.NEXT_QUANTUM) && source.equals(panel.quantumNetworkId())
                    && source.equals(hub.chargingNetwork()) && hub.chargingMask() == 0 && other.buffer.getAmountAsLong() == 56789,
                    "Stale menu remained active, or viewing changed charging or energy");
            h.succeed();
        }
    }

    private static void persistence(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var world = QuantumNetworks.get(h.getLevel());
            int active = world.activeCount();
            var net = world.create(owner.getUUID(), "Alpha", 2, SecurityMode.PRIVATE);
            net.buffer.set(125000);
            var panel = place(h, owner, PANEL);
            panel.setSecurityMode(owner, SecurityMode.PRIVATE);
            panel.configure(DisplayMode.QUANTUM_ENERGY, null);
            h.assertTrue(panel.quantumNetworkId() == null && panel.cycleQuantumNetwork(owner, true)
                    && net.id().equals(panel.quantumNetworkId()), "No explicit monitor binding without a controller");
            var registries = h.getLevel().registryAccess();
            var saved = panel.saveWithoutMetadata(registries);
            h.setBlock(PANEL, Blocks.AIR);
            net.configure("Zenith", 0, SecurityMode.PRIVATE);
            world.create(owner.getUUID(), "Alpha", 3, SecurityMode.PRIVATE);
            var restored = place(h, owner, PANEL);
            restored.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, saved));
            restored.refreshTelemetryNow();
            var reading = restored.jadeReading(owner);
            h.assertTrue(restored.displayMode() == DisplayMode.QUANTUM_ENERGY && net.id().equals(restored.quantumNetworkId())
                    && reading.ready() && reading.primary() == 125000 && reading.detailLabel().equals("Zenith")
                    && reading.detailColor() == 0 && world.activeCount() == active,
                    "Reload followed a stale name or list position, or monitoring scheduled an idle network");
            net.buffer.set(0);
            h.assertTrue(world.remove(net), "A monitor kept an empty network alive");
            world.create(owner.getUUID(), "Zenith", 0, SecurityMode.PRIVATE);
            restored.refreshTelemetryNow();
            h.assertTrue(!restored.jadeReading(owner).ready() && !restored.networkReady() && restored.detailLabel().isEmpty(),
                    "Deleted network telemetry survived or switched to a same-named replacement");
            h.succeed();
        }
    }

    private static void flow(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var net = QuantumNetworks.get(h.getLevel()).create(owner.getUUID(), "Flow", 0, SecurityMode.PRIVATE);
            var panel = place(h, owner, PANEL);
            panel.setSecurityMode(owner, SecurityMode.PRIVATE);
            panel.configure(DisplayMode.QUANTUM_ENERGY, null);
            h.assertTrue(panel.cycleQuantumNetwork(owner, true) && net.id().equals(panel.quantumNetworkId()),
                    "Could not select the flow fixture");
            var idle = panel.jadeReading(owner);
            h.assertTrue(idle.ready() && idle.trend() == 0 && idle.detailSub().equals("IN 0 OUT 0 FE/t"),
                    "Idle network did not report zero flow");
            // These are end-of-tick router counters. Charging is separate from machine output.
            net.router.input = 122;
            net.router.output = 173;
            net.router.charging = 10;
            var active = panel.jadeReading(owner);
            h.assertTrue(active.trend() == -61 && active.detailSub().equals("IN 122 OUT 183 FE/t"),
                    "Charging should contribute to outgoing energy and the signed balance exactly once");
            net.router.input = Long.MAX_VALUE;
            net.router.output = net.router.charging = 0;
            h.assertTrue(panel.jadeReading(owner).trend() == Long.MAX_VALUE, "Maximum input overflowed");
            net.router.output = net.router.charging = Long.MAX_VALUE;
            var limit = panel.jadeReading(owner);
            h.assertTrue(limit.trend() == 0 && limit.detailSub().length() <= MatterMonitorBlockEntity.MAX_DETAIL_SUB_LENGTH
                    && limit.detailSub().endsWith(" FE/t") && !limit.detailSub().contains("-"),
                    "Combined output overflowed or exceeded the display packet limit");
            net.router.input = 0;
            panel.refreshTelemetryNow();
            var menu = new MatterMonitorMenu(44, owner.getInventory(), panel);
            owner.containerMenu = menu;
            menu.broadcastChanges();
            var state = a.ofType(MatterMonitorPayload.State.class).getLast();
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.OTHER);
            try {
                MatterMonitorPayload.State.CODEC.encode(buf, state);
                var decoded = MatterMonitorPayload.State.CODEC.decode(buf);
                h.assertTrue(decoded.trendValue() == -Long.MAX_VALUE && decoded.detailSub().endsWith(" FE/t")
                        && decoded.equals(state) && buf.readableBytes() == 0,
                        "Peak outgoing power did not survive the signed monitor packet round trip");
            } finally { buf.release(); }
            net.router.reset();
            h.succeed();
        }
    }

    private static void wall(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var world = QuantumNetworks.get(h.getLevel());
            world.create(owner.getUUID(), "A hidden", 1, SecurityMode.PRIVATE);
            var low = world.create(owner.getUUID(), "B low", 0, SecurityMode.PUBLIC);
            var high = world.create(owner.getUUID(), "C high", QuantumColor.encode(654321), SecurityMode.PUBLIC);
            low.buffer.set(100000);
            high.buffer.set(1500000);
            var panel = place(h, owner, PANEL);
            place(h, owner, PANEL.west());
            h.assertTrue(panel.isWallMaster() && panel.wallWidth() == 2 && panel.securityMode() == SecurityMode.PUBLIC,
                    "Expected a public two-panel wall");
            panel.configure(DisplayMode.QUANTUM_ENERGY, null, ThresholdMode.LOW_ALERT, 30, 10, true, true,
                    StorageFilter.AUTO, 0, List.of());
            h.assertTrue(panel.cycleQuantumNetwork(owner, true) && low.id().equals(panel.quantumNetworkId())
                    && panel.alarmSignal() == 15 && panel.history().length == 1 && panel.history()[0] == 5,
                    "Public wall selected a private network or missed the low buffer alarm");
            h.assertTrue(panel.cycleQuantumNetwork(owner, true) && high.id().equals(panel.quantumNetworkId())
                    && panel.alarmSignal() == 0 && panel.history().length == 1 && panel.history()[0] == 75,
                    "Switching networks mixed chart histories or left the old alarm active");
            var before = panel.getUpdateTag(h.getLevel().registryAccess());
            h.assertTrue(before.getStringOr("dl", "").equals("C high") && before.getIntOr("dc", 0) == high.networkColor()
                    && before.contains("hist") && panel.jadeReading(b.player()).primary() == 1500000
                    && init(h, panel, b.player()).primaryValue() == 1500000, "Public wall failed to send authorized telemetry");
            b.player().setPos(panel.getBlockPos().getCenter());
            var open = new MatterMonitorMenu(43, b.player().getInventory(), panel);
            b.player().containerMenu = open;
            open.broadcastChanges();
            h.assertTrue(b.ofType(MatterMonitorPayload.State.class).getLast().primaryValue() == 1500000,
                    "Visitor did not receive the initial public reading");
            long revision = panel.sampleRevision();
            low.configure("B low", 0, SecurityMode.PRIVATE);
            high.configure("C high", high.networkColor(), SecurityMode.PRIVATE);
            // Read before the next periodic refresh to exercise any previously cached public telemetry.
            open.broadcastChanges();
            var cleared = b.ofType(MatterMonitorPayload.State.class).getLast();
            h.assertTrue(panel.sampleRevision() == revision && !cleared.networkReady() && cleared.detailLabel().isEmpty()
                    && cleared.detailSub().isEmpty() && cleared.primaryValue() == 0 && cleared.secondaryValue() == 0,
                    "Open menu retained authorized data after access changed between two samples");
            var after = panel.getUpdateTag(h.getLevel().registryAccess());
            var initial = init(h, panel, b.player());
            h.assertTrue(!after.getBooleanOr("ready", false) && !after.contains("dl") && !after.contains("hist")
                    && after.getLongOr("p", 0) == 0 && !initial.networkReady() && initial.detailLabel().isEmpty()
                    && !panel.jadeReading(b.player()).ready() && !new MatterMonitorMenu(43, b.player().getInventory(), panel).networkReady(),
                    "Revoked public access leaked cached data before the next sample");
            panel.refreshTelemetryNow();
            h.assertTrue(!panel.networkReady() && panel.detailLabel().isEmpty() && panel.history().length == 0
                    && panel.alarmSignal() == 0, "Revocation left telemetry, history or alarm active");
            h.succeed();
        }
    }
}
