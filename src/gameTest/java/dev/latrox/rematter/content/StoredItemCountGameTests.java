package dev.latrox.rematter.content;

import dev.latrox.rematter.celltransfer.CellTransferStationBlockEntity;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.ValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** Check raw slot counts before a codec can turn a malformed count into one. */
@EventBusSubscriber(modid = "rematter")
public final class StoredItemCountGameTests {
    private static final Identifier TEST = id("stored_item_counts");

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> helper.register(TEST, StoredItemCountGameTests::counts));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("stored_counts_environment"));
        event.registerTest(TEST, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, TEST),
                new TestData<>(environment, id("empty"), 100, 0, true, Rotation.NONE, false, 1, 1, true, 2)));
    }

    private static ValueInput input(GameTestHelper helper, CompoundTag data) {
        return TagValueInput.create(ProblemReporter.DISCARDING, helper.getLevel().registryAccess(), data);
    }

    private static CompoundTag firstSlot(CompoundTag data) {
        return data.getList("items").orElseThrow().getCompound(0).orElseThrow();
    }

    private static void counts(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var kind = MachineKind.DECOMPOSER;
        var machine = new MachineBlockEntity(BlockPos.ZERO, ModContent.MACHINES.get(kind).get().defaultBlockState());
        machine.setItem(0, new ItemStack(Items.STONE, 32));
        var machineTag = machine.saveCustomOnly(registries);
        machine.loadWithComponents(input(helper, machineTag));
        helper.assertTrue(!machine.hasUnsupportedData() && machine.getItem(0).getCount() == 32,
                "A regular machine stack must round-trip with the correct count");

        var station = new CellTransferStationBlockEntity(BlockPos.ZERO, ModContent.CELL_TRANSFER_STATION.get().defaultBlockState());
        station.setItem(0, new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var stationTag = station.saveCustomOnly(registries);
        firstSlot(stationTag).putInt("count", 1);
        station.loadWithComponents(input(helper, stationTag));
        helper.assertTrue(!station.locked() && station.getItem(0).is(ModContent.MATTER_CELL_4M.get()),
                "A regular single-cell station must reload");

        for (var invalid : List.<Tag>of(IntTag.valueOf(0), IntTag.valueOf(-1), IntTag.valueOf(100),
                FloatTag.valueOf(1.5F), LongTag.valueOf(4294967297L), StringTag.valueOf("1"))) {
            var damagedMachine = machineTag.copy();
            firstSlot(damagedMachine).put("count", invalid);
            var view = input(helper, damagedMachine);
            var preview = MachineSchema.preview(view, kind, machine.getContainerSize(), machine.fluids().size());
            helper.assertTrue(preview.rejection() != null && preview.items().isEmpty()
                    && BlockEntityRawData.readMachine(view).equals(damagedMachine),
                    "Machine preview must reject and preserve count " + invalid);

            var damagedStation = stationTag.copy();
            firstSlot(damagedStation).put("count", invalid);
            station.loadWithComponents(input(helper, damagedStation));
            helper.assertTrue(station.locked() && station.saveCustomOnly(registries).equals(damagedStation),
                    "Station must retain the original inventory for count " + invalid);
        }

        firstSlot(machineTag).remove("count");
        firstSlot(stationTag).remove("count");
        machine.loadWithComponents(input(helper, machineTag));
        station.loadWithComponents(input(helper, stationTag));
        helper.assertTrue(!machine.hasUnsupportedData() && machine.getItem(0).getCount() == 1
                && machine.getItem(1).isEmpty(), "Missing machine count means one and vacant slots remain empty");
        helper.assertTrue(!station.locked() && station.getItem(0).getCount() == 1
                && station.getItem(1).isEmpty(), "Missing cell count means one and vacant slots remain empty");
        helper.succeed();
    }
}
