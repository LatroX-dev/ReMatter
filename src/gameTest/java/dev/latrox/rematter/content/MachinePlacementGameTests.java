package dev.latrox.rematter.content;

import java.util.Collections;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Exercise the menu without a server-side machine, as on a client receiving snapshots. */
@EventBusSubscriber(modid = "rematter")
public final class MachinePlacementGameTests {
    private static final Identifier TEST = id("menu_upgrade_placement_from_snapshot");

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(TEST, MachinePlacementGameTests::placement));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("machine_placement_environment"));
        event.registerTest(TEST, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST),
                new TestData<>(environment, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2)));
    }

    private static void placement(GameTestHelper helper) {
        var menu = new MachineMenu(7, helper.makeMockPlayer(GameType.SURVIVAL).getInventory());
        var upgrades = List.of(ModContent.SPEED_UPGRADE, ModContent.EFFICIENCY_UPGRADE,
                ModContent.PARALLEL_UPGRADE, ModContent.PRESSURE_MODULE, ModContent.EXTRACTION_FOCUS_UPGRADE,
                ModContent.ENRICHMENT_UPGRADE, ModContent.MASS_COMPRESSION_UPGRADE, ModContent.ANCHOR_UPGRADE);
        var slots = List.of(MachineCellAccess.SPEED_SLOT, MachineCellAccess.EFFICIENCY_SLOT,
                MachineCellAccess.PARALLEL_SLOT, MachineCellAccess.MASS_COMPRESSION_SLOT, MachineCellAccess.ANCHOR_SLOT);
        menu.acceptSnapshot(snapshot(6, MachineKind.DECOMPOSER));
        helper.assertTrue(!menu.slots.get(MachineCellAccess.PRESSURE_SLOT)
                .mayPlace(new ItemStack(ModContent.ENRICHMENT_UPGRADE.get())), "Must reject a snapshot from another menu");
        for (var kind : MachineKind.values()) {
            menu.acceptSnapshot(snapshot(menu.containerId, kind));
            var machine = new MachineBlockEntity(BlockPos.ZERO, ModContent.MACHINES.get(kind).get().defaultBlockState());
            for (var upgrade : upgrades) {
                var stack = new ItemStack(upgrade.get());
                for (int slot : slots) {
                    boolean expected = machine.canPlaceItem(slot, stack);
                    helper.assertTrue(menu.slots.get(slot).mayPlace(stack) == expected,
                            kind + " preview mismatch for " + stack + " in slot " + slot + ", expected " + expected);
                }
            }
        }
        helper.succeed();
    }

    private static MachineSnapshot snapshot(int container, MachineKind kind) {
        return new MachineSnapshot(container, kind.ordinal(), "idle", -1, "", 0, 1, 0, 0, false, false, 0, "",
                false, 0, MachineSnapshot.Preview.EMPTY, "none", MachineSnapshot.StructureView.EMPTY,
                MachineSnapshot.NetworkView.EMPTY, false, false, "", MachineSnapshot.OrdersView.EMPTY,
                Collections.nCopies(MachineCellAccess.bayCount(kind), MachineSnapshot.CellView.EMPTY));
    }
}
