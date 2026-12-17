package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Verify the display-only directory independently of the live transfer graph. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumOfflineGameTests {
    private static final BlockPos HUB = new BlockPos(4, 2, 2);
    private static final BlockPos DOCK = new BlockPos(2, 3, 4);
    private static final BlockPos REMOTE = new BlockPos(3_900_002, 70, 5_100_000);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_offline_move", QuantumOfflineGameTests::move,
            "quantum_offline_lifecycle", QuantumOfflineGameTests::lifecycle,
            "quantum_offline_cross_dimension", QuantumOfflineGameTests::dimension,
            "quantum_offline_privacy", QuantumOfflineGameTests::privacy,
            "quantum_offline_unload_and_delete", QuantumOfflineGameTests::remove,
            "quantum_offline_schema", QuantumOfflineGameTests::schema);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_offline_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static QuantumControllerBlockEntity controller(GameTestHelper h, ServerPlayer player) {
        h.setBlock(HUB, ModContent.QUANTUM_CONTROLLER.get());
        var hub = h.getBlockEntity(HUB, QuantumControllerBlockEntity.class);
        h.assertTrue(hub.interact(player), "Could not claim console");
        hub.setSecurityMode(player, SecurityMode.PUBLIC);
        h.assertTrue(hub.createNetwork(player, "Aurora", 1, SecurityMode.PUBLIC) != null, "Create public network");
        return hub;
    }

    private static QuantumConnectorBlockEntity attach(GameTestHelper h, ServerPlayer owner, ServerPlayer targetOwner, UUID id) {
        h.setBlock(DOCK.below(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
        var target = h.getBlockEntity(DOCK.below(), EnergyCubeBlockEntity.class);
        target.placedBy(targetOwner);
        target.setCustomName("Workshop");
        h.setBlock(DOCK, ModContent.QUANTUM_CONNECTOR.get());
        var link = h.getBlockEntity(DOCK, QuantumConnectorBlockEntity.class);
        h.assertTrue(link.interact(owner) && link.selectNetwork(owner, id), "Could not bind link");
        link.setMode(Mode.OUTPUT);
        link.setCustomName("South");
        return link;
    }

    private static ListTag entries(GameTestHelper h, UUID network) {
        var rows = new ListTag();
        for (var tag : QuantumOfflineIndex.get(h.getLevel()).toTag().getListOrEmpty("connections")) {
            if (tag instanceof CompoundTag row && network.equals(row.read("network", UUIDUtil.CODEC).orElse(null))) rows.add(row);
        }
        return rows;
    }

    /** Simulate a saved remote dock without ever generating or ticketing its destination chunk. */
    private static CompoundTag remote(GameTestHelper h, UUID id) {
        var entries = entries(h, id);
        h.assertTrue(entries.size() == 1, "Missing saved connector");
        entries.getCompoundOrEmpty(0).store("position", GlobalPos.CODEC, GlobalPos.of(Level.NETHER, REMOTE));
        var tag = new CompoundTag();
        tag.putInt("schema", 1);
        tag.put("connections", entries);
        return tag;
    }

    private static void lifecycle(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var hub = controller(h, owner);
            var first = hub.networkId();
            var next = hub.createNetwork(owner, "Helios", 2, SecurityMode.PRIVATE).id();
            var link = attach(h, owner, owner, first);
            h.assertTrue(entries(h, first).size() == 1 && QuantumOfflineIndex.offline(hub.network(hub.networkId()), owner).isEmpty(),
                    "A loaded connector appeared twice");
            h.assertTrue(link.selectNetwork(owner, next) && entries(h, first).isEmpty() && entries(h, next).size() == 1,
                    "Binding retained a stale location");
            h.assertTrue(link.selectNetwork(owner, null) && entries(h, next).isEmpty(), "Manual disconnect retained a location");
            h.assertTrue(link.selectNetwork(owner, first), "Could not bind again");
            h.setBlock(DOCK, Blocks.AIR);
            h.assertTrue(entries(h, first).isEmpty(), "Destroyed connector stayed in the index");
            var replacement = attach(h, owner, owner, first);
            var net = hub.network(first);
            h.setBlock(HUB, Blocks.AIR);
            h.assertTrue(net.online() && replacement.network() == net && entries(h, first).size() == 1
                    && QuantumOfflineIndex.offline(net, owner).isEmpty(), "Removing the console disconnected a loaded dock");
            h.setBlock(DOCK, Blocks.AIR);
            h.assertTrue(entries(h, first).isEmpty(), "Destroyed connector left an orphan while the host was absent");
            h.succeed();
        }
    }

    private static void move(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var hub = controller(h, owner);
            var id = hub.createNetwork(owner, "Mines", 2, SecurityMode.PRIVATE).id();
            var link = attach(h, owner, owner, id);
            link.onChunkUnloaded();
            link.setRemoved();
            var item = QuantumEnergyGameTests.collect(h, HUB, hub);
            h.assertTrue(entries(h, id).size() == 1, "Picking up the controller removed its offline connector");
            var moved = QuantumEnergyGameTests.placeHub(h, HUB.east(), owner, item);
            h.assertTrue(moved.network(id) != null && entries(h, id).size() == 1, "Lost offline binding after move");
            var entry = entries(h, id).getCompoundOrEmpty(0);
            h.assertTrue(entry.getStringOr("device", "").equals("Workshop") && entry.getStringOr("label", "").equals("South"),
                    "Moving the controller lost offline labels");
            var transferred = QuantumEnergyGameTests.placeHub(h, HUB, b.player(),
                    QuantumEnergyGameTests.collect(h, HUB.east(), moved));
            var original = QuantumNetworks.get(h.getLevel()).network(id);
            h.assertTrue(original != null && original.canManage(owner) && !original.canManage(b.player())
                    && !id.equals(transferred.networkId()) && QuantumOfflineIndex.offline(original, b.player()).isEmpty()
                    && entries(h, id).size() == 1, "Console transfer disclosed or removed the original owner's private dock");
            link.clearRemoved();
            link.onLoad();
            h.assertTrue(link.selectNetwork(owner, null) && entries(h, id).isEmpty(), "Unbinding left an offline row");
            h.succeed();
        }
    }

    private static void dimension(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var level = h.getLevel();
            var owner = a.player();
            var hub = controller(h, owner);
            attach(h, owner, owner, hub.networkId());
            var targetLevel = level.getServer().getLevel(Level.NETHER);
            h.assertTrue(CablePowerAccess.loaded(targetLevel, REMOTE) == null, "Destination unexpectedly present");
            var snapshot = remote(h, hub.networkId());
            var restored = QuantumOfflineIndex.fromTag(snapshot);
            h.assertTrue(snapshot.equals(restored.toTag()), "Lost metadata on restart");
            var rows = restored.rows(hub.network(hub.networkId()), owner, level);
            h.assertTrue(rows.size() == 1 && rows.getFirst().position().equals(GlobalPos.of(Level.NETHER, REMOTE))
                    && rows.getFirst().mode() == Mode.OUTPUT && rows.getFirst().deviceName().equals("Workshop")
                    && rows.getFirst().connectorName().equals("South")
                    && rows.getFirst().block() == ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get(), "Incorrect offline row");
            h.assertTrue(CablePowerAccess.loaded(targetLevel, REMOTE) == null, "Looking up an offline row loaded a chunk");
            h.succeed();
        }
    }

    private static void privacy(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var level = h.getLevel();
            var hub = controller(h, a.player());
            attach(h, a.player(), b.player(), hub.networkId());
            var raw = remote(h, hub.networkId());
            h.assertTrue(!raw.toString().contains("Workshop"), "Foreign custom name persisted");
            var decoded = QuantumOfflineIndex.fromTag(raw);
            h.assertTrue(decoded.rows(hub.network(hub.networkId()), a.player(), level).getFirst().deviceName().isEmpty(),
                    "Foreign custom name disclosed");
            h.assertTrue(decoded.rows(hub.network(hub.networkId()), b.player(), level).isEmpty(), "Public access revealed offline positions");
            h.setBlock(DOCK, Blocks.AIR);
            attach(h, b.player(), b.player(), hub.networkId());
            var foreign = QuantumOfflineIndex.fromTag(remote(h, hub.networkId()));
            h.assertTrue(foreign.rows(hub.network(hub.networkId()), a.player(), level).isEmpty()
                    && foreign.rows(hub.network(hub.networkId()), b.player(), level).isEmpty(), "One-sided ownership exposed a hidden dock");
            h.succeed();
        }
    }

    private static void remove(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var hub = controller(h, owner);
            var id = hub.createNetwork(owner, "Helios", 2, SecurityMode.PRIVATE).id();
            var link = attach(h, owner, owner, id);
            link.onChunkUnloaded();
            link.setRemoved();
            h.assertTrue(entries(h, id).size() == 1 && hub.canRemoveNetwork(id), "Unload behaved like destruction");
            link.clearRemoved();
            link.onLoad();
            h.assertTrue(entries(h, id).size() == 1 && !hub.canRemoveNetwork(id), "Reload duplicated a dock or lost binding");
            link.onChunkUnloaded();
            link.setRemoved();
            h.assertTrue(hub.removeNetwork(owner, id) && entries(h, id).isEmpty(), "Deleted network kept offline data");
            link.clearRemoved();
            link.onLoad();
            h.assertTrue(link.network() == null && entries(h, id).isEmpty(), "Old link revived a deleted network");
            h.succeed();
        }
    }

    private static void schema(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var owner = a.player();
            var hub = controller(h, owner);
            attach(h, owner, owner, hub.networkId());
            var future = remote(h, hub.networkId());
            future.putInt("schema", 2);
            var duplicates = remote(h, hub.networkId());
            var list = duplicates.getListOrEmpty("connections");
            list.add(list.getCompoundOrEmpty(0).copy());
            for (var unsupported : new CompoundTag[]{future, duplicates}) {
                var decoded = QuantumOfflineIndex.fromTag(unsupported);
                h.assertTrue(unsupported.equals(decoded.toTag()) && decoded.rows(hub.network(hub.networkId()), owner, h.getLevel()).isEmpty(),
                        "Unsupported index leaked or discarded data");
            }
            h.succeed();
        }
    }
}
