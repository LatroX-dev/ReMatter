package dev.latrox.rematter.content;

import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Persistence, first-open claims and the active routing set are independent of console count. */
@EventBusSubscriber(modid = "rematter")
public final class QuantumWorldGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_world_idle_and_active", QuantumWorldGameTests::schedule,
            "quantum_world_storage", QuantumWorldGameTests::persistence,
            "quantum_world_first_claim", QuantumWorldGameTests::firstClaim);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("quantum_world_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static void persistence(GameTestHelper h) {
        var world = QuantumNetworks.get(h.getLevel());
        var owner = UUID.randomUUID();
        var net = world.create(owner, "Dawn", QuantumColor.encode(123456), SecurityMode.TRUSTED);
        net.buffer.set(1234567);
        var saved = world.toTag();
        var copy = QuantumNetworks.fromTag(saved);
        var restored = copy.network(net.id());
        h.assertTrue(restored != net && restored != null && owner.equals(restored.owner())
                && restored.networkName().equals("Dawn") && restored.networkAccess() == SecurityMode.TRUSTED
                && restored.networkColor() == QuantumColor.encode(123456) && restored.buffer.getAmountAsLong() == 1234567
                && copy.activeCount() == 0, "Round trip lost persistent state or recreated a loaded endpoint");
        restored.buffer.set(0);
        h.assertTrue(net.buffer.getAmountAsLong() == 1234567, "World copies accidentally share energy");
        for (int fault = 0; fault < 4; fault++) {
            var broken = saved.copy();
            var entries = broken.getListOrEmpty("networks");
            var first = entries.getCompoundOrEmpty(0);
            switch (fault) {
                case 0 -> broken.putInt("schema", 77);
                case 1 -> entries.add(first.copy());
                case 2 -> first.putInt("energy", 2000001);
                case 3 -> first.putString("owner", "unreadable");
            }
            var invalid = QuantumNetworks.fromTag(broken);
            h.assertTrue(invalid.networks().isEmpty() && !invalid.canCreate(owner) && invalid.toTag().equals(broken),
                    "Incompatible world data was changed or exposed " + fault);
        }
        h.succeed();
    }

    private static void firstClaim(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var pos = new BlockPos(4, 2, 2);
            var id = UUID.randomUUID();
            var old = new CompoundTag();
            old.putInt("schema", 1);
            old.store("network_id", UUIDUtil.CODEC, id);
            old.putInt("energy", 97);
            h.setBlock(pos, ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(pos, QuantumControllerBlockEntity.class);
            var loose = new QuantumControllerBlockEntity(hub.getBlockPos(), hub.getBlockState());
            loose.loadCustomOnly(net.minecraft.world.level.storage.TagValueInput.create(
                    net.minecraft.util.ProblemReporter.DISCARDING, h.getLevel().registryAccess(), old));
            hub.importFrom(loose);
            var net = hub.network(id);
            h.assertTrue(net != null && net.owner() == null && net.buffer.getAmountAsLong() == 97, "Unclaimed import failed");
            h.assertTrue(hub.interact(a.player()) && net.canManage(a.player()), "First owner could not claim a moved reserve");
            net.buffer.set(0);
            h.assertTrue(hub.removeNetwork(a.player(), id), "Empty former primary could not be retired");
            hub.importFrom(loose);
            h.assertTrue(hub.network(id) == null && !net.canManage(b.player()), "An old item resurrected a retired balance");
            h.succeed();
        }
    }

    private static void schedule(GameTestHelper h) {
        try (var session = MenuPacketCapture.connect(h.getLevel())) {
            var owner = session.player();
            var world = QuantumNetworks.get(h.getLevel());
            var nets = new java.util.ArrayList<QuantumNetwork>();
            int initial = world.activeCount();
            for (int i = 0; i < 32; i++) {
                var net = world.create(owner.getUUID(), "Station " + i, i % 8, SecurityMode.PRIVATE);
                net.buffer.set(5);
                nets.add(net);
            }
            h.assertTrue(world.activeCount() == initial && !world.canCreate(owner.getUUID()),
                    "Stored networks without endpoints entered the tick loop");
            var cubes = new java.util.ArrayList<EnergyCubeBlockEntity>();
            var positions = new java.util.ArrayList<BlockPos>();
            for (int i = 0; i < 32; i++) {
                // Leave one block of air between cubes so their default output faces cannot cross-feed.
                var pos = new BlockPos(1 + 2 * (i % 4), 2 + 3 * (i / 16), 1 + 2 * (i / 4 % 4));
                h.setBlock(pos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
                var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
                cube.placedBy(owner);
                cubes.add(cube);
                positions.add(pos.above());
                h.setBlock(pos.above(), ModContent.QUANTUM_CONNECTOR.get());
                var link = h.getBlockEntity(pos.above(), QuantumConnectorBlockEntity.class);
                h.assertTrue(link.interact(owner) && link.selectNetwork(owner, nets.get(i).id()), "Endpoint did not join");
                link.setMode(Mode.OUTPUT);
                link.setLimit(1);
            }
            h.assertTrue(world.activeCount() == initial + 32, "Schedule missed loaded networks");
            h.runAfterDelay(8, () -> {
                for (int i = 0; i < 32; i++) {
                    h.assertTrue(nets.get(i).buffer.getAmountAsLong() == 0 && cubes.get(i).energy() == 5,
                            "Incorrect delivery without a console at station " + i + " buffer " + nets.get(i).buffer.getAmountAsLong()
                                    + " cube " + cubes.get(i).energy());
                }
                int before = world.activeCount();
                for (var pos : positions) h.setBlock(pos, Blocks.AIR);
                h.assertTrue(world.activeCount() == before - 32, "Detached networks kept ticking");
                h.succeed();
            });
        }
    }
}
