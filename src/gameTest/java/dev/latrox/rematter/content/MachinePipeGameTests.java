package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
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
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Place fresh machines through their normal placement hooks and exercise actual pipe transfers. */
@EventBusSubscriber(modid = "rematter")
public final class MachinePipeGameTests {
    private static final BlockPos MACHINE = new BlockPos(4, 2, 3);
    private static final BlockPos PIPE = MACHINE.south();
    private static final BlockPos STORE = PIPE.south();
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "decomposer_basic", h -> feed(h, MachineKind.DECOMPOSER, PipeTier.BASIC),
            "decomposer_reinforced", h -> feed(h, MachineKind.DECOMPOSER, PipeTier.REINFORCED),
            "decomposer_resonant", h -> feed(h, MachineKind.DECOMPOSER, PipeTier.RESONANT),
            "decomposer_primal", h -> feed(h, MachineKind.DECOMPOSER, PipeTier.PRIMAL),
            "analyzer", h -> feed(h, MachineKind.ANALYZER, PipeTier.BASIC),
            "synthesizer", MachinePipeGameTests::synthesizer,
            "switches", MachinePipeGameTests::switches,
            "sides", MachinePipeGameTests::sides,
            "fluid", MachinePipeGameTests::fluid,
            "gas", MachinePipeGameTests::gas);

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", "machine_pipe_" + path);
    }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("environment"));
        var template = Identifier.fromNamespaceAndPath("rematter_tests", "empty");
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, template, 100, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MachineBlockEntity machine(GameTestHelper h, Player owner, MachineKind kind) {
        var block = ModContent.MACHINES.get(kind).get();
        h.setBlock(MACHINE, block.defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        block.setPlacedBy(h.getLevel(), h.absolutePos(MACHINE), h.getBlockState(MACHINE), owner, new ItemStack(block));
        var machine = h.getBlockEntity(MACHINE, MachineBlockEntity.class);
        h.assertTrue(machine.automation(), kind + " must accept pipes on first placement");
        h.assertTrue(machine.networkJobs() == kind.supportsNetworkJobs(), kind + " has the wrong network job default");
        h.assertTrue(!machine.autoEject(), kind + " enabled auto-eject without explicit configuration");
        return machine;
    }

    private static TransportPipeBlockEntity pipe(GameTestHelper h, Player owner, BlockPos pos,
                                                  PipeMedium medium, PipeTier tier) {
        var block = switch (medium) {
            case ITEM -> ModContent.ITEM_PIPES.get(tier).get();
            case FLUID -> ModContent.FLUID_PIPES.get(tier).get();
            case GAS -> ModContent.GAS_PIPES.get(tier).get();
        };
        h.setBlock(pos, block.defaultBlockState());
        block.setPlacedBy(h.getLevel(), h.absolutePos(pos), h.getBlockState(pos), owner, new ItemStack(block));
        return h.getBlockEntity(pos, TransportPipeBlockEntity.class);
    }

    /** Do not refresh the pipe here. A missing notification must fail before the periodic repair tick. */
    private static void arm(GameTestHelper h, TransportPipeBlockEntity pipe, Direction side, PipeConnectionMode expected) {
        var state = h.getLevel().getBlockState(pipe.getBlockPos());
        String context = pipe.tier() + " " + pipe.medium() + " " + side + " expected " + expected;
        h.assertTrue(pipe.modeOn(side) == expected, context + " but server has " + pipe.modeOn(side));
        h.assertTrue(TransportPipeBlock.isConnected(state, side) == expected.isConnected(), context + " block state");
        var registries = h.getLevel().registryAccess();
        var mirror = new TransportPipeBlockEntity(pipe.getBlockPos(), state.getBlock().defaultBlockState());
        mirror.handleUpdateTag(TagValueInput.create(ProblemReporter.DISCARDING, registries, pipe.getUpdateTag(registries)));
        int packed = mirror.getModelData().get(TransportPipeBlockEntity.SIDES_DATA);
        h.assertTrue(mirror.modeOn(side) == expected && packed == pipe.packedModes()
                && TransportPipeBlockEntity.unpackMode(packed, side) == expected, context + " model data");
    }

    private record Line(MachineBlockEntity machine, TransportPipeBlockEntity pipe, ChestBlockEntity chest) {}

    private static Line line(GameTestHelper h, MachineKind kind, PipeTier tier) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var machine = machine(h, owner, kind);
        h.setBlock(STORE, Blocks.CHEST.defaultBlockState());
        var pipe = pipe(h, owner, PIPE, PipeMedium.ITEM, tier);
        arm(h, pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        arm(h, pipe, Direction.SOUTH, PipeConnectionMode.NORMAL);
        return new Line(machine, pipe, h.getBlockEntity(STORE, ChestBlockEntity.class));
    }

    private static void feed(GameTestHelper h, MachineKind kind, PipeTier tier) {
        var line = line(h, kind, tier);
        h.assertTrue(line.machine.portMode(Direction.SOUTH) == MachinePortMode.AUTOMATIC, "Expected automatic back port");
        line.chest.setItem(0, new ItemStack(Items.SAND, 64));
        line.pipe.setSideOverride(Direction.SOUTH, PipeSideOverride.EXTRACT);
        arm(h, line.pipe, Direction.SOUTH, PipeConnectionMode.EXTRACT);
        h.assertTrue(PipeNetwork.tickItemExtract(h.getLevel(), line.pipe), "Chest could not feed " + kind);
        int batch = tier.itemBatchSize();
        var input = line.machine.getItem(0);
        h.assertTrue(input.is(Items.SAND) && input.getCount() == batch && line.chest.getItem(0).getCount() == 64 - batch,
                tier + " failed to transfer exactly " + batch + " sand into " + kind);
        h.succeed();
    }

    private static void synthesizer(GameTestHelper h) {
        var line = line(h, MachineKind.SYNTHESIZER, PipeTier.BASIC);
        line.machine.setItem(1, new ItemStack(Items.SAND, 3));
        line.pipe.setSideOverride(Direction.NORTH, PipeSideOverride.EXTRACT);
        arm(h, line.pipe, Direction.NORTH, PipeConnectionMode.EXTRACT);
        h.assertTrue(PipeNetwork.tickItemExtract(h.getLevel(), line.pipe) && line.machine.getItem(1).isEmpty()
                && line.chest.getItem(0).is(Items.SAND) && line.chest.getItem(0).getCount() == 3,
                "The pipe must extract the finished stack without enabling auto-eject");
        h.succeed();
    }

    private static void switches(GameTestHelper h) {
        var line = line(h, MachineKind.DECOMPOSER, PipeTier.BASIC);
        var machine = line.machine;
        line.pipe.setSideOverride(Direction.SOUTH, PipeSideOverride.EXTRACT);
        line.chest.setItem(0, new ItemStack(Items.SAND, 2));
        machine.toggleAutomation();
        h.assertTrue(!machine.automation() && machine.networkJobs(), "Pipes and network jobs must switch independently");
        arm(h, line.pipe, Direction.NORTH, PipeConnectionMode.NONE);
        h.assertTrue(!PipeNetwork.tickItemExtract(h.getLevel(), line.pipe) && line.chest.getItem(0).getCount() == 2
                && machine.getItem(0).isEmpty(), "Automation off must block a pending transfer");
        machine.toggleAutomation();
        arm(h, line.pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        h.assertTrue(machine.toggleNetworkJobs() && !machine.networkJobs() && machine.automation(), "Disable orders only");
        arm(h, line.pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        h.assertTrue(PipeNetwork.tickItemExtract(h.getLevel(), line.pipe) && machine.getItem(0).getCount() == 2,
                "Disabling network jobs interrupted pipe insertion");
        line.chest.setItem(0, new ItemStack(Items.SAND));
        h.assertTrue(machine.toggleNetworkJobs() && machine.networkJobs() && machine.automation(), "Enable orders only");
        arm(h, line.pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        h.assertTrue(PipeNetwork.tickItemExtract(h.getLevel(), line.pipe) && machine.getItem(0).getCount() == 3
                && line.chest.getItem(0).isEmpty(), "An idle worker must accept pipe input with orders enabled");
        h.assertFalse(machine.acceptsNetworkWork(), "A worker with pipe input must keep its own materials");
        var registries = h.getLevel().registryAccess();
        for (boolean pipes : new boolean[]{true, false}) {
            if (machine.automation() != pipes) machine.toggleAutomation();
            for (boolean orders : new boolean[]{false, true}) {
                if (machine.networkJobs() != orders) machine.toggleNetworkJobs();
                var saved = machine.saveCustomOnly(registries);
                var restored = new MachineBlockEntity(machine.getBlockPos(), machine.getBlockState());
                restored.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, registries, saved));
                h.assertTrue(!restored.hasUnsupportedData() && restored.automation() == pipes
                        && restored.networkJobs() == orders && restored.getItem(0).getCount() == 3,
                        "Loading must preserve both automation choices and all three items");
            }
        }
        h.succeed();
    }

    private static void sides(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var machine = machine(h, owner, MachineKind.DECOMPOSER);
        for (var side : Direction.values()) {
            var adjacent = pipe(h, owner, MACHINE.relative(side), PipeMedium.ITEM, PipeTier.BASIC);
            boolean closed = side == Direction.NORTH || side == Direction.UP;
            arm(h, adjacent, side.getOpposite(), closed ? PipeConnectionMode.NONE : PipeConnectionMode.NORMAL);
        }
        var back = h.getBlockEntity(PIPE, TransportPipeBlockEntity.class);
        h.setBlock(STORE, Blocks.CHEST.defaultBlockState());
        back.setSideOverride(Direction.SOUTH, PipeSideOverride.EXTRACT);
        var chest = h.getBlockEntity(STORE, ChestBlockEntity.class);
        chest.setItem(0, new ItemStack(Items.SAND));
        port(h, machine, MachinePortMode.POWER);
        arm(h, back, Direction.NORTH, PipeConnectionMode.NONE);
        h.assertTrue(!PipeNetwork.tickItemExtract(h.getLevel(), back), "A power port accepted items");
        port(h, machine, MachinePortMode.ITEM_INPUT);
        arm(h, back, Direction.NORTH, PipeConnectionMode.NORMAL);
        h.assertTrue(PipeNetwork.tickItemExtract(h.getLevel(), back) && chest.getItem(0).isEmpty()
                && machine.getItem(0).is(Items.SAND), "The reconfigured input did not accept sand");
        port(h, machine, MachinePortMode.DISABLED);
        arm(h, back, Direction.NORTH, PipeConnectionMode.NONE);
        h.succeed();
    }

    private static void port(GameTestHelper h, MachineBlockEntity machine, MachinePortMode target) {
        for (int i = 0; i < MachinePortMode.values().length && machine.portMode(Direction.SOUTH) != target; i++) {
            h.assertTrue(machine.cyclePort(MachinePortMode.Side.BACK), "Could not cycle the back port");
        }
        h.assertTrue(machine.portMode(Direction.SOUTH) == target, "Could not select " + target);
    }

    private static ChemicalTankBlockEntity tank(GameTestHelper h, Player owner) {
        var block = ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get();
        h.setBlock(STORE, block.defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.EAST));
        block.setPlacedBy(h.getLevel(), h.absolutePos(STORE), h.getBlockState(STORE), owner, new ItemStack(block));
        return h.getBlockEntity(STORE, ChemicalTankBlockEntity.class);
    }

    private static void fluid(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var decomposer = machine(h, owner, MachineKind.DECOMPOSER);
        var tank = tank(h, owner);
        var water = FluidResource.of(Fluids.WATER);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tank.internalFluidBridge().insert(0, water, 1500, tx) == 1500, "Fill source tank");
            tx.commit();
        }
        var pipe = pipe(h, owner, PIPE, PipeMedium.FLUID, PipeTier.BASIC);
        arm(h, pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        pipe.setSideOverride(Direction.SOUTH, PipeSideOverride.EXTRACT);
        h.assertTrue(PipeNetwork.tickFluidExtract(h.getLevel(), pipe) && tank.storedAmount() == 500
                && decomposer.fluidTank().getResource(0).equals(water) && decomposer.fluidTank().getAmountAsLong(0) == 1000,
                "Fresh Decomposer did not accept one bucket of water");
        h.succeed();
    }

    private static void gas(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var drive = machine(h, owner, MachineKind.DRIVE);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var hydrogen = BuiltinChemistry.HYDROGEN;
        h.assertTrue(drive.matterStore().apply(Map.of(), Map.of(hydrogen, 1500L)), "Fill the drive");
        var tank = tank(h, owner);
        var pipe = pipe(h, owner, PIPE, PipeMedium.GAS, PipeTier.BASIC);
        arm(h, pipe, Direction.NORTH, PipeConnectionMode.NORMAL);
        pipe.setSideOverride(Direction.NORTH, PipeSideOverride.EXTRACT);
        h.assertTrue(PipeNetwork.tickGasExtract(h.getLevel(), pipe) && drive.matterStore().amount(hydrogen) == 500
                && tank.storedAmount() == 1000 && hydrogen.equals(tank.storedSubstance()),
                "Fresh Drive did not supply the gas pipe");
        h.succeed();
    }
}
