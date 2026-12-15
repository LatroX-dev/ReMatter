package dev.latrox.rematter.content;

import java.util.ArrayList;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.transaction.Transaction;

@EventBusSubscriber(modid = "rematter")
public final class FluidPumpPathGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "pump_stops_at_severed_bridge", FluidPumpPathGameTests::severedBridge,
            "pump_rescans_alternate_flowing_path", FluidPumpPathGameTests::alternatePath,
            "pump_rolls_back_severed_placement", FluidPumpPathGameTests::placementCallback,
            "pump_bounds_stale_target_work", FluidPumpPathGameTests::staleTargets,
            "pump_checks_winding_channels_across_ticks", FluidPumpPathGameTests::windingChannel);
    private static final BlockPos ANCHOR = new BlockPos(1, 2, 1);
    private static final int QUIET = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("pump_path_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 120, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static FluidPumpBlockEntity pump(GameTestHelper h, BlockPos anchor) {
        var level = h.getLevel();
        BlockPos pos = h.absolutePos(anchor.above());
        level.setBlock(pos, ModContent.FLUID_PUMP.get().defaultBlockState(), QUIET);
        var pump = (FluidPumpBlockEntity) level.getBlockEntity(pos);
        pump.placedBy(h.makeMockPlayer(GameType.SURVIVAL), ItemStack.EMPTY);
        pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        try (var tx = Transaction.openRoot()) {
            pump.energyHandler(Direction.EAST).insert(4_000, tx);
            tx.commit();
        }
        return pump;
    }

    private static void ticks(GameTestHelper h, FluidPumpBlockEntity pump, int count) {
        for (int i = 0; i < count; i++) {
            pump.serverTick();
            h.assertTrue(pump.lastTickScanExpansions() <= FluidPumpBlockEntity.SCAN_BUDGET_PER_TICK,
                    "Exceeded the BFS expansion budget");
            h.assertTrue(pump.lastTickPathSteps() <= 4 * FluidPumpBlockEntity.PATH_SEGMENT_LENGTH,
                    "Exceeded the live path validation budget");
            h.assertTrue(pump.lastTickTargetPolls() <= FluidPumpBlockEntity.TARGET_BUDGET_PER_TICK,
                    "Exceeded the target polling budget");
        }
    }

    private static FluidPumpBlockEntity line(GameTestHelper h) {
        for (int i = 0; i < 4; i++) {
            h.getLevel().setBlock(h.absolutePos(ANCHOR.east(i)), Blocks.LAVA.defaultBlockState(), QUIET);
        }
        var pump = pump(h, ANCHOR);
        ticks(h, pump, pump.cycleTicks());
        h.assertTrue(pump.storedFluidAmount() == 1_000L
                        && h.getLevel().getBlockState(h.absolutePos(ANCHOR.east(3))).is(Blocks.COBBLESTONE),
                "The first cycle must drain the far end of the line");
        return pump;
    }

    private static void severedBridge(GameTestHelper h) {
        var pump = line(h);
        long energy = pump.energyStored();
        h.getLevel().setBlock(h.absolutePos(ANCHOR.east()), Blocks.STONE.defaultBlockState(), QUIET);
        ticks(h, pump, pump.cycleTicks());
        h.assertTrue(pump.energyStored() == energy && pump.storedFluidAmount() == 1_000L,
                "A disconnected source must not consume energy or produce a bucket");
        ticks(h, pump, 8);
        h.assertTrue(pump.storedFluidAmount() == 2_000L
                        && !h.getLevel().getFluidState(h.absolutePos(ANCHOR)).isSource()
                        && h.getLevel().getFluidState(h.absolutePos(ANCHOR.east(2))).isSource(),
                "The rescan must finish the near pool and leave the far pool intact");
        h.succeed();
    }

    private static void alternatePath(GameTestHelper h) {
        var pump = line(h);
        h.getLevel().setBlock(h.absolutePos(ANCHOR.east()), Blocks.STONE.defaultBlockState(), QUIET);
        for (int i = 0; i < 3; i++) {
            h.getLevel().setBlock(h.absolutePos(ANCHOR.south().east(i)),
                    Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, 1), QUIET);
        }
        ticks(h, pump, pump.cycleTicks() + 1);
        h.assertTrue(pump.storedFluidAmount() == 2_000L && h.getLevel().getFluidState(h.absolutePos(ANCHOR)).isSource()
                        && h.getLevel().getBlockState(h.absolutePos(ANCHOR.east(2))).is(Blocks.COBBLESTONE),
                "Rebuilding the tree must discover the flowing detour before sealing the intake");
        h.succeed();
    }

    private static void placementCallback(GameTestHelper h) {
        var pump = line(h);
        long energy = pump.energyStored();
        var target = h.absolutePos(ANCHOR.east(2));
        Consumer<BlockEvent.EntityPlaceEvent> cut = event -> {
            if (event.getPos().equals(target)) {
                h.getLevel().setBlock(h.absolutePos(ANCHOR.east()), Blocks.STONE.defaultBlockState(), QUIET);
            }
        };
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, cut);
        try {
            ticks(h, pump, pump.cycleTicks());
            h.assertTrue(h.getLevel().getBlockState(h.absolutePos(ANCHOR.east())).is(Blocks.STONE)
                            && h.getLevel().getFluidState(target).isSource()
                            && pump.storedFluidAmount() == 1_000L && pump.energyStored() == energy,
                    "A path severed by a placement callback must restore the source without booking FE or fluid");
        } finally {
            NeoForge.EVENT_BUS.unregister(cut);
        }
        h.succeed();
    }

    private static void staleTargets(GameTestHelper h) {
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                h.getLevel().setBlock(h.absolutePos(ANCHOR.offset(x, 0, z)), Blocks.LAVA.defaultBlockState(), QUIET);
            }
        }
        var pump = pump(h, ANCHOR);
        ticks(h, pump, pump.cycleTicks());
        h.assertTrue(pump.storedFluidAmount() == 1_000L, "Expected a primed target cache");
        for (int x = 0; x < 7; x++) {
            for (int z = 0; z < 7; z++) {
                if (x + z > 0) h.getLevel().setBlock(h.absolutePos(ANCHOR.offset(x, 0, z)), Blocks.STONE.defaultBlockState(), QUIET);
            }
        }
        ticks(h, pump, pump.cycleTicks());
        h.assertTrue(pump.lastTickTargetPolls() == FluidPumpBlockEntity.TARGET_BUDGET_PER_TICK
                        && pump.storedFluidAmount() == 1_000L,
                "A stale cache must yield before reaching the remaining anchor");
        ticks(h, pump, 4);
        h.assertTrue(pump.storedFluidAmount() == 2_000L, "Stale targets must not stall the pump");
        h.succeed();
    }

    private static void windingChannel(GameTestHelper h) {
        // Keep the entire fixture above the test structure within its own horizontal footprint.
        var level = h.getLevel();
        var path = new ArrayList<BlockPos>();
        for (int layer = 0; layer < 15; layer++) {
            var rows = new ArrayList<BlockPos>();
            for (int row = 0; row < 4; row++) {
                for (int i = 0; i < 8; i++) {
                    rows.add(new BlockPos(row % 2 == 0 ? i + 1 : 8 - i, 48 - 2 * layer, 1 + row * 2));
                }
                if (row < 3) rows.add(rows.getLast().south());
            }
            if (layer > 0) path.add(path.getLast().below());
            path.addAll(layer % 2 == 0 ? rows : rows.reversed());
        }
        h.assertTrue(path.size() > FluidPumpBlockEntity.PATH_SEGMENT_LENGTH, "Fixture must require more than one segment");
        BlockPos first = path.getFirst();
        try {
            for (BlockPos pos : path) level.setBlock(h.absolutePos(pos), Blocks.LAVA.defaultBlockState(), QUIET);
            level.setBlock(h.absolutePos(first.below()), Blocks.STONE.defaultBlockState(), QUIET);
            var pump = pump(h, first);
            ticks(h, pump, pump.cycleTicks() + 1);
            h.assertTrue(pump.storedFluidAmount() == 0 && pump.lastTickTargetPolls() == 1,
                    "A long path must pause for the next validation segment");
            pump.setPaused(true);
            ticks(h, pump, 1);
            pump.setPaused(false);
            ticks(h, pump, pump.cycleTicks());
            h.assertTrue(pump.storedFluidAmount() == 0 && pump.lastTickTargetPolls() == 1,
                    "Resuming a paused pump must recheck the first segment");
            ticks(h, pump, 1);
            h.assertTrue(pump.storedFluidAmount() == 1_000L
                            && level.getBlockState(h.absolutePos(path.getLast())).is(Blocks.COBBLESTONE)
                            && level.getFluidState(h.absolutePos(first)).isSource(),
                    "A winding path must drain from its far end without a new reach restriction");
        } finally {
            level.setBlock(h.absolutePos(first.above()), Blocks.AIR.defaultBlockState(), QUIET);
            level.setBlock(h.absolutePos(first.below()), Blocks.AIR.defaultBlockState(), QUIET);
            for (BlockPos pos : path) level.setBlock(h.absolutePos(pos), Blocks.AIR.defaultBlockState(), QUIET);
        }
        h.succeed();
    }
}
