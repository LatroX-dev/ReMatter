package dev.latrox.rematter.content;

import dev.latrox.rematter.ReMatter;
import dev.latrox.rematter.api.ReMatterApi;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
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
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/** Server GameTests for Matter Monitor, Chemical Buffer Tank, Network Consolidation, Catalysts, Emitter 2.0, and Public API. */
@EventBusSubscriber(modid = "rematter")
public final class ExpansionGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = new LinkedHashMap<>();
    static {
        TESTS.put("matter_monitor_and_public_api_enforce_private_security", ExpansionGameTests::monitorAndApiSecurity);
        TESTS.put("chemical_tank_bridges_fluids_and_matter_network_losslessly", ExpansionGameTests::chemicalTankBridging);
        TESTS.put("network_cell_consolidation_packs_across_multiple_drives", ExpansionGameTests::networkCellConsolidation);
        TESTS.put("catalyzed_processor_requires_catalyst_and_completes_ostwald_reaction", ExpansionGameTests::catalyzedOstwaldReaction);
        TESTS.put("level_emitter_energy_percent_mode_obeys_hysteresis", ExpansionGameTests::emitterEnergyHysteresis);
        TESTS.put("chemical_tank_canister_drain_unknown_schema_and_pipe_security", ExpansionGameTests::chemicalTankSafetyAndSecurity);
        TESTS.put("public_api_isolates_private_drives_even_for_same_owner", ExpansionGameTests::publicApiIsolatesSameOwnerPrivateDrive);
        TESTS.put("consolidation_respects_relays_and_handles_pure_primal_drives", ExpansionGameTests::consolidationRelaysAndPrimalDrives);
    }

    private static Identifier id(String path) { return Identifier.fromNamespaceAndPath("rematter_tests", path); }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, fn) -> helper.register(id(name), fn)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("expansion_features_environment"));
        TESTS.forEach((name, fn) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 400, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MachineBlockEntity placeMachine(GameTestHelper h, BlockPos relPos, MachineKind kind, Direction facing, Player owner) {
        h.setBlock(relPos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, facing));
        var be = h.getBlockEntity(relPos, MachineBlockEntity.class);
        be.placedBy(owner);
        return be;
    }

    private static ItemStack seededCell(SubstanceKey key, long amount) {
        var stack = new ItemStack(ModContent.MATTER_CELL_4M.get());
        var inv = new MatterInventory(MatterLimits.CELL_4M, MatterCellData.MAX_TYPES);
        if (!inv.apply(Map.of(), Map.of(key, amount))) throw new IllegalStateException("Failed to seed cell");
        stack.set(MatterCellData.TYPE.get(), MatterCellData.from(inv));
        return stack;
    }

    private static long cellAmount(MachineBlockEntity drive, int bay, SubstanceKey key) {
        ItemStack stack = drive.getItem(drive.cellSlotForBay(bay));
        return ((MatterCellItem) ModContent.MATTER_CELL_4M.get()).open(stack).orElseThrow().amount(key);
    }

    private static void setCubeEnergy(GameTestHelper h, EnergyCubeBlockEntity cube, long targetEnergy) {
        var tag = cube.saveWithoutMetadata(h.getLevel().registryAccess());
        tag.putLong("energy", targetEnergy);
        cube.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, h.getLevel().registryAccess(), tag));
    }

    private static void monitorAndApiSecurity(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var drive = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var net = drive.matterNetwork(true);
        h.assertTrue(net.ready() && Objects.requireNonNull(net.inventory()).apply(Map.of(), Map.of(BuiltinChemistry.WATER, 5_000L)),
                "Failed to seed water in Drive");

        BlockPos monRel = new BlockPos(2, 2, 1);
        h.setBlock(monRel, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var monitor = h.getBlockEntity(monRel, MatterMonitorBlockEntity.class);
        monitor.placedBy(owner, ItemStack.EMPTY);
        monitor.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, BuiltinChemistry.WATER);
        monitor.refreshTelemetryNow();

        h.assertTrue(monitor.networkReady(), "Matter Monitor should see connected Drive network");
        h.assertTrue(monitor.primaryValue() == 5_000L, "Expected 5,000 water on Monitor, got " + monitor.primaryValue());
        h.assertTrue(h.getBlockState(monRel).getValue(MatterMonitorBlock.ACTIVE), "Monitor ACTIVE blockstate should be true");

        var apiView = ReMatterApi.networkAt(h.getLevel(), h.absolutePos(monRel)).orElse(null);
        h.assertTrue(apiView != null && apiView.ready() && apiView.amount(BuiltinChemistry.WATER) == 5_000L,
                "Public API should read 5,000 water from public Monitor");

        h.assertTrue(monitor.setSecurityMode(owner, SecurityMode.PRIVATE), "Owner must be able to set Monitor PRIVATE");
        h.assertTrue(ReMatterApi.networkAt(h.getLevel(), h.absolutePos(monRel)).isEmpty(),
                "Public API must refuse PRIVATE Matter Monitor");
        h.succeed();
    }

    private static void chemicalTankBridging(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var drive = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.NORTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));

        BlockPos tankRel = new BlockPos(3, 2, 2);
        h.setBlock(tankRel, ModContent.CHEMICAL_TANK.get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(tankRel, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);

        var cap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankRel), Direction.UP);
        h.assertTrue(cap != null, "Pressurized Tank must expose NeoForge Fluid capability");
        try (var tx = Transaction.openRoot()) {
            int inserted = cap.insert(FluidResource.of(Fluids.WATER), 4_000, tx);
            h.assertTrue(inserted == 4_000, "Expected 4,000 mB inserted, got " + inserted);
            tx.commit();
        }
        h.assertTrue(FluidResource.of(Fluids.WATER).equals(tank.storedFluid()) && tank.storedSubstance() == null
                        && tank.storedAmount() == 4_000L,
                "Pressurized Tank should hold 4,000 mB physical Minecraft Water strictly as storedFluid");
        // Physical fluid must NEVER silently drain into the Matter Network; switch back to BUFFER and drain it cleanly via FluidHandler.
        tank.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, null, false);
        for (int i = 0; i < 4; i++) tank.serverTick();
        h.assertTrue(tank.storedAmount() == 4_000L && Objects.requireNonNull(drive.matterNetwork(true).inventory()).amount(BuiltinChemistry.WATER) == 0L,
                "Physical Water must not silently convert into Matter Network");
        tank.configure(ChemicalTankBlockEntity.TransferMode.BUFFER, null, false);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cap.extract(FluidResource.of(Fluids.WATER), 4_000, tx) == 4_000, "Expected 4,000 mB extracted");
            tx.commit();
        }

        // Now test lossless Matter Network bridging for ReMatter Matter (rematter:water LIQUID)
        tank.configure(ChemicalTankBlockEntity.TransferMode.BUFFER, TankFilter.ofMatter(BuiltinChemistry.WATER), false);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tank.insertSubstance(BuiltinChemistry.WATER, 4_000, tx) == 4_000L, "Expected 4,000 u Matter Water inserted");
            tx.commit();
        }
        h.assertTrue(BuiltinChemistry.WATER.equals(tank.storedSubstance()) && tank.storedAmount() == 4_000L,
                "Pressurized Tank should hold 4,000 u Matter Water");

        // Drain from tank into Matter Drive losslessly
        tank.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, TankFilter.ofMatter(BuiltinChemistry.WATER), false);
        for (int i = 0; i < 6; i++) tank.serverTick();
        long inDrive = Objects.requireNonNull(drive.matterNetwork(true).inventory()).amount(BuiltinChemistry.WATER);
        h.assertTrue(tank.storedAmount() == 0L && inDrive == 4_000L,
                "Expected full lossless drain into Drive (tank=" + tank.storedAmount() + ", drive=" + inDrive + ")");

        // Fill back from Matter Drive into tank losslessly
        tank.configure(ChemicalTankBlockEntity.TransferMode.FILL_FROM_NETWORK, TankFilter.ofMatter(BuiltinChemistry.WATER), false);
        for (int i = 0; i < 6; i++) tank.serverTick();
        long inDriveAfter = Objects.requireNonNull(drive.matterNetwork(true).inventory()).amount(BuiltinChemistry.WATER);
        h.assertTrue(tank.storedAmount() == 4_000L && inDriveAfter == 0L,
                "Expected full lossless fill back into Tank (tank=" + tank.storedAmount() + ", drive=" + inDriveAfter + ")");
        h.succeed();
    }

    private static void networkCellConsolidation(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var driveA = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        var driveB = placeMachine(h, new BlockPos(3, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        var terminal = placeMachine(h, new BlockPos(2, 2, 1), MachineKind.TERMINAL, Direction.NORTH, owner);

        driveA.setItem(driveA.cellSlotForBay(0), seededCell(BuiltinChemistry.IRON, 500L));
        driveB.setItem(driveB.cellSlotForBay(0), seededCell(BuiltinChemistry.IRON, 700L));

        var net = terminal.matterNetwork(true);
        h.assertTrue(net.ready() && Objects.requireNonNull(net.inventory()).amount(BuiltinChemistry.IRON) == 1_200L,
                "Network should initially hold 1,200 fragmented iron");
        boolean moved = MachineBlockEntity.consolidateNetworkCells(net, owner);
        h.assertTrue(moved, "Cross-drive network consolidation should move fragmented iron");

        long total = Objects.requireNonNull(terminal.matterNetwork(true).inventory()).amount(BuiltinChemistry.IRON);
        long aAfter = cellAmount(driveA, 0, BuiltinChemistry.IRON);
        long bAfter = cellAmount(driveB, 0, BuiltinChemistry.IRON);
        h.assertTrue(total == 1_200L && (aAfter == 0L || bAfter == 0L),
                "Iron must be conserved (1200) and packed into one cell (a=" + aAfter + ", b=" + bAfter + ")");
        h.succeed();
    }

    private static void catalyzedOstwaldReaction(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var drive = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.NORTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var processor = placeMachine(h, new BlockPos(3, 2, 2), MachineKind.REACTOR, Direction.NORTH, owner);

        SubstanceKey ammonia = SubstanceKey.of("rematter:ammonia", Phase.GAS);
        SubstanceKey nitricOxide = SubstanceKey.of("rematter:nitric_oxide", Phase.GAS);
        var inv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
        h.assertTrue(inv.apply(Map.of(), Map.of(ammonia, 1_000L, BuiltinChemistry.OXYGEN, 1_250L)),
                "Seed NH3 and O2");

        var recipe = ReMatter.chemistry().recipe(SubstanceId.parse("rematter:nitric_oxide_synthesis")).orElseThrow();
        h.assertTrue("requires_catalyst".equals(processor.processRestriction(recipe)),
                "Ostwald oxidation must report requires_catalyst without Platinum Catalyst");

        ItemStack catalyst = new ItemStack(ModContent.PLATINUM_CATALYST.get());
        h.assertTrue(processor.canPlaceItem(MachineCellAccess.DISCOVERY_SLOT, catalyst),
                "Chemical Processor catalyst slot must accept Platinum Catalyst");
        processor.setItem(MachineCellAccess.DISCOVERY_SLOT, catalyst);
        h.assertTrue(processor.processRestriction(recipe).isEmpty(),
                "Ostwald oxidation should be unblocked with Platinum Catalyst installed");

        // Select and run one batch of the catalyzed reaction across real server ticks
        h.assertTrue(processor.selectRecipe("rematter:nitric_oxide_synthesis"), "Select Ostwald recipe");
        processor.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        processor.energy().set(processor.energyCapacity());
        h.assertTrue(processor.requestBatch(), "Queue one catalyzed Ostwald batch");
        h.startSequence()
                .thenWaitUntil(() -> {
                    processor.energy().set(processor.energyCapacity());
                    var currentInv = Objects.requireNonNull(drive.matterNetwork(true).inventory());
                    long noProduced = currentInv.amount(nitricOxide);
                    long waterProduced = currentInv.amount(BuiltinChemistry.WATER);
                    h.assertTrue(noProduced == 1_000L && waterProduced == 1_500L,
                            "Expected 1,000 NO and 1,500 H2O, got NO=" + noProduced + " H2O=" + waterProduced
                                    + " status=" + processor.machineStatus());
                })
                .thenExecute(() -> h.assertTrue(
                        processor.getItem(MachineCellAccess.DISCOVERY_SLOT).is(ModContent.PLATINUM_CATALYST.get()),
                        "Platinum Catalyst must not be consumed"))
                .thenSucceed();
    }

    private static void emitterEnergyHysteresis(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var drive = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));

        BlockPos cubeRel = new BlockPos(3, 2, 2);
        h.setBlock(cubeRel, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState()
                .setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var cube = h.getBlockEntity(cubeRel, EnergyCubeBlockEntity.class);
        cube.placedBy(owner, ItemStack.EMPTY);
        long cap = cube.tier().capacity();

        BlockPos emRel = new BlockPos(2, 2, 1);
        h.setBlock(emRel, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState()
                .setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
        var emitter = h.getBlockEntity(emRel, MatterLevelEmitterBlockEntity.class);
        emitter.placedBy(owner, ItemStack.EMPTY);
        // Emit when network energy % < 60%, stay latched ON until >= 80%
        emitter.configure(MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT, null, 60L, true, true, 80L);

        setCubeEnergy(h, cube, cap * 50L / 100L);
        emitter.refreshOutputNow();
        h.assertTrue(emitter.emitting(), "Emitter should trigger ON at 50% (< 60%), observed=" + emitter.observedStock());

        setCubeEnergy(h, cube, cap * 70L / 100L);
        emitter.refreshOutputNow();
        h.assertTrue(emitter.emitting(), "Emitter should stay latched ON in hysteresis deadband at 70% (< 80%), observed=" + emitter.observedStock());

        setCubeEnergy(h, cube, cap * 85L / 100L);
        emitter.refreshOutputNow();
        h.assertFalse(emitter.emitting(), "Emitter should reset OFF once >= 80%, observed=" + emitter.observedStock());
        h.succeed();
    }

    private static void chemicalTankSafetyAndSecurity(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var spectator = h.makeMockPlayer(GameType.SPECTATOR);
        BlockPos tankRel = new BlockPos(2, 2, 2);
        h.setBlock(tankRel, ModContent.CHEMICAL_TANK.get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(tankRel, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);

        // 1. Exact canister extraction across boundary amounts: 1 u, 16,000 u, and 16,001 u (no NPE / loss)
        for (long amt : new long[]{1L, 16_000L, 16_001L}) {
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(tank.insertSubstance(BuiltinChemistry.WATER, amt, tx) == amt, "Seed " + amt + " u");
                tx.commit();
            }
            h.assertTrue(tank.canRemove(owner), "Filled portable tank should allow removal by authorized player (" + amt + " u)");
            ItemStack canister = new ItemStack(ModContent.PRESSURIZED_CANISTER.get());
            h.assertTrue(tank.interactCanister(owner, canister), "Canister extraction must succeed for " + amt + " u");
            long expectedTaken = Math.min(amt, PressurizedCanisterData.CAPACITY);
            long expectedLeft = amt - expectedTaken;
            var canState = PressurizedCanisterData.read(canister);
            h.assertTrue(canState instanceof PressurizedCanisterData.State.Matter m
                            && BuiltinChemistry.WATER.equals(m.key()) && m.amount() == expectedTaken,
                    "Canister must hold exact " + expectedTaken + " u water");
            h.assertTrue(tank.storedAmount() == expectedLeft,
                    "Tank must hold exact remainder " + expectedLeft + " u, got " + tank.storedAmount());
            if (expectedLeft > 0L) {
                try (var tx = Transaction.openRoot()) {
                    h.assertTrue(tank.extractSubstance(BuiltinChemistry.WATER, expectedLeft, tx) == expectedLeft, "Drain remainder");
                    tx.commit();
                }
            }
        }
        h.assertTrue(tank.canRemove(owner), "Empty tank should allow removal");

        // 2. 500 mB fluid reporting (exact reduced ratio), patched-fluid rejection, cached handle revocation, and spectator dump rejection
        var cachedCap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankRel), Direction.UP);
        h.assertTrue(cachedCap != null, "Public tank must expose Fluid capability");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedCap.insert(FluidResource.of(Fluids.WATER), 500, tx) == 500, "Insert 500 mB water");
            tx.commit();
        }
        h.assertTrue(cachedCap.getAmountAsLong(0) == 500L,
                "500 mB water must report 500 mB, got " + cachedCap.getAmountAsLong(0));
        var patchedWater = FluidResource.of(Fluids.WATER, net.minecraft.core.component.DataComponentPatch.builder()
                .set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("tainted"))
                .build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedCap.extract(patchedWater, 500, tx) == 0,
                    "Tank must refuse extracting fluid resource carrying extra data components");
        }

        // Spectator cannot dump contents
        tank.configure(spectator, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        h.assertTrue(tank.storedAmount() == 500L, "Spectator must not dump tank contents");

        // Switching to PRIVATE must block the previously cached Fluid capability handle AND redact update tag
        h.assertTrue(tank.setSecurityMode(owner, SecurityMode.PRIVATE), "Owner sets tank PRIVATE");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedCap.extract(FluidResource.of(Fluids.WATER), 500, tx) == 0,
                    "Cached pipe handle must refuse extracting from PRIVATE tank");
            h.assertTrue(cachedCap.insert(FluidResource.of(Fluids.WATER), 500, tx) == 0,
                    "Cached pipe handle must refuse inserting into PRIVATE tank");
        }
        var redacted = tank.getUpdateTag(h.getLevel().registryAccess());
        h.assertTrue(redacted.getLongOr("amount", 0L) == 0L, "PRIVATE tank update tag must hide stored amount");

        // 3. Unknown schema NBT locks tank, blocks removal, and round-trips raw tag unchanged
        var futureTag = new net.minecraft.nbt.CompoundTag();
        futureTag.putInt("schema", 99);
        futureTag.putString("future_field", "preserve-me");
        tank.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, h.getLevel().registryAccess(), futureTag));
        h.assertTrue(tank.locked() && !tank.canRemove(owner), "Unknown-schema tank must lock and refuse removal");
        var saved = tank.saveCustomOnly(h.getLevel().registryAccess());
        h.assertTrue(saved.getIntOr("schema", -1) == 99 && "preserve-me".equals(saved.getStringOr("future_field", "")),
                "Unknown-schema tank must preserve raw NBT verbatim");
        h.succeed();
    }

    private static void publicApiIsolatesSameOwnerPrivateDrive(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pubDrive = placeMachine(h, new BlockPos(2, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        pubDrive.setItem(pubDrive.cellSlotForBay(0), seededCell(BuiltinChemistry.WATER, 1_000L));

        var privDrive = placeMachine(h, new BlockPos(3, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        privDrive.setItem(privDrive.cellSlotForBay(0), seededCell(BuiltinChemistry.IRON, 9_000L));
        h.assertTrue(privDrive.setSecurityMode(owner, SecurityMode.PRIVATE), "Set second Drive PRIVATE");

        BlockPos monRel = new BlockPos(2, 2, 1);
        h.setBlock(monRel, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var monitor = h.getBlockEntity(monRel, MatterMonitorBlockEntity.class);
        monitor.placedBy(owner, ItemStack.EMPTY);
        monitor.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, BuiltinChemistry.IRON);
        monitor.refreshTelemetryNow();

        // Public Monitor & Public API must see ONLY PUBLIC Drive (1,000 water) and NEVER same-owner PRIVATE Drive (9,000 iron)
        h.assertTrue(monitor.primaryValue() == 0L,
                "PUBLIC Matter Monitor must not disclose same-owner PRIVATE Drive iron, got " + monitor.primaryValue());
        var apiView = ReMatterApi.networkAt(h.getLevel(), h.absolutePos(monRel)).orElseThrow();
        h.assertTrue(apiView.amount(BuiltinChemistry.WATER) == 1_000L && apiView.amount(BuiltinChemistry.IRON) == 0L,
                "Public API must isolate PRIVATE Drive even for same owner (water=" + apiView.amount(BuiltinChemistry.WATER)
                        + ", iron=" + apiView.amount(BuiltinChemistry.IRON) + ")");

        // Off-thread API guard must refuse cleanly without touching world state
        var offThreadResult = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread bg = new Thread(() -> offThreadResult.set(ReMatterApi.networkAt(h.getLevel(), h.absolutePos(monRel)).isPresent()));
        bg.start();
        try { bg.join(2_000L); } catch (InterruptedException ignored) {}
        h.assertFalse(offThreadResult.get(), "ReMatterApi.networkAt must return empty when called off the server thread");
        h.succeed();
    }

    private static void consolidationRelaysAndPrimalDrives(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Pure Primal-Cell Drive (no ordinary Matter Cells) consolidates fragmented Primal Cells cleanly
        var primalDrive = placeMachine(h, new BlockPos(1, 2, 1), MachineKind.DRIVE, Direction.SOUTH, owner);
        var terminal = placeMachine(h, new BlockPos(1, 2, 0), MachineKind.TERMINAL, Direction.NORTH, owner);
        ItemStack pCellA = new ItemStack(dev.latrox.rematter.primal.PrimalContent.PRIMAL_CELL_16K.get());
        ItemStack pCellB = new ItemStack(dev.latrox.rematter.primal.PrimalContent.PRIMAL_CELL_16K.get());
        try (var tx = Transaction.openRoot()) {
            dev.latrox.rematter.primal.PrimalCells.credit(
                    new dev.latrox.rematter.primal.PrimalCells.Journal(() -> pCellA), 400L, tx);
            dev.latrox.rematter.primal.PrimalCells.credit(
                    new dev.latrox.rematter.primal.PrimalCells.Journal(() -> pCellB), 600L, tx);
            tx.commit();
        }
        primalDrive.setItem(primalDrive.cellSlotForBay(0), pCellA);
        primalDrive.setItem(primalDrive.cellSlotForBay(1), pCellB);
        h.assertTrue(MachineBlockEntity.consolidateNetworkCells(terminal.matterNetwork(true), owner),
                "Pure Primal-Cell Drive must consolidate via terminal network consolidation");
        long pA = dev.latrox.rematter.primal.PrimalCells.view(primalDrive.getItem(primalDrive.cellSlotForBay(0))).amount();
        long pB = dev.latrox.rematter.primal.PrimalCells.view(primalDrive.getItem(primalDrive.cellSlotForBay(1))).amount();
        h.assertTrue(pA + pB == 1_000L && (pA == 0L || pB == 0L),
                "Primal cells must conserve 1,000 Ur in one cell (pA=" + pA + ", pB=" + pB + ")");

        // 2. Filtered relay between two Drives must NOT be bypassed by cross-drive consolidation
        var driveLeft = placeMachine(h, new BlockPos(4, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        var relayPos = new BlockPos(5, 2, 2);
        h.setBlock(relayPos, ModContent.MATTER_CABLE_RELAY.get().defaultBlockState()
                .setValue(MatterCableRelayBlock.FACING, Direction.EAST));
        var relay = h.getBlockEntity(relayPos, MatterCableRelayBlockEntity.class);
        relay.placedBy(owner);
        // Liquid-only relay filter blocks solid Iron from crossing between drives
        relay.configure(MatterCableRelayBlockEntity.GateMode.ALWAYS_OPEN,
                MatterCableRelayBlockEntity.ChannelMode.BOTH,
                MatterCableRelayBlockEntity.DirectionMode.BIDIRECTIONAL,
                0, 0, MatterCableRelayBlockEntity.STATE_LIQUID, false, java.util.List.of(), "");
        var driveRight = placeMachine(h, new BlockPos(6, 2, 2), MachineKind.DRIVE, Direction.SOUTH, owner);
        var term2 = placeMachine(h, new BlockPos(4, 2, 1), MachineKind.TERMINAL, Direction.NORTH, owner);

        driveLeft.setItem(driveLeft.cellSlotForBay(0), seededCell(BuiltinChemistry.IRON, 500L));
        driveRight.setItem(driveRight.cellSlotForBay(0), seededCell(BuiltinChemistry.IRON, 700L));
        MachineBlockEntity.consolidateNetworkCells(term2.matterNetwork(true), owner);
        h.assertTrue(cellAmount(driveLeft, 0, BuiltinChemistry.IRON) == 500L
                        && cellAmount(driveRight, 0, BuiltinChemistry.IRON) == 700L,
                "Constrained relay must prevent cross-drive solid iron consolidation");

        // 2b. Purely rate-throttled relay (no filter, no diode, matterLimit > 0) must ALSO block cross-drive consolidation
        relay.configure(MatterCableRelayBlockEntity.GateMode.ALWAYS_OPEN,
                MatterCableRelayBlockEntity.ChannelMode.BOTH,
                MatterCableRelayBlockEntity.DirectionMode.BIDIRECTIONAL,
                0, 200, MatterCableRelayBlockEntity.STATE_ALL, false, java.util.List.of(), "");
        MachineBlockEntity.consolidateNetworkCells(term2.matterNetwork(true), owner);
        h.assertTrue(cellAmount(driveLeft, 0, BuiltinChemistry.IRON) == 500L
                        && cellAmount(driveRight, 0, BuiltinChemistry.IRON) == 700L,
                "Purely rate-throttled relay (matterLimit=200) must also block cross-drive consolidation");

        // 2c. Orchestrator topology key is reference-free & stable across cell swaps, and empty rule owners stay uncached on real evaluation ticks
        long alignedTick = Math.floorMod(-term2.getBlockPos().asLong(), 40L);
        String keyBefore = term2.matterNetwork(true).orchestratorKey();
        int cachedBefore = NetworkStockRuleOrchestrator.cachedNetworkCount(h.getLevel().getServer());
        NetworkStockRuleOrchestrator.tickTerminalAt(term2, alignedTick);
        h.assertTrue(NetworkStockRuleOrchestrator.cachedNetworkCount(h.getLevel().getServer()) == cachedBefore,
                "Terminal owner without standing rules must not allocate orchestrator cache entries on evaluation tick");

        var rulesData = NetworkStockRulesSavedData.get(h.getLevel().getServer());
        var probeRule = new NetworkStockRulesSavedData.StandingRule(
                "", TerminalBatchPlanner.TargetKind.SUBSTANCE, "rematter:iron", "solid", 100L, 1, true);
        h.assertTrue(rulesData.upsertRule(owner.getUUID(), probeRule), "Insert probe standing rule");
        try {
            NetworkStockRuleOrchestrator.tickTerminalAt(term2, alignedTick);
            int cachedWithRule = NetworkStockRuleOrchestrator.cachedNetworkCount(h.getLevel().getServer());
            h.assertTrue(cachedWithRule == cachedBefore + 1,
                    "Active rule evaluation should register exactly one network cache entry");
            driveLeft.setItem(driveLeft.cellSlotForBay(1), seededCell(BuiltinChemistry.COPPER, 100L));
            String keyAfter = term2.matterNetwork(true).orchestratorKey();
            h.assertTrue(keyBefore.equals(keyAfter), "Orchestrator network key must stay stable across cell swaps");
            NetworkStockRuleOrchestrator.tickTerminalAt(term2, alignedTick + 40L);
            h.assertTrue(NetworkStockRuleOrchestrator.cachedNetworkCount(h.getLevel().getServer()) == cachedWithRule,
                    "Cell swap must not allocate an additional orchestrator cache entry");
        } finally {
            rulesData.removeRule(owner.getUUID(), probeRule.id());
        }

        // 3. Two Chemical Tanks draining through one throttled relay share its per-tick matter budget
        var driveDrain = placeMachine(h, new BlockPos(4, 2, 5), MachineKind.DRIVE, Direction.SOUTH, owner);
        driveDrain.setItem(driveDrain.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var budgetRelayPos = new BlockPos(5, 2, 5);
        h.setBlock(budgetRelayPos, ModContent.MATTER_CABLE_RELAY.get().defaultBlockState()
                .setValue(MatterCableRelayBlock.FACING, Direction.EAST));
        var budgetRelay = h.getBlockEntity(budgetRelayPos, MatterCableRelayBlockEntity.class);
        budgetRelay.placedBy(owner);
        budgetRelay.configure(MatterCableRelayBlockEntity.GateMode.ALWAYS_OPEN,
                MatterCableRelayBlockEntity.ChannelMode.BOTH, 0, 200);
        h.setBlock(new BlockPos(6, 2, 5), ModContent.MATTER_CABLE.get().defaultBlockState());
        h.setBlock(new BlockPos(6, 2, 4), ModContent.CHEMICAL_TANK.get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        h.setBlock(new BlockPos(6, 2, 6), ModContent.CHEMICAL_TANK.get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var tankA = h.getBlockEntity(new BlockPos(6, 2, 4), ChemicalTankBlockEntity.class);
        var tankB = h.getBlockEntity(new BlockPos(6, 2, 6), ChemicalTankBlockEntity.class);
        tankA.placedBy(owner, ItemStack.EMPTY);
        tankB.placedBy(owner, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            tankA.insertSubstance(BuiltinChemistry.WATER, 2_000L, tx);
            tankB.insertSubstance(BuiltinChemistry.WATER, 2_000L, tx);
            tx.commit();
        }
        tankA.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, TankFilter.ofMatter(BuiltinChemistry.WATER), false);
        tankB.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, TankFilter.ofMatter(BuiltinChemistry.WATER), false);
        // Basic cable caps tankA at 128 u/t; relay's shared 200 u/t cap leaves tankB exactly 72 u on the same tick
        tankA.serverTick();
        tankB.serverTick();
        long movedTick1 = Objects.requireNonNull(driveDrain.matterNetwork(true).inventory()).amount(BuiltinChemistry.WATER);
        h.assertTrue(movedTick1 == 200L && tankA.storedAmount() == 1_872L && tankB.storedAmount() == 1_928L,
                "Expected 128 + 72 = 200 u shared across basic cable and 200 u/t relay (moved=" + movedTick1
                        + ", tankA=" + tankA.storedAmount() + ", tankB=" + tankB.storedAmount() + ")");
        h.succeed();
    }
}
