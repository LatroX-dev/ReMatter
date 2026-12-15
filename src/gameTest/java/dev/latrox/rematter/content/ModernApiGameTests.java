package dev.latrox.rematter.content;

import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.WorldlyContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.Transaction;

@EventBusSubscriber(modid = "rematter")
public final class ModernApiGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "item_details_are_appended_once", ModernApiGameTests::tooltips,
            "energy_item_probes_follow_parent_transaction", ModernApiGameTests::energyProbes);

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void registerFunctions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, fn) -> helper.register(id(name), fn)));
    }

    @SubscribeEvent
    public static void registerTests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("modern_api_environment"));
        TESTS.forEach((name, fn) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(environment, id("empty"), 200, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    @SubscribeEvent
    public static void testEnergyItems(RegisterCapabilitiesEvent event) {
        // Charge room and a positive balance, but no permitted direction of transfer.
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) ->
                new ItemAccessEnergyHandler(access, DataComponents.REPAIR_COST, 100, 0, 0), Items.GOLDEN_SHOVEL);
    }

    private static void tooltips(GameTestHelper h) {
        var context = Item.TooltipContext.of(h.getLevel());
        var classes = new HashSet<Class<?>>();
        for (var item : BuiltInRegistries.ITEM) {
            if (!(item instanceof ItemDetails details)) continue;
            classes.add(item.getClass());
            var stack = item.getDefaultInstance();
            var display = stack.getOrDefault(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay.DEFAULT);
            for (var flag : List.of(TooltipFlag.NORMAL, TooltipFlag.ADVANCED)) {
                var expected = new ArrayList<Component>();
                details.appendDetails(stack, context, display, expected::add, flag);
                if (expected.isEmpty()) continue;
                var actual = stack.getTooltipLines(context, null, flag);
                int start = Collections.indexOfSubList(actual, expected);
                h.assertTrue(start > 0 && start == Collections.lastIndexOfSubList(actual, expected),
                        "Missing, reordered or repeated item details for " + BuiltInRegistries.ITEM.getKey(item));
            }
        }
        h.assertTrue(classes.size() >= 17, "Expected every item family to participate in tooltip registration");
        h.succeed();
    }

    private static void energyProbes(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var cubePos = new BlockPos(2, 2, 2);
        var padPos = new BlockPos(4, 2, 2);
        h.setBlock(cubePos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get());
        h.setBlock(padPos, ModContent.CHARGING_PAD.get());
        var cube = h.getBlockEntity(cubePos, EnergyCubeBlockEntity.class);
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        cube.placedBy(owner);
        pad.placedBy(owner, ItemStack.EMPTY);
        var discharge = Objects.requireNonNull(cube.sidedItems(Direction.UP));
        var output = Objects.requireNonNull(cube.sidedItems(Direction.NORTH));
        var charge = Objects.requireNonNull(pad.itemHandler(Direction.DOWN));
        var full = ItemResource.of(PortableEnergyCellItem.createCharged());
        var empty = ItemResource.of(new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
        var blockedStack = new ItemStack(Items.GOLDEN_SHOVEL);
        blockedStack.set(DataComponents.REPAIR_COST, 42);
        var blocked = ItemResource.of(blockedStack);
        int slot = cube.tier().chargingSlots();
        var wrappedCube = new WorldlyContainerWrapper(cube, Direction.UP);
        var wrappedPad = new WorldlyContainerWrapper(pad, Direction.DOWN);
        try (var root = Transaction.openRoot()) {
            try (var legacy = Transaction.open(root)) {
                h.assertTrue(wrappedCube.insert(slot, blocked, 1, legacy) == 0 && wrappedPad.insert(0, blocked, 1, legacy) == 0,
                        "Direct container access accepted a blocked item during a transaction");
                h.assertTrue(wrappedCube.insert(slot, full, 1, legacy) == 1 && wrappedPad.insert(0, empty, 1, legacy) == 1,
                        "Direct container access rejected a valid item during a transaction");
            }
            h.assertTrue(cube.getItem(slot).isEmpty() && pad.getItem(0).isEmpty(), "Aborted direct transfer changed a slot");
            try (var child = Transaction.open(root)) {
                h.assertTrue(discharge.insert(slot, blocked, 1, child) == 0 && charge.insert(0, blocked, 1, child) == 0,
                        "A capacity hint bypassed a blocked FE handler");
                h.assertTrue(discharge.insert(slot, empty, 1, child) == 0 && charge.insert(0, full, 1, child) == 0,
                        "An empty or full cell entered the wrong slot");
                h.assertTrue(discharge.insert(slot, full, 1, child) == 1 && charge.insert(0, empty, 1, child) == 1,
                        "Usable cells failed nested insertion");
                h.assertTrue(output.extract(slot, full, 1, child) == 0, "A loaded cell left the discharge slot");
                child.commit();
            }
            h.assertTrue(full.equals(discharge.getResource(slot)) && empty.equals(charge.getResource(0)),
                    "A probe modified the item or its energy");
        }
        h.assertTrue(cube.getItem(slot).isEmpty() && pad.getItem(0).isEmpty(), "Outer abort leaked a slot change");
        h.succeed();
    }
}
