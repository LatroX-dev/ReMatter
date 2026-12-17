package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.network.MachineActionPayload.Action;
import dev.latrox.rematter.research.LearningPath;
import dev.latrox.rematter.research.ResearchService;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Quantity requests use the same authoritative menu and production path as individual batches. */
@EventBusSubscriber(modid = "rematter")
public final class MachineBatchAmountGameTests {
    private static final String GLASS = "minecraft:glass";
    private static final BlockPos POS = new BlockPos(3, 2, 3);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "plant_batch_recovery", MachineBatchAmountGameTests::plantRecovery,
            "batch_amount_limits", MachineBatchAmountGameTests::limits,
            "batch_amount_pause", MachineBatchAmountGameTests::pause,
            "batch_amount_menu", MachineBatchAmountGameTests::menu,
            "batch_amount_requester", MachineBatchAmountGameTests::requester,
            "batch_amount_terminal", MachineBatchAmountGameTests::terminal,
            "batch_amount_pipe", MachineBatchAmountGameTests::multiStack,
            "batch_amount_production", MachineBatchAmountGameTests::production);

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, r -> TESTS.forEach((name, test) -> r.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("batch_amount_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), name.equals("batch_amount_pipe") ? 4_800 : 240,
                        0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MachineBlockEntity place(GameTestHelper h, ServerPlayer owner, BlockPos pos, MachineKind kind) {
        var block = ModContent.MACHINES.get(kind).get();
        h.setBlock(pos, block.defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var machine = h.getBlockEntity(pos, MachineBlockEntity.class);
        machine.placedBy(owner, ItemStack.EMPTY);
        return machine;
    }

    private record Open(MachineBlockEntity machine, MachineMenu menu, ServerPlayer user) {
        boolean add(int amount) {
            return menu.extendedAction(user, new MachineActionPayload(menu.containerId, Action.QUEUE_BATCHES, GLASS, amount));
        }
    }

    private static Open open(MachineBlockEntity machine, ServerPlayer user) {
        user.setPos(machine.getBlockPos().getCenter());
        var menu = new MachineMenu(7, user.getInventory(), machine);
        user.containerMenu = menu;
        return new Open(machine, menu, user);
    }

    private static Open synth(GameTestHelper h, ServerPlayer owner) {
        var open = open(place(h, owner, POS, MachineKind.SYNTHESIZER), owner);
        h.assertTrue(open.menu.selectRecipe(owner, GLASS), "Choose glass");
        return open;
    }

    private static void plantRecovery(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var owner = connection.player();
            var machine = place(h, owner, POS, MachineKind.DECOMPOSER);
            var drive = place(h, owner, POS.east(), MachineKind.DRIVE);
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            machine.energy().set(machine.energyCapacity());
            machine.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
            if (!machine.running()) machine.toggleRunning();
            var flowers = new ItemStack(Items.GOLDEN_DANDELION, 2);
            var stored = flowers.copy();
            var extra = new CompoundTag();
            extra.putString("owner_note", "preserve");
            stored.set(DataComponents.CUSTOM_DATA, CustomData.of(extra));
            h.assertTrue(machine.canPlaceItem(0, flowers) && !machine.canPlaceItem(0, stored),
                    "Only unmodified flowers may enter the Decomposer");
            machine.setItem(0, flowers);
            var fiber = SubstanceKey.of("rematter:cellulose", Phase.SOLID);
            var pigment = SubstanceKey.of("rematter:pigment", Phase.SOLID);
            h.startSequence().thenWaitUntil(() -> h.assertTrue(machine.getItem(0).isEmpty()
                    && drive.matterStore().contents().equals(Map.of(fiber, 400L, pigment, 800L)),
                    "Two golden dandelions must yield two plant portions without recovering gold")).thenSucceed();
        }
    }

    private static void limits(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            h.assertTrue(view.add(4_093) && view.machine.queuedBatchCount() == 4_093 && view.machine.running(), "Start 4093");
            h.assertFalse(view.add(4), "A request larger than the three remaining slots must fail");
            h.assertTrue(view.machine.queuedBatchCount() == 4_093 && view.add(3), "Overflow partially filled the queue");
            h.assertTrue(view.machine.queuedBatchCount() == 4_096 && !view.add(1), "Queue must stop at 4096");
            h.assertTrue(view.machine.cancelJob(view.user) && view.machine.toggleRepeat(view.user), "Enable repeat");
            h.assertTrue(!view.add(1) && view.machine.runState().repeat(), "Finite request displaced repeat");
            view.machine.toggleRunning(view.user);
            h.assertTrue(!view.add(1) && !view.machine.running() && view.machine.runState().repeat(), "Paused repeat");
        }
        h.succeed();
    }

    private static void pause(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            h.assertTrue(view.menu.clickMenuButton(view.user, 4) && view.machine.queuedBatchCount() == 1, "Make one");
            view.machine.toggleRunning(view.user);
            h.assertTrue(view.add(7) && !view.machine.running() && view.machine.queuedBatchCount() == 8,
                    "Appending to a paused queue must preserve the pause");
            view.machine.toggleRunning(view.user);
            h.assertTrue(view.add(2) && view.machine.running() && view.machine.queuedBatchCount() == 10, "Append while running");
            var before = view.machine.runState();
            for (long invalid : new long[]{0, -1, 4_087, 4_097, Long.MAX_VALUE}) {
                h.assertFalse(view.machine.queueBatches(view.user, GLASS, invalid), "Invalid server quantity " + invalid);
            }
            h.assertTrue(before.equals(view.machine.runState()), "Rejected amount changed the order");
        }
        h.succeed();
    }

    private static void menu(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            var user = view.user;
            h.assertFalse(view.menu.extendedAction(user, new MachineActionPayload(8, Action.QUEUE_BATCHES, GLASS, 2)),
                    "Wrong menu ID");
            h.assertTrue(view.menu.selectRecipe(user, "minecraft:diamond") && !view.add(2), "Stale selection");
            h.assertTrue(view.menu.selectRecipe(user, GLASS), "Restore glass");
            view.menu.setView(MachineMenu.View.CONFIGURATION);
            h.assertFalse(view.add(2), "Settings tab accepted an order");
            view.menu.setView(MachineMenu.View.MAIN);
            user.setPos(view.machine.getBlockPos().above(30).getCenter());
            h.assertFalse(view.add(2), "Out of reach");
            var incompatible = open(place(h, user, POS.east(), MachineKind.DECOMPOSER), user);
            h.assertFalse(view.add(2), "Closed menu accepted an order");
            h.assertFalse(incompatible.add(2), "Non-selectable machine accepted an order");
            h.assertTrue(view.machine.queuedBatchCount() == 0 && incompatible.machine.queuedBatchCount() == 0, "Invalid order mutated queue");
        }
        h.succeed();
    }

    private static void requester(GameTestHelper h) {
        try (var a = MenuPacketCapture.connect(h.getLevel()); var b = MenuPacketCapture.connect(h.getLevel())) {
            var owner = synth(h, a.player());
            var guest = open(owner.machine, b.player());
            h.assertTrue(guest.add(127), "Shared machine must accept a new authorized guest order");
            guest.machine.toggleRunning(guest.user);
            guest.machine.serverTick();
            h.assertTrue(!owner.add(1) && guest.add(2), "The paused order must stay bound to the requester");
            var saved = guest.machine.saveWithoutMetadata(h.getLevel().registryAccess());
            h.assertTrue(saved.getStringOr("batch_requester", "").equals(guest.user.getUUID().toString())
                    && saved.getIntOr("queued_batches", 0) == 129 && !saved.getBooleanOr("running", true), "Paused requester lost on save");
            h.assertTrue(owner.machine.setSecurityMode(owner.user, SecurityMode.PRIVATE), "Restrict the machine");
            h.assertTrue(!guest.add(1) && guest.machine.queuedBatchCount() == 129, "Revoked access changed the queue");
        }
        h.succeed();
    }

    private static void terminal(GameTestHelper h) {
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            var owner = view.user.getUUID();
            var plan = new TerminalBatchPlanner.PlanStep(TerminalBatchPlanner.StepKind.SYNTHESIS_ITEM,
                    MachineKind.SYNTHESIZER, GLASS, 3, 1L);
            var job = new TerminalJobCoordinator.ActiveJob(1, h.getLevel(), view.machine.getBlockPos(), owner, owner,
                    TerminalBatchPlanner.TargetKind.SYNTHESIS_ITEM, GLASS, "", 3, List.of(plan));
            var step = job.steps.getFirst();
            h.assertTrue(view.machine.dispatchTerminalBatches(step, 3), "Reserve synthesizer for a terminal job");
            h.assertTrue(!view.add(1) && view.machine.hasActiveTerminalStep() && step.worker == view.machine
                    && view.machine.queuedBatchCount() == 3, "Typed amount interrupted a terminal order");
            step.release();
        }
        h.succeed();
    }

    private static MachineBlockEntity prepareGlass(GameTestHelper h, Open view, long silica) {
        ResearchService.ledger(h.getLevel().getServer()).visit(view.user.getUUID(), h.getLevel().dimension().identifier().toString());
        h.assertTrue(ResearchService.learn(h.getLevel(), view.user.getUUID(), GLASS, LearningPath.ANALYSIS),
                "The production fixture must know the glass recipe");
        var drive = place(h, view.user, POS.east(), MachineKind.DRIVE);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var network = drive.matterNetwork(true);
        h.assertTrue(network.ready() && network.inventory().apply(Map.of(), Map.of(BuiltinChemistry.SILICA, silica)),
                "Supply silica through the connected Drive");
        network.markChanged();
        view.machine.energy().set(view.machine.energyCapacity());
        view.machine.setItem(2, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        return drive;
    }

    private static void multiStack(GameTestHelper h) {
        MachineBlockEntity machine, drive;
        var pipePos = POS.south();
        var chestPos = pipePos.south();
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            machine = view.machine;
            drive = prepareGlass(h, view, 66_000L);
            h.setBlock(chestPos, Blocks.CHEST.defaultBlockState());
            var block = ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get();
            h.setBlock(pipePos, block.defaultBlockState());
            block.setPlacedBy(h.getLevel(), h.absolutePos(pipePos), h.getBlockState(pipePos), view.user, new ItemStack(block));
            h.assertTrue(view.add(65), "Request more than a stack in one action");
        }
        var chest = h.getBlockEntity(chestPos, ChestBlockEntity.class);
        var pipe = h.getBlockEntity(pipePos, TransportPipeBlockEntity.class);
        // Let the real server tickers advance the machine, Drive throughput and pipe. Only supply FE.
        h.startSequence()
                .thenWaitUntil(() -> {
                    machine.energy().set(machine.energyCapacity());
                    h.assertTrue(machine.queuedBatchCount() == 1 && machine.running()
                            && machine.getItem(1).is(Items.GLASS) && machine.getItem(1).getCount() == 64,
                            "A full stack must leave one queued, got " + machine.queuedBatchCount()
                                    + ", output " + machine.getItem(1) + ", status " + machine.work().status
                                    + ", silica " + drive.matterStore().amount(BuiltinChemistry.SILICA));
                })
                .thenExecuteAfter(40, () -> {
                    h.assertTrue(machine.energy().getAmountAsInt() == machine.energyCapacity()
                            && drive.matterStore().amount(BuiltinChemistry.SILICA) == 2_000
                            && machine.queuedBatchCount() == 1 && chest.isEmpty(), "Blocked output consumed resources");
                    pipe.setSideOverride(Direction.NORTH, PipeSideOverride.EXTRACT);
                })
                .thenWaitUntil(() -> h.assertTrue(machine.queuedBatchCount() == 0 && !machine.running()
                        && machine.getItem(1).isEmpty() && chest.countItem(Items.GLASS) == 65
                        && drive.matterStore().amount(BuiltinChemistry.SILICA) == 1_000,
                        "The pipe must collect all 65 glass and leave one batch worth of silica"))
                .thenSucceed();
    }

    private static void production(GameTestHelper h) {
        MachineBlockEntity machine;
        try (var connection = MenuPacketCapture.connect(h.getLevel())) {
            var view = synth(h, connection.player());
            machine = view.machine;
            prepareGlass(h, view, 10_000L);
            h.assertTrue(view.add(3), "Request three batches in one action");
        }
        // The upgraded machine has enough energy for two glass. A shortage must preserve the third request.
        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue(machine.queuedBatchCount() == 1 && machine.running()
                        && machine.getItem(1).is(Items.GLASS) && machine.getItem(1).getCount() == 2
                        && machine.work().status.equals("insufficient_energy"), "Expected the last batch to wait for FE"))
                .thenExecute(() -> machine.energy().set(machine.energyCapacity()))
                .thenWaitUntil(() -> h.assertTrue(machine.queuedBatchCount() == 0 && !machine.running()
                        && machine.getItem(1).is(Items.GLASS) && machine.getItem(1).getCount() == 3,
                        "Expected exactly three glass after restoring power"))
                .thenSucceed();
    }
}
