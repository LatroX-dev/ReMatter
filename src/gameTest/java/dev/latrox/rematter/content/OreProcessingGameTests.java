package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.research.ResearchService;
import java.util.LinkedHashMap;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Server runtime GameTests covering compact + industrial ore recovery, leaching, reserves, config cards, and salvage. */
@EventBusSubscriber(modid = ReMatter.MOD_ID)
public final class OreProcessingGameTests {
    private static final SubstanceKey NICKEL = SubstanceKey.of("rematter:nickel", Phase.SOLID);
    private static final Map<String, Consumer<GameTestHelper>> TESTS = new LinkedHashMap<>();

    static {
        TESTS.put("ore_processing_mechanical_upgrade_yields_and_sneak_install",
                OreProcessingGameTests::mechanicalUpgradeAndSneakInstall);
        TESTS.put("ore_processing_oxygen_leaching_non_stacking_and_reserve_fallback",
                OreProcessingGameTests::oxygenLeachingAndReserveFallback);
        TESTS.put("ore_processing_industrial_leaching_field_tiers_and_byproducts",
                OreProcessingGameTests::industrialLeachingFieldTiersAndByproducts);
        TESTS.put("ore_processing_config_card_copy_and_empty_salvage",
                OreProcessingGameTests::configCardAndEmptySalvage);
    }

    private OreProcessingGameTests() {}

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, registry -> TESTS.forEach((name, body) -> registry.register(id(name), body)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        TESTS.forEach((name, body) -> {
            var environment = event.registerEnvironment(id(name + "_batch"));
            event.registerTest(id(name), new FunctionGameTestInstance(
                    ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                    new TestData<>(environment, id("empty"), 1_200, 0, true, Rotation.NONE, false, 1, 1, true, 2)));
        });
    }

    private static Player owner(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        ResearchService.ledger(h.getLevel().getServer()).visit(owner.getUUID(), h.getLevel().dimension().identifier().toString());
        return owner;
    }

    private static MachineBlockEntity place(GameTestHelper h, BlockPos relative, MachineKind kind, Direction facing, Player owner) {
        h.setBlock(relative, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, facing));
        var machine = h.getBlockEntity(relative, MachineBlockEntity.class);
        machine.placedBy(owner);
        return machine;
    }

    private record IndustrialRig(MachineBlockEntity controller, MachineBlockEntity drive) {}

    private static final int[][] FLOOR_COIL_COORDS = {
            {1, 1}, {2, 1}, {1, 2}, {2, 2},
            {3, 1}, {3, 2}, {1, 3}, {2, 3}, {3, 3}
    };

    private static IndustrialRig buildIndustrialDecomposer(GameTestHelper h, BlockPos origin, Player owner, int fieldCoils) {
        int size = 5;
        for (int dx = 0; dx < size; dx++) {
            for (int dy = 0; dy < size; dy++) {
                for (int dz = 0; dz < size; dz++) {
                    boolean boundary = dx == 0 || dx == size - 1 || dy == 0 || dy == size - 1 || dz == 0 || dz == size - 1;
                    if (!boundary) continue;
                    boolean edge = (dy == 0 || dy == size - 1) || ((dx == 0 || dx == size - 1) && (dz == 0 || dz == size - 1));
                    h.setBlock(origin.offset(dx, dy, dz), edge ? ModContent.REACTOR_CASING.get() : ModContent.REACTOR_GLASS.get());
                }
            }
        }
        var controller = place(h, origin.offset(2, 1, 0), MachineKind.INDUSTRIAL_DECOMPOSER, Direction.NORTH, owner);
        for (int i = 0; i < fieldCoils; i++) {
            h.setBlock(origin.offset(FLOOR_COIL_COORDS[i][0], 1, FLOOR_COIL_COORDS[i][1]),
                    ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.FIELD_COIL).get().defaultBlockState()
                            .setValue(IndustrialModuleBlock.SUSPENDED, false));
        }
        for (int dx = 1; dx <= 2; dx++) {
            for (int dz = 1; dz <= 2; dz++) {
                h.setBlock(origin.offset(dx, size - 2, dz),
                        ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTION_CHAMBER).get().defaultBlockState()
                                .setValue(IndustrialModuleBlock.SUSPENDED, true));
            }
        }
        BlockPos powerPos = origin.offset(0, 1, 2);
        BlockPos matterPos = origin.offset(size - 1, 1, 2);
        h.setBlock(powerPos, ModContent.MACHINE_PORT.get());
        h.setBlock(matterPos, ModContent.MACHINE_PORT.get());
        var powerPort = h.getBlockEntity(powerPos, MachinePortBlockEntity.class);
        var matterPort = h.getBlockEntity(matterPos, MachinePortBlockEntity.class);
        powerPort.refreshNow();
        matterPort.refreshNow();
        for (int i = 0; i < 12 && powerPort.mode() != MachinePortMode.POWER; i++) powerPort.cycleMode(owner, Direction.WEST);
        for (int i = 0; i < 12 && matterPort.mode() != MachinePortMode.MATTER; i++) matterPort.cycleMode(owner, Direction.EAST);
        h.assertTrue(powerPort.mode() == MachinePortMode.POWER && matterPort.mode() == MachinePortMode.MATTER,
                "Failed to configure industrial machine ports");
        h.assertTrue(controller.industrialStructureReady() && controller.industrialField() == fieldCoils,
                "Expected formed Field " + fieldCoils + " Industrial Decomposer, got field=" + controller.industrialField()
                        + " diag=" + IndustrialStructure.inspect(controller).diagnostic());
        var drive = place(h, matterPos.east(), MachineKind.DRIVE, Direction.NORTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_16M.get()));
        return new IndustrialRig(controller, drive);
    }

    private static void mechanicalUpgradeAndSneakInstall(GameTestHelper h) {
        var owner = owner(h);
        var drive = place(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.NORTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_16M.get()));
        var net = drive.matterNetwork(true);
        h.assertTrue(Objects.requireNonNull(net.inventory()).apply(Map.of(), Map.of(OreProcessing.OXYGEN, 500L)),
                "Failed to seed O2 for compact Decomposer isolation check");
        net.markChanged();

        BlockPos decPos = new BlockPos(3, 2, 2);
        var decomposer = place(h, decPos, MachineKind.DECOMPOSER, Direction.NORTH, owner);
        h.assertTrue(decomposer.leachingMode() == OreProcessing.LeachingMode.OFF,
                "Compact Decomposer must start at LeachingMode.OFF");
        h.assertFalse(decomposer.extensions().action(owner, new MachineActionPayload(
                        0, MachineActionPayload.Action.SET_LEACHING_MODE, "auto", 0)),
                "Compact Decomposer must refuse SET_LEACHING_MODE=auto");
        h.assertFalse(decomposer.extensions().action(owner, new MachineActionPayload(
                        0, MachineActionPayload.Action.SET_LEACHING_MODE, "oxygen", 0)),
                "Compact Decomposer must refuse SET_LEACHING_MODE=oxygen");
        h.assertTrue(decomposer.leachingMode() == OreProcessing.LeachingMode.OFF,
                "Compact Decomposer LeachingMode must stay OFF after rejected requests");

        // Verify UPGRADES tab slot 11 activates cleanly and accepts Enrichment Upgrade with zero slot overlap.
        var menu = new MachineMenu(1, owner.getInventory(), decomposer);
        menu.setView(MachineMenu.View.UPGRADES);
        h.assertTrue(menu.slots.get(MachineCellAccess.PRESSURE_SLOT).isActive(), "Decomposer UPGRADES slot 11 must be active");
        var active = menu.slots.stream().filter(Slot::isActive).toList();
        for (int a = 0; a < active.size(); a++) {
            for (int b = a + 1; b < active.size(); b++) {
                var first = active.get(a);
                var second = active.get(b);
                h.assertTrue(first.x + 16 <= second.x || second.x + 16 <= first.x
                        || first.y + 16 <= second.y || second.y + 16 <= first.y,
                        "Active slots overlap in Decomposer UPGRADES view");
            }
        }

        // Sneak + Right-Click installs Enrichment Upgrade into compact Decomposer slot 11.
        owner.setShiftKeyDown(true);
        owner.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModContent.ENRICHMENT_UPGRADE.get(), 1));
        BlockPos absDec = h.absolutePos(decPos);
        var hit = new BlockHitResult(absDec.getCenter(), Direction.EAST, absDec, false);
        h.assertTrue(h.getBlockState(decPos).useItemOn(owner.getMainHandItem(), h.getLevel(), owner, InteractionHand.MAIN_HAND, hit).consumesAction(),
                "Sneak+Right-Click Enrichment Upgrade failed");
        h.assertTrue(owner.getMainHandItem().isEmpty() && decomposer.hasEnrichmentUpgrade(),
                "Enrichment Upgrade was not installed into Decomposer");

        decomposer.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        decomposer.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        decomposer.energy().set(decomposer.energyCapacity());
        decomposer.setItem(0, new ItemStack(Items.RAW_IRON, 1));

        h.startSequence()
                .thenWaitUntil(() -> {
                    h.assertTrue(decomposer.getItem(0).isEmpty(), "Expected raw_iron to finish");
                    var store = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(store.amount(BuiltinChemistry.IRON) == 1_500L,
                            "Expected 1,500 u iron from raw_iron with upgrade, got " + store.amount(BuiltinChemistry.IRON));
                })
                .thenExecute(() -> {
                    decomposer.energy().set(decomposer.energyCapacity());
                    decomposer.setItem(0, new ItemStack(Items.IRON_ORE, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(decomposer.getItem(0).isEmpty(), "Expected iron_ore to finish");
                    var store = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(store.amount(BuiltinChemistry.IRON) == 4_000L,
                            "Expected +2,500 u (4,000 u total) from iron_ore with upgrade, got " + store.amount(BuiltinChemistry.IRON));
                })
                .thenExecute(() -> {
                    decomposer.energy().set(decomposer.energyCapacity());
                    decomposer.setItem(0, new ItemStack(Items.RAW_IRON_BLOCK, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(decomposer.getItem(0).isEmpty(), "Expected raw_iron_block to finish");
                    var store = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(store.amount(BuiltinChemistry.IRON) == 17_500L,
                            "Expected +13,500 u (17,500 u total) from raw_iron_block, got " + store.amount(BuiltinChemistry.IRON));
                })
                .thenExecute(() -> {
                    decomposer.energy().set(decomposer.energyCapacity());
                    decomposer.setItem(0, new ItemStack(Items.ANCIENT_DEBRIS, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(decomposer.getItem(0).isEmpty(), "Expected ancient_debris to finish");
                    var store = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    var netherium = SubstanceKey.of("rematter:netherium", Phase.SOLID);
                    h.assertTrue(store.amount(netherium) == 1_500L,
                            "Expected 1,500 u netherium from ancient_debris with upgrade, got " + store.amount(netherium));
                })
                .thenExecute(() -> {
                    decomposer.energy().set(decomposer.energyCapacity());
                    decomposer.setItem(0, new ItemStack(Items.DIAMOND_ORE, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(decomposer.getItem(0).isEmpty(), "Expected diamond_ore to finish");
                    var store = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    var diamond = SubstanceKey.of("rematter:diamond", Phase.SOLID);
                    h.assertTrue(store.amount(diamond) == 1_500L && store.amount(OreProcessing.OXYGEN) == 500L,
                            "Expected 1,500 u diamond and 500 u untouched O2 in compact Decomposer, got diamond="
                                    + store.amount(diamond) + " O2=" + store.amount(OreProcessing.OXYGEN));
                })
                .thenSucceed();
    }

    private static void oxygenLeachingAndReserveFallback(GameTestHelper h) {
        var owner = owner(h);
        owner.setPos(h.absoluteVec(new net.minecraft.world.phys.Vec3(3.5, 2.0, 3.5)));
        var rig = buildIndustrialDecomposer(h, new BlockPos(1, 1, 1), owner, 1);
        var controller = rig.controller();
        var drive = rig.drive();
        h.assertTrue(controller.leachingMode() == OreProcessing.LeachingMode.OFF,
                "Industrial Decomposer must default to LeachingMode.OFF");

        var net = drive.matterNetwork(true);
        h.assertTrue(Objects.requireNonNull(net.inventory()).apply(Map.of(), Map.of(OreProcessing.OXYGEN, 500L)),
                "Failed to seed O2");
        net.markChanged();

        controller.setItem(MachineCellAccess.MASS_COMPRESSION_SLOT, new ItemStack(ModContent.ENRICHMENT_UPGRADE.get(), 1));
        controller.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        controller.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        h.assertTrue(controller.hasEnrichmentUpgrade(), "Industrial Decomposer did not recognize Enrichment Upgrade in slot 14");
        controller.energy().set(controller.energyCapacity());
        controller.setItem(0, new ItemStack(Items.RAW_IRON, 1));

        // 1. Default OFF + Upgrade + 500 O2 -> keeps O2 untouched and uses mechanical Enrichment Upgrade (1,500 u Iron).
        h.startSequence()
                .thenWaitUntil(() -> {
                    h.assertTrue(controller.getItem(0).isEmpty(), "Expected default OFF raw_iron batch to finish");
                    var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(inv.amount(BuiltinChemistry.IRON) == 1_500L && inv.amount(OreProcessing.OXYGEN) == 500L,
                            "Default OFF must leave 500 u O2 untouched and produce 1,500 u iron, got iron="
                                    + inv.amount(BuiltinChemistry.IRON) + " O2=" + inv.amount(OreProcessing.OXYGEN));
                })
                .thenExecute(() -> {
                    // 2. Switch to AUTO -> uses 250 O2 for +2,000 u Iron (3,500 u total; NO stacking with mechanical 1.5x).
                    h.assertTrue(controller.extensions().action(owner, new MachineActionPayload(
                            0, MachineActionPayload.Action.SET_LEACHING_MODE, "auto", 0)),
                            "Failed to enable AUTO leaching mode");
                    controller.energy().set(controller.energyCapacity());
                    controller.setItem(0, new ItemStack(Items.RAW_IRON, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(controller.getItem(0).isEmpty(), "Expected AUTO raw_iron batch to finish");
                    var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(inv.amount(BuiltinChemistry.IRON) == 3_500L && inv.amount(OreProcessing.OXYGEN) == 250L,
                            "Expected 3,500 u iron and 250 u O2 remaining, got iron="
                                    + inv.amount(BuiltinChemistry.IRON) + " O2=" + inv.amount(OreProcessing.OXYGEN));
                })
                .thenExecute(() -> {
                    // 3. Protect remaining 250 O2 via network reserve -> AUTO must fall back cleanly to Enrichment Upgrade (+1,500 u).
                    h.assertTrue(NetworkReservesSavedData.get(h.getLevel().getServer()).set(owner.getUUID(),
                            new MachineSnapshot.StockKey(OreProcessing.OXYGEN.id().toString(), "gas"), 250L),
                            "Failed to set global reserve for O2");
                    controller.energy().set(controller.energyCapacity());
                    controller.setItem(0, new ItemStack(Items.RAW_IRON, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(controller.getItem(0).isEmpty(), "Expected reserve fallback batch to finish");
                    var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(inv.amount(BuiltinChemistry.IRON) == 5_000L && inv.amount(OreProcessing.OXYGEN) == 250L,
                            "Expected fallback to +1,500 u (5,000 u total) with reserved O2 untouched, got iron="
                                    + inv.amount(BuiltinChemistry.IRON) + " O2=" + inv.amount(OreProcessing.OXYGEN));
                })
                .thenExecute(() -> {
                    // 4. Explicit OXYGEN mode must NOT fall back when O2 is reserved; pauses safely with network_reserve.
                    h.assertTrue(controller.extensions().action(owner, new MachineActionPayload(
                            0, MachineActionPayload.Action.SET_LEACHING_MODE, "oxygen", 0)),
                            "Failed to set explicit oxygen leaching mode");
                    controller.energy().set(controller.energyCapacity());
                    controller.setItem(0, new ItemStack(Items.RAW_IRON, 1));
                })
                .thenWaitUntil(() -> h.assertTrue("network_reserve".equals(controller.work().status)
                                && controller.getItem(0).getCount() == 1,
                        "Explicit O2 mode must pause on network_reserve without consuming raw_iron, got status="
                                + controller.work().status))
                .thenSucceed();
    }

    private static void industrialLeachingFieldTiersAndByproducts(GameTestHelper h) {
        var owner = owner(h);
        owner.setPos(h.absoluteVec(new net.minecraft.world.phys.Vec3(3.5, 2.0, 3.5)));
        BlockPos origin = new BlockPos(1, 1, 1);
        var rig = buildIndustrialDecomposer(h, origin, owner, 4);
        var controller = rig.controller();
        var drive = rig.drive();
        h.assertTrue(controller.leachingMode() == OreProcessing.LeachingMode.OFF,
                "Industrial Decomposer must default to LeachingMode.OFF");

        var net = drive.matterNetwork(true);
        h.assertTrue(Objects.requireNonNull(net.inventory()).apply(Map.of(),
                Map.of(OreProcessing.HYDROGEN_CHLORIDE, 1_000L, OreProcessing.SULFURIC_ACID, 1_000L)),
                "Failed to seed HCl and H2SO4");
        net.markChanged();

        // Install Enrichment Upgrade in slot 14 alongside 3 Parallel Upgrades in slot 11 and check no slot overlap.
        controller.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        controller.setItem(MachineCellAccess.EFFICIENCY_SLOT, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));
        controller.setItem(MachineCellAccess.PARALLEL_SLOT, new ItemStack(ModContent.PARALLEL_UPGRADE.get(), 3));
        controller.setItem(MachineCellAccess.MASS_COMPRESSION_SLOT, new ItemStack(ModContent.ENRICHMENT_UPGRADE.get(), 1));
        h.assertTrue(controller.hasEnrichmentUpgrade(), "Industrial Decomposer did not recognize Enrichment Upgrade in slot 14");

        var menu = new MachineMenu(2, owner.getInventory(), controller);
        menu.setView(MachineMenu.View.UPGRADES);
        h.assertTrue(menu.slots.get(MachineCellAccess.MASS_COMPRESSION_SLOT).isActive()
                        && menu.slots.get(MachineCellAccess.PARALLEL_SLOT).isActive(),
                "Industrial Decomposer UPGRADES view must activate both slot 11 and slot 14");

        // Explicit SULFURIC_ACID at Field 4 -> refuses with requires_field and keeps iron_ore untouched!
        h.assertTrue(controller.extensions().action(owner, new MachineActionPayload(
                0, MachineActionPayload.Action.SET_LEACHING_MODE, "sulfuric_acid", 0)),
                "Failed to set explicit sulfuric_acid leaching mode");
        controller.energy().set(controller.energyCapacity());
        controller.setItem(0, new ItemStack(Items.IRON_ORE, 1));

        h.startSequence()
                .thenWaitUntil(() -> h.assertTrue("requires_field".equals(controller.work().status)
                                && controller.getItem(0).getCount() == 1,
                        "Expected requires_field on Field 4 in explicit acid mode, got " + controller.work().status))
                .thenExecute(() -> {
                    // Switch to AUTO -> Field 4 uses HCl (4,000 u Fe + 125 u Ni + 125 u SiO2).
                    h.assertTrue(controller.extensions().action(owner, new MachineActionPayload(
                            0, MachineActionPayload.Action.SET_LEACHING_MODE, "auto", 0)),
                            "Failed to switch to auto leaching mode");
                    controller.energy().set(controller.energyCapacity());
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(controller.getItem(0).isEmpty(), "Expected Field 4 HCl batch to finish");
                    var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(inv.amount(BuiltinChemistry.IRON) == 4_000L
                                    && inv.amount(NICKEL) == 125L
                                    && inv.amount(BuiltinChemistry.SILICA) == 125L
                                    && inv.amount(OreProcessing.HYDROGEN_CHLORIDE) == 750L,
                            "Field 4 HCl leaching mismatch: Fe=" + inv.amount(BuiltinChemistry.IRON)
                                    + " Ni=" + inv.amount(NICKEL) + " SiO2=" + inv.amount(BuiltinChemistry.SILICA)
                                    + " HCl=" + inv.amount(OreProcessing.HYDROGEN_CHLORIDE));
                })
                .thenExecute(() -> {
                    // Add 4 more Field Coils on interior floor -> Field 8 unlocks H2SO4 (5,000 u Fe + 250 u Ni + 250 u SiO2)!
                    for (int i = 4; i < 8; i++) {
                        h.setBlock(origin.offset(FLOOR_COIL_COORDS[i][0], 1, FLOOR_COIL_COORDS[i][1]),
                                ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.FIELD_COIL).get().defaultBlockState()
                                        .setValue(IndustrialModuleBlock.SUSPENDED, false));
                    }
                    h.assertTrue(controller.industrialStructureReady() && controller.industrialField() == 8,
                            "Expected Field 8 after adding 4 coils, got " + controller.industrialField());
                    controller.energy().set(controller.energyCapacity());
                    controller.setItem(0, new ItemStack(Items.IRON_ORE, 1));
                })
                .thenWaitUntil(() -> {
                    h.assertTrue(controller.getItem(0).isEmpty(), "Expected Field 8 H2SO4 batch to finish");
                    var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    h.assertTrue(inv.amount(BuiltinChemistry.IRON) == 9_000L
                                    && inv.amount(NICKEL) == 375L
                                    && inv.amount(BuiltinChemistry.SILICA) == 375L
                                    && inv.amount(OreProcessing.SULFURIC_ACID) == 750L,
                            "Field 8 H2SO4 leaching mismatch: Fe=" + inv.amount(BuiltinChemistry.IRON)
                                    + " Ni=" + inv.amount(NICKEL) + " SiO2=" + inv.amount(BuiltinChemistry.SILICA)
                                    + " H2SO4=" + inv.amount(OreProcessing.SULFURIC_ACID));
                })
                .thenSucceed();
    }

    private static void configCardAndEmptySalvage(GameTestHelper h) {
        var owner = owner(h);
        var sourceInd = place(h, new BlockPos(2, 2, 2), MachineKind.INDUSTRIAL_DECOMPOSER, Direction.NORTH, owner);
        var targetInd = place(h, new BlockPos(4, 2, 2), MachineKind.INDUSTRIAL_DECOMPOSER, Direction.NORTH, owner);
        var compactTarget = place(h, new BlockPos(6, 2, 2), MachineKind.DECOMPOSER, Direction.NORTH, owner);

        h.assertTrue(sourceInd.leachingMode() == OreProcessing.LeachingMode.OFF
                        && targetInd.leachingMode() == OreProcessing.LeachingMode.OFF
                        && compactTarget.leachingMode() == OreProcessing.LeachingMode.OFF,
                "All freshly placed Decomposers must start at LeachingMode.OFF");

        sourceInd.setLeachingMode(OreProcessing.LeachingMode.AUTO);
        var setup = new ConfigurationCardData.MachineSetup(
                sourceInd.kind(), PortSides.pack(sourceInd::portMode), sourceInd.redstoneMode(), sourceInd.running(),
                sourceInd.runState().repeat(), sourceInd.automation(), sourceInd.networkJobs(), sourceInd.selectedId(),
                sourceInd.settings(), sourceInd.soundLevel(), sourceInd.customIndustrialBlueprint(),
                sourceInd.structurePreviewEnabled(), sourceInd.autoEject(), sourceInd.leachingMode());
        var card = ConfigurationCardData.fromMachine(setup);

        h.assertTrue(targetInd.applyCopiedSetup(owner, card.machineSetup().orElseThrow()), "Failed to apply copied setup to Industrial Decomposer");
        h.assertTrue(targetInd.leachingMode() == OreProcessing.LeachingMode.AUTO, "LeachingMode=AUTO was not copied between Industrial Decomposers");

        h.assertTrue(compactTarget.applyCopiedSetup(owner, card.machineSetup().orElseThrow()), "Failed to apply copied setup to compact Decomposer");
        h.assertTrue(compactTarget.leachingMode() == OreProcessing.LeachingMode.OFF, "Compact Decomposer must stay at LeachingMode.OFF after Config Card paste");

        // Portable NBT of an empty Industrial Decomposer carrying leaching_mode="auto" must remain salvageable via ToolSalvage.
        var indTag = sourceInd.saveCustomOnly(h.getLevel().registryAccess());
        h.assertTrue("auto".equals(indTag.getStringOr("leaching_mode", "")), "Expected leaching_mode=auto saved in Industrial Decomposer NBT");
        h.assertTrue(ToolSalvage.isEmptyMachineTag(indTag, MachineKind.INDUSTRIAL_DECOMPOSER),
                "Empty Industrial Decomposer with non-default leaching_mode must remain salvageable by ToolSalvage");

        var compactTag = compactTarget.saveCustomOnly(h.getLevel().registryAccess());
        h.assertTrue(compactTag.getStringOr("leaching_mode", "").isEmpty(), "Compact Decomposer must not serialize leaching_mode");
        h.assertTrue(ToolSalvage.isEmptyMachineTag(compactTag, MachineKind.DECOMPOSER),
                "Empty compact Decomposer must remain salvageable by ToolSalvage");
        h.succeed();
    }
}
