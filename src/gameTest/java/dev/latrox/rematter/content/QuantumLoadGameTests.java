package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.content.QuantumConnectorBlock.Mode;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.research.ResearchService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Separate batches keep the load sample and the live chunk lifecycle independent of other tests. */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class QuantumLoadGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "quantum_load_full_crystal_burn", h -> burn(h, 256),
            "quantum_load_unlimited_generators", h -> burn(h, 0),
            "quantum_load_parallel_decomposition", QuantumLoadGameTests::processing,
            "quantum_load_bounded_partial_transfers", QuantumLoadGameTests::budget,
            "quantum_load_cross_dimension_rejoin", QuantumLoadGameTests::rejoin);

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        TESTS.forEach((name, test) -> {
            var env = event.registerEnvironment(id(name + "_batch"));
            event.registerTest(id(name), new FunctionGameTestInstance(
                    ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                    new TestData<>(env, id("empty"), 1_200, 0, true, Rotation.NONE, false, 1, 1, true, 2)));
        });
    }

    private static MachineBlockEntity place(ServerPlayer player, BlockPos pos, MachineKind kind, Direction front) {
        var level = player.level();
        level.setBlockAndUpdate(pos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, front));
        var machine = (MachineBlockEntity) Objects.requireNonNull(level.getBlockEntity(pos));
        machine.placedBy(player);
        return machine;
    }

    private static MachineBlockEntity mount(GameTestHelper h, ServerPlayer player, QuantumNetwork net,
                                            BlockPos pos, Mode mode, int limit, int priority) {
        var kind = mode == Mode.INPUT ? MachineKind.CRYSTAL_GENERATOR : MachineKind.REACTOR;
        var machine = place(player, pos, kind, Direction.NORTH);
        attach(h, player, net, pos, mode, limit, priority);
        return machine;
    }

    private static void attach(GameTestHelper h, ServerPlayer player, QuantumNetwork net,
                               BlockPos pos, Mode mode, int limit, int priority) {
        attach(h, player, net, pos, mode, limit, priority, Direction.DOWN);
    }

    private static void attach(GameTestHelper h, ServerPlayer player, QuantumNetwork net,
                               BlockPos pos, Mode mode, int limit, int priority, Direction face) {
        var level = player.level();
        var connector = pos.relative(face);
        level.setBlockAndUpdate(connector, ModContent.QUANTUM_CONNECTOR.get().defaultBlockState()
                .setValue(QuantumConnectorBlock.FACING, face).setValue(QuantumConnectorBlock.MODE, mode));
        var link = (QuantumConnectorBlockEntity) Objects.requireNonNull(level.getBlockEntity(connector));
        h.assertTrue(link.interact(player) && link.selectNetwork(player, net.id()) && link.endpoint() != null,
                "Could not mount connector at " + pos);
        link.setLimit(limit);
        link.setPriority(priority);
    }

    private static void processing(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var registry = QuantumNetworks.get(h.getLevel());
            var workers = new ArrayList<MachineBlockEntity>();
            var drives = new ArrayList<MachineBlockEntity>();
            var players = List.of(a.player(), b.player());
            var grids = new ArrayList<QuantumNetwork>();
            for (var player : players) {
                ResearchService.ledger(h.getLevel().getServer()).visit(player.getUUID(), h.getLevel().dimension().identifier().toString());
                var grid = registry.create(player.getUUID(), "Workshop", 3, SecurityMode.PUBLIC);
                grid.buffer.set(128 * 8_000);
                grids.add(grid);
            }
            // Each owner powers the other's lines. Matter stays in the drive on its own floor.
            for (int floor = 0; floor < 4; floor++) {
                int y = 2 + 2 * floor;
                var player = players.get(floor % 2);
                var grid = grids.get(1 - floor % 2);
                var drive = place(player, h.absolutePos(new BlockPos(1, y, 9)), MachineKind.DRIVE, Direction.WEST);
                drive.setItem(0, new ItemStack(ModContent.MATTER_CELL_4M.get()));
                drives.add(drive);
                for (int x = 1; x <= 8; x++) for (int z = 1; z <= 8; z++) {
                    var pos = h.absolutePos(new BlockPos(x, y, z));
                    var worker = place(player, pos, MachineKind.DECOMPOSER, x == 1 ? Direction.WEST : Direction.NORTH);
                    attach(h, player, grid, pos, Mode.OUTPUT, 200, 0);
                    worker.setItem(0, new ItemStack(Items.SAND));
                    workers.add(worker);
                }
            }
            h.startSequence().thenExecuteAfter(40, () -> {
                for (var grid : grids) {
                    h.assertTrue(registry.links(grid).size() == 128 && grid.buffer.getAmountAsLong() == 0,
                            "A grid missed its 40-tick delivery window");
                }
            }).thenWaitUntil(() -> h.assertTrue(workers.stream().allMatch(w -> w.getItem(0).isEmpty()),
                    "Not all 256 Decomposers processed their sand")).thenExecute(() -> {
                for (var drive : drives) {
                    h.assertTrue(drive.matterStore().amount(BuiltinChemistry.SILICA) == 64_000,
                            "The floor did not recover its exact 64 batches of silica");
                }
                h.assertTrue(workers.stream().allMatch(w -> w.energy().getAmountAsLong() == 0),
                        "A worker did not pay the full 8,000 FE");
                ReMatter.LOGGER.info("Quantum load: 256 sand, 256,000 silica, 2,048,000 FE, four drives, "
                        + "two owners and two networks in {} ticks", h.getTick());
            }).thenSucceed();
        }
    }

    private static void burn(GameTestHelper h, int inputLimit) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var registry = QuantumNetworks.get(h.getLevel());
            var net = registry.create(a.player().getUUID(), "Foundry", 1, SecurityMode.PUBLIC);
            var generators = new ArrayList<MachineBlockEntity>();
            var receivers = new ArrayList<MachineBlockEntity>();
            // Four separate machine layers. No direct generator-to-consumer faces.
            for (int y : List.of(2, 4, 6, 8)) {
                for (int x = 0; x < 10; x++) for (int z = 0; z < 10; z++) {
                    var pos = h.absolutePos(new BlockPos(x, y, z));
                    if (y <= 4) generators.add(mount(h, a.player(), net, pos, Mode.INPUT, inputLimit, 1));
                    else receivers.add(mount(h, b.player(), net, pos, Mode.OUTPUT, 256, 0));
                }
            }
            h.assertTrue(registry.links(net).size() == 400, "A loaded endpoint was lost");
            h.startSequence().thenExecuteAfter(3, () -> {
                for (var generator : generators) {
                    if (!generator.running()) generator.toggleRunning();
                    generator.setItem(0, new ItemStack(ModContent.MATRIX_CRYSTAL.get()));
                }
            });
            sample(h, net, generators, receivers, inputLimit);
        }
    }

    private static void sample(GameTestHelper h, QuantumNetwork net, List<MachineBlockEntity> generators,
                               List<MachineBlockEntity> receivers, int inputLimit) {
        int[] sample = {0};
        long[] times = new long[250];
        // The helper observes the preceding post-tick route. Check every receiver, even when
        // there is enough total power to hide starvation behind a different full machine.
        var sequence = h.startSequence();
        sequence.thenWaitUntil(() -> h.assertTrue(net.router.input > 0, "No generation reached the network"));
        sequence.thenExecuteFor(times.length, () -> {
            int i = sample[0]++;
            times[i] = System.nanoTime();
            h.assertTrue(net.router.input == 51_200 && net.router.output == 51_200
                    && net.buffer.getAmountAsLong() == 0, "Expected 51,200 FE/t at tick " + i
                    + ", received " + net.router.input + ", delivered " + net.router.output);
            for (var receiver : receivers) {
                if (receiver.energy().getAmountAsLong() != (i + 1) * 256L) {
                    h.fail("Unequal or missing delivery at " + receiver.getBlockPos() + " on tick " + i);
                }
            }
        }).thenExecute(() -> {
            for (var generator : generators) {
                h.assertTrue(generator.getItem(0).isEmpty() && generator.energy().getAmountAsLong() == 0
                        && generator.extensions().view().get("fuelRemaining").getAsLong() == 0,
                        "A generator retained stock after its full burn");
            }
            h.assertTrue(net.buffer.getAmountAsLong() == 0 && net.router.input == 0 && net.router.output == 0
                    && receivers.stream().mapToLong(r -> r.energy().getAmountAsLong()).sum() == 12_800_000L,
                    "The final 200-crystal balance was not exact");
            long end = System.nanoTime();
            for (int i = 0; i < times.length; i++) times[i] = (i + 1 == times.length ? end : times[i + 1]) - times[i];
            Arrays.sort(times);
            ReMatter.LOGGER.info("Quantum load: 200 generators (input limit {}), 200 receivers, 12,800,000 FE in 250 server ticks. "
                    + "GameTest tick intervals including checks (us): p50={}, p95={}, max={}",
                    inputLimit, times[124] / 1000, times[237] / 1000, times[249] / 1000);
        }).thenSucceed();
    }

    private static void budget(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel())) {
            var player = a.player();
            var net = QuantumNetworks.get(h.getLevel()).create(player.getUUID(), "Quota", 0, SecurityMode.PRIVATE);
            var base = h.absolutePos(new BlockPos(2, 3, 3));
            var source = mount(h, player, net, base, Mode.INPUT, 9, 10);
            var spare = mount(h, player, net, base.east(), Mode.INPUT, 13, 9);
            source.energy().set(19); // Ten FE remain after the connector's quota is spent.
            spare.energy().set(13);
            var full = mount(h, player, net, base.east(3), Mode.OUTPUT, 10, 4);
            full.energy().set(full.energyCapacity());
            var partial = mount(h, player, net, base.east(4), Mode.OUTPUT, 5, 3);
            var remainder = mount(h, player, net, base.east(5), Mode.OUTPUT, 4, 2);
            var last = mount(h, player, net, base.east(6), Mode.OUTPUT, 13, 1);
            try (var ignored = Transaction.openRoot()) {
                h.assertTrue(net.router.tick(h.getLevel(), null, 3) == 0, "Routing re-entered an external transaction");
            }
            // Two refusals at the full receiver and a partial acceptance from the first source.
            h.assertTrue(net.router.tick(h.getLevel(), null, 3) == 3 && source.energy().getAmountAsLong() == 14
                    && spare.energy().getAmountAsLong() == 13 && partial.energy().getAmountAsLong() == 5
                    && remainder.energy().getAmountAsLong() == 0 && last.energy().getAmountAsLong() == 0,
                    "A refusal retired a usable source or the attempt budget was exceeded");
            h.assertTrue(net.router.tick(h.getLevel(), null, 4) == 4 && source.energy().getAmountAsLong() == 10
                    && spare.energy().getAmountAsLong() == 0 && full.energy().getAmountAsLong() == full.energyCapacity()
                    && partial.energy().getAmountAsLong() == 5 && remainder.energy().getAmountAsLong() == 4
                    && last.energy().getAmountAsLong() == 13 && net.buffer.getAmountAsLong() == 0,
                    "Partial transfer lost FE, repeated a spent quota, or starved the final receiver");
            generatorQuota(h, player, base.south(3));
            mixedSources(h, player, base.south(6));
            h.succeed();
        }
    }

    private static void mixedSources(GameTestHelper h, ServerPlayer player, BlockPos base) {
        var net = QuantumNetworks.get(h.getLevel()).create(player.getUUID(), "Mixed", 0, SecurityMode.PRIVATE);
        var level = player.level();
        level.setBlockAndUpdate(base, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState());
        var cube = (EnergyCubeBlockEntity) Objects.requireNonNull(level.getBlockEntity(base));
        cube.placedBy(player);
        // The empty cube may be refilled externally, so it remains eligible for both consumers.
        attach(h, player, net, base, Mode.INPUT, 0, 5, Direction.NORTH);
        mount(h, player, net, base.east(), Mode.INPUT, 1, 4).energy().set(2);
        mount(h, player, net, base.east(2), Mode.INPUT, 1, 3).energy().set(2);
        var high = mount(h, player, net, base.east(4), Mode.OUTPUT, 1, 2);
        var low = mount(h, player, net, base.east(5), Mode.OUTPUT, 1, 1);
        h.assertTrue(net.router.tick(level, null, 4) == 4 && high.energy().getAmountAsLong() == 1
                && low.energy().getAmountAsLong() == 1,
                "A temporarily empty source prevented retirement of a spent lower-priority source");
    }

    private static void generatorQuota(GameTestHelper h, ServerPlayer player, BlockPos base) {
        var net = QuantumNetworks.get(h.getLevel()).create(player.getUUID(), "Native", 0, SecurityMode.PRIVATE);
        var first = mount(h, player, net, base, Mode.INPUT, 0, 4);
        var second = mount(h, player, net, base.east(), Mode.INPUT, 0, 3);
        first.energy().set(4_096);
        second.energy().set(1);
        var high = mount(h, player, net, base.east(3), Mode.OUTPUT, 2_048, 2);
        var low = mount(h, player, net, base.east(4), Mode.OUTPUT, 1, 1);
        h.assertTrue(net.router.tick(h.getLevel(), null, 2) == 2 && first.energy().getAmountAsLong() == 2_048
                && second.energy().getAmountAsLong() == 0 && high.energy().getAmountAsLong() == 2_048
                && low.energy().getAmountAsLong() == 1, "Exhausted generator output consumed the final attempt");
    }

    private static void rejoin(GameTestHelper h) {
        var home = h.getLevel();
        var nether = Objects.requireNonNull(home.getServer().getLevel(Level.NETHER));
        var base = new BlockPos(300_004, 160, 300_004);
        var chunk = ChunkPos.containing(base);
        var chunks = nether.getChunkSource();
        try (var a = MenuPacketCapture.connect(home); var b = MenuPacketCapture.connect(nether)) {
            var owner = a.player();
            h.setBlock(new BlockPos(2, 2, 2), ModContent.QUANTUM_CONTROLLER.get());
            var hub = h.getBlockEntity(new BlockPos(2, 2, 2), QuantumControllerBlockEntity.class);
            h.assertTrue(hub.interact(owner), "Missing control permission");
            var net = hub.createNetwork(owner, "Shared", 2, SecurityMode.PUBLIC);
            var source = mount(h, owner, net, h.absolutePos(new BlockPos(5, 3, 5)), Mode.INPUT, 1, 1);
            chunks.addTicketWithRadius(TicketType.PORTAL, chunk, 0);
            nether.getChunk(base);
            h.runBeforeTestEnd(() -> clean(nether, base));
            for (int i = 0; i < 8; i++) mount(h, b.player(), net, base.east(i), Mode.OUTPUT, 1, 0);
            source.energy().set(16);
            h.startSequence().thenExecuteAfter(8, () -> {
                checkReceivers(h, nether, base, 1);
                h.assertTrue(source.energy().getAmountAsLong() == 8 && net.buffer.getAmountAsLong() == 0,
                        "Expected exactly one fair rotation of eight loaded receivers");
                h.assertTrue(hub.configureNetwork(owner, net.id(), "Shared", 2, SecurityMode.PRIVATE),
                        "Owner could not revoke access");
                chunks.removeTicketWithRadius(TicketType.PORTAL, chunk, 0);
            }).thenWaitUntil(() -> h.assertTrue(chunks.getChunkNow(chunk.x(), chunk.z()) == null
                    && net.registry.links(net).size() == 1, "The Nether chunk did not detach"))
                    .thenExecuteAfter(10, () -> {
                        h.assertTrue(net.buffer.getAmountAsLong() == 8 && source.energy().getAmountAsLong() == 0
                                && chunks.getChunkNow(chunk.x(), chunk.z()) == null,
                                "The offline network spent FE or loaded the remote chunk");
                        chunks.addTicketWithRadius(TicketType.PORTAL, chunk, 0);
                        nether.getChunk(base);
                    })
                    .thenWaitUntil(() -> h.assertTrue(net.registry.links(net).size() == 9, "Missing reloaded connectors"))
                    .thenExecuteAfter(3, () -> {
                        checkReceivers(h, nether, base, 1);
                        h.assertTrue(net.buffer.getAmountAsLong() == 8, "Private access leaked during reload");
                        h.assertTrue(hub.configureNetwork(owner, net.id(), "Shared", 2, SecurityMode.PUBLIC),
                                "Owner could not restore access");
                    }).thenExecuteAfter(1, () -> {
                        checkReceivers(h, nether, base, 2);
                        h.assertTrue(net.buffer.getAmountAsLong() == 0, "Restored access did not settle the reserve");
                        clean(nether, base);
                        h.assertTrue(net.registry.links(net).size() == 1, "Ghost connectors survived removal");
                    }).thenSucceed();
        }
    }

    private static void checkReceivers(GameTestHelper h, ServerLevel level, BlockPos base, int expected) {
        for (int i = 0; i < 8; i++) {
            h.assertTrue(level.getBlockEntity(base.east(i)) instanceof MachineBlockEntity machine
                    && machine.energy().getAmountAsLong() == expected, "Unequal FE at remote receiver " + i);
        }
    }

    private static void clean(ServerLevel level, BlockPos base) {
        for (int i = 0; i < 8; i++) {
            level.setBlockAndUpdate(base.east(i).below(), Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(base.east(i), Blocks.AIR.defaultBlockState());
        }
        level.getChunkSource().removeTicketWithRadius(TicketType.PORTAL, ChunkPos.containing(base), 0);
    }
}
