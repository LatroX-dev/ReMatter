package dev.latrox.rematter.content;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.ItemStacksResourceHandler;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Live routing regressions registered with PipesAndTanksGameTests. */
final class PipeRoutingGameTests {
    private PipeRoutingGameTests() {}

    private record Storage(ItemStacksResourceHandler items, FluidStacksResourceHandler fluids) {
        Storage(int slots) {
            this(new ItemStacksResourceHandler(slots), new FluidStacksResourceHandler(slots, 1_000));
        }
    }

    private record PipePair(Storage source, Storage sink, TransportPipeBlockEntity itemPipe,
                            TransportPipeBlockEntity fluidPipe) {}

    private static final Map<BlockPos, Storage> STORAGE = new ConcurrentHashMap<>();

    static void registerTestStorage(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Item.BLOCK, (level, pos, state, be, side) -> {
            var storage = STORAGE.get(pos);
            return storage == null ? null : storage.items();
        }, Blocks.POLISHED_ANDESITE);
        event.registerBlock(Capabilities.Fluid.BLOCK, (level, pos, state, be, side) -> {
            var storage = STORAGE.get(pos);
            return storage == null ? null : storage.fluids();
        }, Blocks.POLISHED_ANDESITE);
    }

    // Both pipes connect the same two external stores, each with a separate inventory and tank bank.
    private static void withPipePair(GameTestHelper h, int sourceSlots, Consumer<PipePair> check) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var from = new BlockPos(3, 2, 3);
        var to = from.east().south();
        var source = new Storage(sourceSlots);
        var sink = new Storage(2);
        STORAGE.put(h.absolutePos(from).immutable(), source);
        STORAGE.put(h.absolutePos(to).immutable(), sink);
        try {
            h.setBlock(from, Blocks.POLISHED_ANDESITE);
            h.setBlock(to, Blocks.POLISHED_ANDESITE);
            var items = pipe(h, owner, from.east(), PipeMedium.ITEM);
            var fluids = pipe(h, owner, from.south(), PipeMedium.FLUID);
            items.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
            fluids.setSideOverride(Direction.NORTH, PipeSideOverride.EXTRACT);
            check.accept(new PipePair(source, sink, items, fluids));
        } finally {
            for (var pos : List.of(from, to)) {
                var absolute = h.absolutePos(pos);
                STORAGE.remove(absolute);
                h.getLevel().invalidateCapabilities(absolute);
            }
        }
        h.succeed();
    }

    static void twoAcceptedTypes(GameTestHelper h) {
        withPipePair(h, 2, pair -> {
            var level = h.getLevel();
            var iron = ItemResource.of(Items.IRON_INGOT);
            var gold = ItemResource.of(Items.GOLD_INGOT);
            var water = FluidResource.of(Fluids.WATER);
            var lava = FluidResource.of(Fluids.LAVA);
            var source = pair.source();
            var sink = pair.sink();
            source.items().set(0, iron, 1);
            source.items().set(1, gold, 2);
            source.fluids().set(0, water, 200);
            source.fluids().set(1, lava, 300);

            h.assertTrue(PipeNetwork.tickItemExtract(level, pair.itemPipe()), "Expected item extraction");
            h.assertTrue(source.items().getAmountAsLong(0) == 0 && source.items().getAmountAsLong(1) == 0
                    && sink.items().getResource(0).equals(iron) && sink.items().getAmountAsLong(0) == 1
                    && sink.items().getResource(1).equals(gold) && sink.items().getAmountAsLong(1) == 2
                    && pair.itemPipe().remainingBudget(level.getGameTime()) == 1,
                    "Both item types must move in one pass and share the four-item budget");
            h.assertTrue(PipeNetwork.tickFluidExtract(level, pair.fluidPipe()), "Expected fluid extraction");
            h.assertTrue(source.fluids().getAmountAsLong(0) == 0 && source.fluids().getAmountAsLong(1) == 300
                    && sink.fluids().getResource(0).equals(water) && sink.fluids().getAmountAsLong(0) == 200
                    && sink.fluids().getAmountAsLong(1) == 0 && pair.fluidPipe().remainingBudget(level.getGameTime()) == 800,
                    "Only water may move from this face even with room and budget for lava");
            try (var sim = Transaction.openRoot()) {
                h.assertTrue(sink.fluids().insert(lava, 300, sim) == 300, "The second tank must accept lava");
            }
        });
    }

    static void slotWindow(GameTestHelper h) {
        withPipePair(h, 65, pair -> {
            var level = h.getLevel();
            var iron = ItemResource.of(Items.IRON_INGOT);
            var gold = ItemResource.of(Items.GOLD_INGOT);
            var water = FluidResource.of(Fluids.WATER);
            var source = pair.source();
            var sink = pair.sink();
            source.items().set(63, iron, 1);
            source.items().set(64, gold, 1);
            source.fluids().set(64, water, 200);

            h.assertTrue(PipeNetwork.tickItemExtract(level, pair.itemPipe())
                    && sink.items().getResource(0).equals(iron) && sink.items().getAmountAsLong(0) == 1
                    && source.items().getAmountAsLong(64) == 1 && sink.items().getAmountAsLong(1) == 0,
                    "The first item scan must include slot 64 and stop before slot 65");
            h.assertFalse(PipeNetwork.tickFluidExtract(level, pair.fluidPipe()), "Slot 65 is outside the first scan");
            h.assertTrue(pair.fluidPipe().extractCandidateOffset(Direction.NORTH) == 64
                    && pair.fluidPipe().remainingBudget(level.getGameTime()) == 1_000,
                    "An empty window must advance by 64 slots without spending throughput");
            h.assertTrue(PipeNetwork.tickItemExtract(level, pair.itemPipe())
                    && source.items().getAmountAsLong(64) == 0 && sink.items().getResource(1).equals(gold)
                    && sink.items().getAmountAsLong(1) == 1, "The next item scan must reach slot 65");
            h.assertTrue(PipeNetwork.tickFluidExtract(level, pair.fluidPipe())
                    && source.fluids().getAmountAsLong(64) == 0 && sink.fluids().getResource(0).equals(water)
                    && sink.fluids().getAmountAsLong(0) == 200, "The next fluid scan must reach slot 65");
        });
    }

    private static TransportPipeBlockEntity pipe(GameTestHelper h, Player owner, BlockPos pos, PipeMedium medium) {
        var pipes = medium == PipeMedium.FLUID ? ModContent.FLUID_PIPES : ModContent.ITEM_PIPES;
        h.setBlock(pos, pipes.get(PipeTier.BASIC).get());
        var pipe = h.getBlockEntity(pos, TransportPipeBlockEntity.class);
        pipe.placedBy(owner);
        return pipe;
    }

    private static MachineBlockEntity machine(GameTestHelper h, Player owner, BlockPos pos, MachineKind kind) {
        h.setBlock(pos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var machine = h.getBlockEntity(pos, MachineBlockEntity.class);
        machine.placedBy(owner, ItemStack.EMPTY);
        if (!machine.automation()) machine.toggleAutomation();
        return machine;
    }

    static void compactMachineLoop(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var source = new BlockPos(3, 2, 3);
        var machine = machine(h, owner, source, MachineKind.DECOMPOSER);
        var start = pipe(h, owner, source.east(), PipeMedium.FLUID);
        pipe(h, owner, source.east().south(), PipeMedium.FLUID);
        pipe(h, owner, source.south(), PipeMedium.FLUID);
        checkLoop(h, owner, machine, source, start, source.south(2));
    }

    static void controllerLoop(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var origin = new BlockPos(2, 2, 2);
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 3; z++) {
                    if (x == 1 && z == 1 && y != 0 && y != 3) continue;
                    boolean edge = y == 0 || y == 3 || (x != 1 && z != 1);
                    h.setBlock(origin.offset(x, y, z), edge ? ModContent.REACTOR_CASING.get() : ModContent.REACTOR_GLASS.get());
                }
            }
        }
        var controller = machine(h, owner, origin.offset(1, 1, 0), MachineKind.INDUSTRIAL_DECOMPOSER);
        h.setBlock(origin.offset(1, 1, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.FIELD_COIL).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, false));
        h.setBlock(origin.offset(1, 2, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTION_CHAMBER).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, true));
        BlockPos port = origin.offset(2, 1, 1);
        h.setBlock(port, ModContent.MACHINE_PORT.get());
        h.setBlock(port.above(), ModContent.MACHINE_PORT.get());
        for (var pos : List.of(port, port.above())) {
            var be = h.getBlockEntity(pos, MachinePortBlockEntity.class);
            be.refreshNow();
            h.assertTrue(be.controller(Direction.EAST) == controller, "Both ports must share the formed controller");
        }
        var start = pipe(h, owner, port.east(), PipeMedium.FLUID);
        pipe(h, owner, port.east().above(), PipeMedium.FLUID);
        checkLoop(h, owner, controller, port, start, port.east().above().south());
    }

    private static void checkLoop(GameTestHelper h, Player owner, MachineBlockEntity source, BlockPos output,
                                  TransportPipeBlockEntity start, BlockPos destination) {
        var level = h.getLevel();
        var context = new PipeNetwork.AccessContext(owner.getUUID(), SecurityMode.PUBLIC);
        var water = FluidResource.of(Fluids.WATER);
        var tank = source.fluidTank();
        long tick = level.getGameTime();
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tank.insert(0, water, 2_000, tx) == 2_000, "Expected 2 buckets at source");
            tx.commit();
        }
        start.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        h.assertFalse(PipeNetwork.tickFluidExtract(level, start), "Second input must not consume the source's output");
        h.assertTrue(PipeNetwork.pushFluidAutoEject(level, h.absolutePos(output), Direction.EAST, context,
                tank, 0, water, 1_000) == 0, "Auto-eject must not report a transfer back into the same tank");
        h.assertTrue(start.remainingBudget(tick) == 1_000 && tank.getAmountAsLong(0) == 2_000,
                "A loop must spend neither fluid nor throughput");

        h.setBlock(destination, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.EAST));
        var receiver = h.getBlockEntity(destination, ChemicalTankBlockEntity.class);
        receiver.placedBy(owner, ItemStack.EMPTY);
        var sink = receiver.internalFluidBridge();
        try (var tx = Transaction.openRoot()) {
            int accepted = PipeNetwork.pushFluidTransactional(level, start.getBlockPos(), Direction.WEST, context, water, 1_000, tx);
            h.assertTrue(accepted == 1_000 && sink.getAmountAsLong(0) == 1_000 && start.remainingBudget(tick) == 0,
                    "The independent destination must consume exactly one shared budget");
        }
        h.assertTrue(sink.getAmountAsLong(0) == 0 && start.remainingBudget(tick) == 1_000,
                "A simulation must restore storage and budget");
        h.assertTrue(PipeNetwork.tickFluidExtract(level, start), "Extraction must reach the independent destination");
        h.assertTrue(tank.getAmountAsLong(0) == 1_000 && sink.getAmountAsLong(0) == 1_000
                && start.remainingBudget(tick) == 0, "Only the independent tank should receive a bucket");
        h.succeed();
    }

    static void blockedGrid(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var origin = new BlockPos(2, 2, 2);
        var stone = ItemResource.of(Items.STONE);
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                var pos = origin.offset(x, 0, z);
                pipe(h, owner, pos, PipeMedium.ITEM);
                h.setBlock(pos.above(), ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get());
                var bin = h.getBlockEntity(pos.above(), StorageBinBlockEntity.class);
                bin.placedBy(owner, ItemStack.EMPTY);
                try (var tx = Transaction.openRoot()) {
                    h.assertTrue(bin.insertInternal(stone, bin.capacity(), tx) == bin.capacity(), "Failed to fill grid bin");
                    tx.commit();
                }
            }
        }
        h.setBlock(origin.west(), Blocks.CHEST);
        var chest = h.getBlockEntity(origin.west(), ChestBlockEntity.class);
        var inputs = List.of(Items.IRON_INGOT, Items.GOLD_INGOT, Items.COAL, Items.COPPER_INGOT,
                Items.REDSTONE, Items.QUARTZ, Items.LAPIS_LAZULI, Items.CLAY_BALL, Items.BRICK, Items.STICK,
                Items.PAPER, Items.SAND, Items.GRAVEL, Items.FLINT, Items.DIAMOND, Items.EMERALD);
        for (int i = 0; i < inputs.size(); i++) chest.setItem(i, new ItemStack(inputs.get(i), 8));
        var start = h.getBlockEntity(origin, TransportPipeBlockEntity.class);
        start.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        var context = new PipeNetwork.AccessContext(owner.getUUID(), SecurityMode.PUBLIC);
        var iron = Identifier.withDefaultNamespace("iron_ingot");
        var gold = Identifier.withDefaultNamespace("gold_ingot");
        var search = new PipeRouting(level, start.getBlockPos(), Direction.WEST, PipeMedium.ITEM, context,
                chest.getBlockPos(), Direction.EAST);
        var targets = search.receivers(iron, null);
        h.assertTrue(targets.size() == 64 && search.receivers(gold, null) == targets,
                "Unfiltered probes should share a single traversal across all 64 receivers");
        h.assertFalse(PipeNetwork.tickItemExtract(level, start), "Full bins must reject all 16 item types");
        h.assertTrue(start.remainingBudget(level.getGameTime()) == 4, "No budget should have been consumed");
        for (int i = 0; i < inputs.size(); i++) h.assertTrue(chest.getItem(i).getCount() == 8, "Unexpected extraction");

        var far = origin.offset(7, 0, 7);
        var end = h.getBlockEntity(far, TransportPipeBlockEntity.class);
        var last = h.getBlockEntity(far.above(), StorageBinBlockEntity.class);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(last.extractInternal(stone, last.capacity(), tx) == last.capacity(), "Failed to open destination");
            tx.commit();
        }
        var onlyGold = new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 4, RedstoneMode.IGNORED, true, List.of(gold));
        h.assertTrue(end.setConnectorConfig(owner, Direction.UP, PipeSideOverride.INSERT, onlyGold), "Cannot set filter");
        var filtered = new PipeRouting(level, start.getBlockPos(), Direction.WEST, PipeMedium.ITEM, context,
                chest.getBlockPos(), Direction.EAST);
        h.assertTrue(filtered.receivers(iron, null).size() == 63 && filtered.receivers(gold, null).size() == 64,
                "A rejected item must not hide a matching destination from the next candidate");
        var routes = PipeNetwork.findReceivers(level, start.getBlockPos(), Direction.WEST, PipeMedium.ITEM, context,
                chest.getBlockPos(), Direction.EAST, gold, null);
        var path = routes.getFirst();
        h.assertTrue(path.endpointPos().equals(last.getBlockPos()) && path.pipes().size() == 15
                && path.pipeHops().getLast().hopIndex() == 14 && path.pipeHops().getLast().toDir() == Direction.UP,
                "Detailed route should show the highest priority target and the correct final hop");
        h.assertTrue(PipeNetwork.tickItemExtract(level, start), "A newly available receiver must be discovered");
        h.assertTrue(last.storedCount() == 4 && last.storedItem().equals(ItemResource.of(Items.GOLD_INGOT))
                && chest.getItem(0).getCount() == 8 && chest.getItem(1).getCount() == 4,
                "Only the matching item may consume the Basic pipe's budget");
        for (var conduit : path.pipes()) {
            h.assertTrue(conduit.remainingBudget(level.getGameTime()) == 0, "Every hop must reserve the same four items");
        }
        h.succeed();
    }
}
