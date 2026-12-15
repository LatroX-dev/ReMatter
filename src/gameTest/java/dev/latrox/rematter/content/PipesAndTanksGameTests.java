package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.energy.EnergyUpgradeRecipe;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Live server GameTests for Pressurized Tanks (4 tiers), Canisters (4 tiers), Portable Energy Cells (4 tiers), Fluid/Gas Pipes, Pipe Valve, Level Emitter fluid/gas sensing, Resonance Harvester 4-block range, and full Codex hardening regressions. */
@EventBusSubscriber(modid = "rematter")
public final class PipesAndTanksGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("fluid_routing_never_returns_to_source_machine", PipeRoutingGameTests::compactMachineLoop),
            Map.entry("fluid_routing_never_returns_to_controller_port", PipeRoutingGameTests::controllerLoop),
            Map.entry("item_routing_full_grid_filters_and_shared_budget", PipeRoutingGameTests::blockedGrid),
            Map.entry("pipe_extraction_two_accepted_types_per_medium", PipeRoutingGameTests::twoAcceptedTypes),
            Map.entry("pipe_extraction_slot_window_64_and_65", PipeRoutingGameTests::slotWindow),
            Map.entry("resonance_generator_four_block_range_and_bottom_port", PipesAndTanksGameTests::resonanceFourBlockRangeAndBottomPort),
            Map.entry("pressurized_tank_four_tiers_trimode_fluids_and_canisters", PipesAndTanksGameTests::pressurizedTankFourTiersAndCanisters),
            Map.entry("portable_energy_cell_four_tiers_and_upgrade_preservation", PipesAndTanksGameTests::portableEnergyCellFourTiersAndUpgrade),
            Map.entry("fluid_and_gas_pipes_routing_isolation_and_tiers", PipesAndTanksGameTests::fluidAndGasPipesRoutingAndIsolation),
            Map.entry("pipe_valve_redstone_oneway_rate_cap_and_filters", PipesAndTanksGameTests::pipeValveGatingDirectionRateAndFilter),
            Map.entry("level_emitter_fluid_and_gas_sensors_with_hysteresis", PipesAndTanksGameTests::levelEmitterFluidAndGasSensors),
            Map.entry("drive_security_void_journal_and_phase_isolation", PipesAndTanksGameTests::driveSecurityVoidJournalAndPhaseIsolation),
            Map.entry("canister_crafting_and_shift_interactions", PipesAndTanksGameTests::canisterCraftingAndShiftInteractions),
            Map.entry("shared_budgets_round_robin_multi_resource_and_arm_refresh", PipesAndTanksGameTests::sharedBudgetsRoundRobinMultiResourceAndArmRefresh),
            Map.entry("portable_cell_reentrancy_valve_nbt_migration_and_emitter_topology", PipesAndTanksGameTests::portableCellReentrancyValveNbtMigrationAndEmitterTopology),
            Map.entry("pass2_security_void_scaling_starvation_and_valve_protection", PipesAndTanksGameTests::pass2SecurityVoidScalingStarvationAndValveProtection),
            Map.entry("pipe_valve_ticket_33_to_34_demotion_closes_without_reloading", PipesAndTanksGameTests::pipeValveTicket33To34DemotionClosesWithoutReloading),
            Map.entry("rev2_sneak_right_click_and_tank_gui_slots", PipesAndTanksGameTests::rev2SneakRightClickAndTankGuiSlots),
            Map.entry("tank_fluid_matter_isolation_void_excess_and_canister_empty", PipesAndTanksGameTests::tankFluidMatterIsolationVoidExcessAndCanisterEmpty));

    /** Test-only registered transient component (skipped by persistent NBT codec, sent via StreamCodec). */
    private static final net.minecraft.core.component.DataComponentType<CompoundTag> TEST_TRANSIENT_COMPOUND =
            net.minecraft.core.component.DataComponentType.<CompoundTag>builder()
                    .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.COMPOUND_TAG)
                    .build();

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent public static void registerTestStorage(RegisterCapabilitiesEvent event) {
        PipeRoutingGameTests.registerTestStorage(event);
    }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
        event.register(Registries.DATA_COMPONENT_TYPE, helper -> helper.register(id("transient_compound"), TEST_TRANSIENT_COMPOUND));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("pipes_and_tanks_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 120, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static ChemicalTankBlockEntity placeTank(GameTestHelper h, BlockPos pos, PressurizedTankTier tier, Player owner) {
        h.setBlock(pos, ModContent.PRESSURIZED_TANKS.get(tier).get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(pos, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);
        return tank;
    }

    private static TransportPipeBlockEntity placePipe(GameTestHelper h, BlockPos pos, PipeMedium medium, PipeTier tier, Player owner) {
        var block = medium == PipeMedium.FLUID ? ModContent.FLUID_PIPES.get(tier).get() : ModContent.GAS_PIPES.get(tier).get();
        h.setBlock(pos, block.defaultBlockState());
        var pipe = h.getBlockEntity(pos, TransportPipeBlockEntity.class);
        pipe.placedBy(owner);
        TransportPipeBlock.refreshPipe(h.getLevel(), h.absolutePos(pos));
        TransportPipeBlock.refreshAround(h.getLevel(), h.absolutePos(pos));
        return pipe;
    }

    private static void resonanceFourBlockRangeAndBottomPort(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(5, 4, 5);
        // Place an Energy Cube directly underneath to verify the newly enabled BOTTOM port pushes FE!
        h.setBlock(pos.below(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState()
                .setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var cube = h.getBlockEntity(pos.below(), EnergyCubeBlockEntity.class);
        cube.placedBy(owner, ItemStack.EMPTY);

        // Place 4 Primal Ores at distances 2, 3, 4, and 5 blocks (all within base range 5) plus 1 ore at distance 6 (outside base range 5)
        h.setBlock(pos.offset(2, 0, 0), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, 3), PrimalContent.NETHER_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(-4, 0, 0), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(5, 0, 0), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, -6), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());

        h.setBlock(pos, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState()
                .setValue(MachineBlock.FACING, Direction.NORTH));
        var gen = h.getBlockEntity(pos, MachineBlockEntity.class);
        gen.placedBy(owner, ItemStack.EMPTY);

        var ores = PassiveGenerators.findResonanceOres(h.getLevel(), h.absolutePos(pos));
        h.assertTrue(ores.size() == 4, "Expected exactly 4 Primal Ores within base 5-block radius, found " + ores.size());
        var eval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.RESONANCE_GENERATOR);
        h.assertTrue(eval.rate() == 4 * PassiveGenerators.RESONANCE_PER_ORE,
                "Expected 512 FE/t from 4 ranged ores, got " + eval.rate());

        h.runAfterDelay(5, () -> {
            h.assertTrue(cube.energy() > 0L, "Resonance Generator BOTTOM port did not deliver FE to Energy Cube below");
            h.succeed();
        });
    }

    private static void pressurizedTankFourTiersAndCanisters(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var registries = h.getLevel().registryAccess();

        // 1. All 4 tank tiers have exact capacities and accept arbitrary vanilla Lava & patched fluids losslessly!
        int x = 1;
        for (var tier : PressurizedTankTier.values()) {
            var pos = new BlockPos(x++, 2, 2);
            var tank = placeTank(h, pos, tier, owner);
            h.assertTrue(tank.capacity() == tier.capacity(), tier.id() + " capacity mismatch");
            var cap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(pos), Direction.EAST);
            h.assertTrue(cap != null, tier.id() + " missing fluid capability");
            try (var tx = Transaction.openRoot()) {
                int inserted = cap.insert(FluidResource.of(Fluids.LAVA), 20_000, tx);
                h.assertTrue(inserted == 20_000, tier.id() + " refused lava: " + inserted);
                tx.commit();
            }
            h.assertTrue(cap.getResource(0).equals(FluidResource.of(Fluids.LAVA)) && cap.getAmountAsLong(0) == 20_000L,
                    tier.id() + " did not expose 20,000 mB Lava back through FluidHandler");
            try (var tx = Transaction.openRoot()) {
                int extracted = cap.extract(FluidResource.of(Fluids.LAVA), 5_000, tx);
                h.assertTrue(extracted == 5_000, tier.id() + " refused lava extract: " + extracted);
                tx.commit();
            }
            h.assertTrue(cap.getAmountAsLong(0) == 15_000L, tier.id() + " lava remainder mismatch");
        }

        // 2. Patched fluid DataComponents round-trip losslessly (separate from Water substance bridging)
        var patchPos = new BlockPos(1, 2, 5);
        var patchTank = placeTank(h, patchPos, PressurizedTankTier.REINFORCED, owner);
        var patchedWater = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Heavy Water")).build());
        var patchCap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(patchPos), Direction.WEST);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(patchCap.insert(patchedWater, 5_000, tx) == 5_000, "Tank refused patched fluid");
            tx.commit();
        }
        h.assertTrue(patchTank.storedFluid().equals(patchedWater) && patchTank.storedSubstance() == null,
                "Patched fluid must stay in storedFluid with exact components");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(patchCap.extract(patchedWater, 5_000, tx) == 5_000, "Tank could not extract patched fluid");
            tx.commit();
        }
        h.assertTrue(patchTank.storedAmount() == 0L, "Patched tank should be empty after extraction");

        // 3. Bidirectional Pressurized Canister across all 4 tiers (Fluid & Matter!)
        var canTankPos = new BlockPos(3, 2, 5);
        var canTank = placeTank(h, canTankPos, PressurizedTankTier.PRIMAL, owner);
        var canCap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(canTankPos), Direction.EAST);
        try (var tx = Transaction.openRoot()) {
            canCap.insert(FluidResource.of(Fluids.LAVA), 300_000, tx);
            tx.commit();
        }
        var resonantCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.RESONANT).get());
        h.assertTrue(canTank.interactCanister(owner, resonantCan), "Empty Resonant Canister failed to fill from Lava tank");
        var filledState = PressurizedCanisterData.read(resonantCan);
        h.assertTrue(filledState instanceof PressurizedCanisterData.State.Fluid f
                        && Identifier.withDefaultNamespace("lava").equals(f.fluidId()) && f.amount() == 256_000,
                "Resonant Canister should hold full 256,000 mB physical Lava, got " + filledState);
        h.assertTrue(canTank.storedAmount() == 44_000L, "Tank remainder after 256k draw should be 44,000, got " + canTank.storedAmount());
        // Deposit back into tank
        h.assertTrue(canTank.interactCanister(owner, resonantCan), "Filled Resonant Canister failed to deposit back into tank");
        h.assertTrue(PressurizedCanisterData.read(resonantCan) instanceof PressurizedCanisterData.State.Empty, "Canister should be empty after deposit");
        h.assertTrue(canTank.storedAmount() == 300_000L, "Tank should be back at exact 300,000 mB");

        // Also test State.Fluid canister via Capabilities.Fluid.ITEM & direct deposit into an empty Pressurized Tank!
        var fluidCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.REINFORCED).get());
        PressurizedCanisterData.writeFluid(fluidCan, Identifier.withDefaultNamespace("lava"), 64_000);
        var fluidCanCap = ItemAccess.forStack(fluidCan).getCapability(Capabilities.Fluid.ITEM);
        h.assertTrue(fluidCanCap != null && fluidCanCap.getResource(0).equals(FluidResource.of(Fluids.LAVA))
                        && fluidCanCap.getAmountAsLong(0) == 64_000L,
                "Fluid-mode Reinforced Canister must expose 64,000 mB Lava via FluidHandler");
        h.assertTrue(patchTank.interactCanister(owner, fluidCan), "Fluid-mode Reinforced Canister failed to deposit into empty tank");
        h.assertTrue(PressurizedCanisterData.read(fluidCan) instanceof PressurizedCanisterData.State.Empty, "Fluid canister not emptied");
        h.assertTrue(patchTank.storedAmount() == 64_000L, "Tank did not receive 64,000 mB from Fluid canister");

        // 4. Per-side port configuration enforcement (DISABLED blocks, FLUID_INPUT blocks extract, FLUID_OUTPUT blocks insert)
        var eastSide = MachinePortMode.Side.local(Direction.NORTH, Direction.EAST);
        h.assertTrue(canTank.setPortMode(owner, eastSide, MachinePortMode.DISABLED), "Could not disable EAST port");
        h.assertTrue(h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(canTankPos), Direction.EAST) == null,
                "DISABLED side still exposed fluid capability");
        h.assertTrue(canTank.setPortMode(owner, eastSide, MachinePortMode.FLUID_OUTPUT), "Could not set EAST to FLUID_OUTPUT");
        var outCap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(canTankPos), Direction.EAST);
        h.assertTrue(outCap != null, "FLUID_OUTPUT side missing fluid capability");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(outCap.insert(FluidResource.of(Fluids.LAVA), 1_000, tx) == 0, "FLUID_OUTPUT accepted fluid insert");
            h.assertTrue(outCap.extract(FluidResource.of(Fluids.LAVA), 1_000, tx) == 1_000, "FLUID_OUTPUT refused fluid extract");
        }

        // 5. Legacy v1 NBT schema migration loads cleanly without data loss
        CompoundTag legacyV1 = new CompoundTag();
        legacyV1.putInt("schema", 1);
        legacyV1.putString("owner", owner.getUUID().toString());
        legacyV1.putString("sub_id", "rematter:hydrogen");
        legacyV1.putString("sub_phase", "gas");
        legacyV1.putLong("amount", 12_345L);
        var loaded = new ChemicalTankBlockEntity(h.absolutePos(canTankPos), ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState());
        loaded.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, legacyV1));
        h.assertTrue(!loaded.locked() && BuiltinChemistry.HYDROGEN.equals(loaded.storedSubstance()) && loaded.storedAmount() == 12_345L,
                "Legacy v1 chemical_tank NBT failed to migrate cleanly");

        h.succeed();
    }

    private static void portableEnergyCellFourTiersAndUpgrade(GameTestHelper h) {
        var registries = h.getLevel().registryAccess();
        // Verify exact capabilities on all 4 tiers
        for (var tier : PortableEnergyCellTier.values()) {
            var stack = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(tier).get());
            var handler = ItemAccess.forStack(stack).getCapability(Capabilities.Energy.ITEM);
            h.assertTrue(handler != null, tier.id() + " missing item energy capability");
            h.assertTrue(handler.getCapacityAsLong() == tier.capacity(), tier.id() + " capability capacity mismatch");
            try (var tx = Transaction.openRoot()) {
                int inserted = handler.insert(tier.maxTransfer() * 2, tx);
                h.assertTrue(inserted == tier.maxTransfer(),
                        tier.id() + " should cap per-op insert at maxTransfer=" + tier.maxTransfer() + ", got " + inserted);
                tx.commit();
            }
        }

        // Verify EnergyUpgradeRecipe preserves stored FE & Auto-Charge from Basic -> Reinforced!
        var basic = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        PortableEnergyCellItem.setEnergy(basic, 3_500_000);
        PortableEnergyCellItem.setAutoCharge(basic, true);
        var recipeKey = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("rematter", "reinforced_portable_energy_cell"));
        RecipeHolder<?> holder = h.getLevel().getServer().getRecipeManager().byKey(recipeKey).orElse(null);
        h.assertTrue(holder != null && holder.value() instanceof EnergyUpgradeRecipe,
                "reinforced_portable_energy_cell must use EnergyUpgradeRecipe");
        var upgrade = (EnergyUpgradeRecipe) holder.value();
        var grid = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.LUMIVEX_INGOT.get()), new ItemStack(ModContent.REINFORCED_MATTER_CABLE.get()), new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                new ItemStack(ModContent.ENERGY_CORE.get()), basic, new ItemStack(ModContent.ENERGY_CORE.get()),
                ItemStack.EMPTY, new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), ItemStack.EMPTY));
        h.assertTrue(upgrade.matches(grid, h.getLevel()), "Upgrade grid did not match reinforced_portable_energy_cell recipe");
        ItemStack upgraded = upgrade.assemble(grid);
        h.assertTrue(upgraded.is(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.REINFORCED).get()),
                "Upgrade produced wrong item: " + upgraded);
        h.assertTrue(PortableEnergyCellItem.energy(upgraded) == 3_500_000,
                "Upgrade lost stored FE: " + PortableEnergyCellItem.energy(upgraded));
        h.assertTrue(PortableEnergyCellItem.autoCharge(upgraded), "Upgrade lost Auto-Charge toggle");

        h.succeed();
    }

    private static void fluidAndGasPipesRoutingAndIsolation(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // --- A. Fluid Pipe active extract (Reinforced = 8,000 mB/t) + straight axis_shape + live displayFluid ---
        var srcFluidPos = new BlockPos(1, 2, 2);
        var fp1Pos = new BlockPos(2, 2, 2);
        var fp2Pos = new BlockPos(3, 2, 2);
        var dstFluidPos = new BlockPos(4, 2, 2);
        var srcFluid = placeTank(h, srcFluidPos, PressurizedTankTier.REINFORCED, owner);
        var dstFluid = placeTank(h, dstFluidPos, PressurizedTankTier.REINFORCED, owner);
        var fp1 = placePipe(h, fp1Pos, PipeMedium.FLUID, PipeTier.REINFORCED, owner);
        var fp2 = placePipe(h, fp2Pos, PipeMedium.FLUID, PipeTier.REINFORCED, owner);
        h.assertTrue(fp1.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT), "Failed to set EXTRACT on fluid pipe");

        // Place a Gas Pipe and a Matter Cable directly adjacent to fp1 to prove ZERO cross-connection!
        var adjGasPos = fp1Pos.south();
        var adjCablePos = fp1Pos.north();
        placePipe(h, adjGasPos, PipeMedium.GAS, PipeTier.BASIC, owner);
        h.setBlock(adjCablePos, ModContent.MATTER_CABLE.get().defaultBlockState());

        TransportPipeBlock.refreshPipe(h.getLevel(), h.absolutePos(fp1Pos));
        TransportPipeBlock.refreshPipe(h.getLevel(), h.absolutePos(fp2Pos));
        var fp1State = h.getBlockState(fp1Pos);
        h.assertTrue(fp1.modeOn(Direction.SOUTH) == PipeConnectionMode.NONE,
                "Fluid Pipe illegally connected to adjacent Gas Pipe!");
        h.assertTrue(fp1.modeOn(Direction.NORTH) == PipeConnectionMode.NONE,
                "Fluid Pipe illegally connected to adjacent Matter Cable!");
        h.assertTrue(TransportPipeBlock.axisShape(fp1State) == PipeAxisShape.STRAIGHT_X,
                "Straight east-west Fluid Pipe should have STRAIGHT_X axis_shape, got " + TransportPipeBlock.axisShape(fp1State));

        // Seed 20,000 mB Lava into source tank
        try (var tx = Transaction.openRoot()) {
            srcFluid.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 20_000, tx);
            tx.commit();
        }

        // --- B. Gas Pipe active extract (Basic = 1,000 u/t) moving ReMatter Hydrogen ---
        var srcGasPos = new BlockPos(1, 2, 6);
        var gp1Pos = new BlockPos(2, 2, 6);
        var dstGasPos = new BlockPos(3, 2, 6);
        var srcGas = placeTank(h, srcGasPos, PressurizedTankTier.BASIC, owner);
        var dstGas = placeTank(h, dstGasPos, PressurizedTankTier.BASIC, owner);
        var gp1 = placePipe(h, gp1Pos, PipeMedium.GAS, PipeTier.BASIC, owner);
        h.assertTrue(gp1.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT), "Failed to set EXTRACT on gas pipe");
        try (var tx = Transaction.openRoot()) {
            srcGas.insertSubstance(BuiltinChemistry.HYDROGEN, 5_000L, tx);
            tx.commit();
        }

        // --- C. Simulated passive fluid push must have ZERO side effects (no displayFluid, no moved fluid) ---
        var simPipePos = new BlockPos(6, 2, 6);
        var simDstPos = new BlockPos(7, 2, 6);
        var simDst = placeTank(h, simDstPos, PressurizedTankTier.BASIC, owner);
        var simPipe = placePipe(h, simPipePos, PipeMedium.FLUID, PipeTier.BASIC, owner);
        var simPushCap = h.getLevel().getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(simPipePos), Direction.WEST);
        h.assertTrue(simPushCap != null, "Fluid pipe missing push capability");
        try (var sim = Transaction.openRoot()) {
            int accepted = simPushCap.insert(FluidResource.of(Fluids.LAVA), 500, sim);
            h.assertTrue(accepted == 500, "Simulated fluid push should report 500, got " + accepted);
            // deliberately NOT committing!
        }
        h.assertTrue(simDst.storedAmount() == 0L, "Aborted fluid push leaked fluid into destination tank");
        h.assertTrue(simPipe.displayFluid().isEmpty(), "Aborted fluid push leaked displayFluid visual onto glass pipe");

        h.runAfterDelay(2, () -> {
            // 2 ticks * 8,000 mB/t = 16,000 mB moved cleanly from 20,000 -> 4,000 remaining
            h.assertTrue(dstFluid.storedAmount() == 16_000L && srcFluid.storedAmount() == 4_000L,
                    "Expected 16,000 mB moved in 2 ticks at Reinforced rate, got dst=" + dstFluid.storedAmount() + " src=" + srcFluid.storedAmount());
            h.assertTrue(fp1.displayFluid().equals(FluidResource.of(Fluids.LAVA))
                            && fp2.displayFluid().equals(FluidResource.of(Fluids.LAVA)),
                    "Clear-glass Fluid Pipes did not record live displayFluid");
            h.assertTrue(dstGas.storedAmount() == 2_000L && srcGas.storedAmount() == 3_000L
                            && BuiltinChemistry.HYDROGEN.equals(dstGas.storedSubstance()),
                    "Expected 2,000 u Hydrogen moved in 2 ticks at Basic Gas Pipe rate, got dst=" + dstGas.storedAmount());
            h.succeed();
        });
    }

    private static void pipeValveGatingDirectionRateAndFilter(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var srcPos = new BlockPos(1, 2, 3);
        var p1Pos = new BlockPos(2, 2, 3);
        var valvePos = new BlockPos(3, 2, 3);
        var p2Pos = new BlockPos(4, 2, 3);
        var dstPos = new BlockPos(5, 2, 3);

        var src = placeTank(h, srcPos, PressurizedTankTier.BASIC, owner);
        var dst = placeTank(h, dstPos, PressurizedTankTier.BASIC, owner);
        var p1 = placePipe(h, p1Pos, PipeMedium.FLUID, PipeTier.BASIC, owner);
        h.setBlock(valvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var valve = h.getBlockEntity(valvePos, PipeValveBlockEntity.class);
        valve.placedBy(owner, ItemStack.EMPTY);
        placePipe(h, p2Pos, PipeMedium.FLUID, PipeTier.BASIC, owner);
        p1.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);

        try (var tx = Transaction.openRoot()) {
            src.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 10_000, tx);
            tx.commit();
        }

        // Sanitize filter deduplicates & caps at MAX_FILTER_ENTRIES (8)
        var manyIds = List.of(
                Identifier.withDefaultNamespace("water"), Identifier.withDefaultNamespace("water"),
                Identifier.withDefaultNamespace("lava"), Identifier.fromNamespaceAndPath("rematter", "hydrogen"),
                Identifier.fromNamespaceAndPath("rematter", "oxygen"), Identifier.fromNamespaceAndPath("rematter", "nitrogen"),
                Identifier.fromNamespaceAndPath("rematter", "chlorine"), Identifier.fromNamespaceAndPath("rematter", "steam"),
                Identifier.fromNamespaceAndPath("mekanism", "sulfuric_acid"), Identifier.fromNamespaceAndPath("mekanism", "brine"));
        var cleanIds = PipeValveBlockEntity.sanitizeFilter(manyIds);
        h.assertTrue(cleanIds.size() == PipeValveBlockEntity.MAX_FILTER_ENTRIES
                && !cleanIds.contains(Identifier.fromNamespaceAndPath("mekanism", "brine")),
                "sanitizeFilter did not deduplicate and cap at 8 entries");

        // Phase 1: REDSTONE_HIGH without signal blocks flow completely
        valve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.ONE_WAY,
                250, true, List.of(Identifier.withDefaultNamespace("water")));
        h.runAfterDelay(2, () -> {
            h.assertTrue(dst.storedAmount() == 0L, "Closed REDSTONE_HIGH valve leaked fluid: " + dst.storedAmount());

            // Phase 2: Power valve, but whitelist only allows minecraft:water -> Lava still blocked!
            h.setBlock(valvePos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            valve.refreshNow();
            h.runAfterDelay(2, () -> {
                h.assertTrue(dst.storedAmount() == 0L, "Whitelist [water] illegally passed Lava: " + dst.storedAmount());

                // Phase 3: Reverse valve to point WEST (blocking EAST flow in ONE_WAY mode) & whitelist Lava -> still blocked!
                valve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.ONE_WAY,
                        250, true, List.of(Identifier.withDefaultNamespace("lava")));
                valve.reverseDirection(owner); // FACING = WEST
                h.runAfterDelay(2, () -> {
                    h.assertTrue(dst.storedAmount() == 0L, "ONE_WAY valve pointing WEST leaked EAST-bound Lava: " + dst.storedAmount());

                    // Phase 4: Flip back to EAST -> exact 250 mB/t cap over 2 ticks = 500 mB!
                    valve.reverseDirection(owner); // FACING = EAST
                    h.runAfterDelay(2, () -> {
                        h.assertTrue(dst.storedAmount() == 500L && src.storedAmount() == 9_500L,
                                "Expected exact 500 mB across 2 ticks at 250 mB/t valve cap, got dst=" + dst.storedAmount());
                        h.succeed();
                    });
                });
            });
        });
    }

    private static void levelEmitterFluidAndGasSensors(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // --- Fluid Level Emitter attached to a Fluid Pipe network linking 2 Pressurized Tanks ---
        var t1Pos = new BlockPos(1, 2, 2);
        var fp1Pos = new BlockPos(2, 2, 2);
        var fp2Pos = new BlockPos(3, 2, 2);
        var t2Pos = new BlockPos(4, 2, 2);
        var emFluidPos = fp1Pos.above();

        var t1 = placeTank(h, t1Pos, PressurizedTankTier.BASIC, owner);
        var t2 = placeTank(h, t2Pos, PressurizedTankTier.BASIC, owner);
        placePipe(h, fp1Pos, PipeMedium.FLUID, PipeTier.BASIC, owner);
        placePipe(h, fp2Pos, PipeMedium.FLUID, PipeTier.BASIC, owner);

        h.setBlock(emFluidPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
        var emFluid = h.getBlockEntity(emFluidPos, MatterLevelEmitterBlockEntity.class);
        emFluid.placedBy(owner, ItemStack.EMPTY);
        emFluid.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 5_000L, false,
                true, 2_000L, Identifier.withDefaultNamespace("lava"));

        // Put 3,000 mB Lava in t1 and 3,000 mB Lava in t2 -> total 6,000 mB >= 5,000 -> emits!
        try (var tx = Transaction.openRoot()) {
            t1.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 3_000, tx);
            t2.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 3_000, tx);
            tx.commit();
        }
        emFluid.refreshOutputNow();
        h.assertTrue(emFluid.networkReady() && emFluid.observedStock() == 6_000L && emFluid.emitting(),
                "Fluid Level Emitter should observe 6,000 mB Lava and emit, got ready=" + emFluid.networkReady()
                        + " stock=" + emFluid.observedStock() + " emit=" + emFluid.emitting());

        // Drain t2 (3,000 mB remains, inside hysteresis deadband [2000, 5000)) -> stays latched ON!
        try (var tx = Transaction.openRoot()) {
            t2.internalFluidBridge().extract(0, FluidResource.of(Fluids.LAVA), 3_000, tx);
            tx.commit();
        }
        emFluid.refreshOutputNow();
        h.assertTrue(emFluid.observedStock() == 3_000L && emFluid.emitting(),
                "Fluid Level Emitter hysteresis should remain latched ON at 3,000 mB");

        // Drain 1,500 more from t1 -> 1,500 mB < 2,000 reset -> turns OFF!
        try (var tx = Transaction.openRoot()) {
            t1.internalFluidBridge().extract(0, FluidResource.of(Fluids.LAVA), 1_500, tx);
            tx.commit();
        }
        emFluid.refreshOutputNow();
        h.assertTrue(emFluid.observedStock() == 1_500L && !emFluid.emitting(),
                "Fluid Level Emitter should turn OFF below reset threshold 2,000 mB");

        // --- Gas Level Emitter attached directly to a Pressurized Tank holding Hydrogen ---
        var gTankPos = new BlockPos(2, 2, 6);
        var emGasPos = gTankPos.above();
        var gTank = placeTank(h, gTankPos, PressurizedTankTier.BASIC, owner);
        h.setBlock(emGasPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.SOUTH));
        var emGas = h.getBlockEntity(emGasPos, MatterLevelEmitterBlockEntity.class);
        emGas.placedBy(owner, ItemStack.EMPTY);
        emGas.configure(MatterLevelEmitterBlockEntity.SensorMode.GAS_LEVEL, null, 4_000L, false,
                false, 0L, Identifier.fromNamespaceAndPath("rematter", "hydrogen"));

        try (var tx = Transaction.openRoot()) {
            gTank.insertSubstance(BuiltinChemistry.HYDROGEN, 4_500L, tx);
            tx.commit();
        }
        emGas.refreshOutputNow();
        h.assertTrue(emGas.networkReady() && emGas.observedStock() == 4_500L && emGas.emitting(),
                "Gas Level Emitter should observe 4,500 u Hydrogen and emit, got ready=" + emGas.networkReady()
                        + " stock=" + emGas.observedStock() + " emit=" + emGas.emitting());

        h.succeed();
    }

    /** P0-1, P0-2, P1-1, P1-2: Drive security & automation gate, void-cell journal abort safety, end-to-end pipe/valve security & handler invalidation, and strict GAS phase isolation. */
    private static void driveSecurityVoidJournalAndPhaseIsolation(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var bob = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var trustData = SecurityTrustSavedData.get(level.getServer());

        // --- P0-1: Alice's PRIVATE Drive with automation OFF (and ON) vs Bob's Gas Pipe (EXTRACT + INSERT) ---
        var drivePos = new BlockPos(1, 2, 2);
        var bobPipePos = new BlockPos(2, 2, 2);
        var bobTankPos = new BlockPos(3, 2, 2);
        h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var drive = h.getBlockEntity(drivePos, MachineBlockEntity.class);
        drive.placedBy(alice, ItemStack.EMPTY);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.assertTrue(drive.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets Drive PRIVATE");
        h.assertTrue(!drive.automation(), "Drive automation starts OFF");
        drive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 5_000L));

        var bobPipe = placePipe(h, bobPipePos, PipeMedium.GAS, PipeTier.BASIC, bob);
        var bobTank = placeTank(h, bobTankPos, PressurizedTankTier.BASIC, bob);
        bobPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        bobPipe.serverTick();
        h.assertTrue(bobTank.storedAmount() == 0L && drive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 5_000L,
                "P0-1: Foreign Gas Pipe drained PRIVATE Drive with automation OFF!");

        // Even with automation ON, PRIVATE Drive still rejects Bob's pipe (both extract and push!)
        drive.toggleAutomation();
        bobPipe.serverTick();
        h.assertTrue(bobTank.storedAmount() == 0L && drive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 5_000L,
                "P0-1: Foreign Gas Pipe drained PRIVATE Drive with automation ON!");
        try (var tx = Transaction.openRoot()) {
            long pushed = PipeNetwork.pushGasTransactional(level, h.absolutePos(bobPipePos), Direction.EAST,
                    new PipeNetwork.AccessContext(bob.getUUID(), SecurityMode.PUBLIC),
                    BuiltinChemistry.HYDROGEN, null, 1_000L, tx);
            h.assertTrue(pushed == 0L, "P0-1: Foreign Gas Pipe pushed into PRIVATE Drive: " + pushed);
        }
        h.assertTrue(drive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 5_000L, "Drive stock changed after rejected foreign push");

        // Switch Drive to TRUSTED: untrusted Bob blocked -> trust Bob (Bob's PUBLIC pipe STILL blocked by visibility!)
        // -> Bob's TRUSTED pipe with mutual trust transfers cleanly -> revoke trust -> blocked again!
        h.assertTrue(drive.setSecurityMode(alice, SecurityMode.TRUSTED), "Alice sets Drive TRUSTED");
        bobPipe.serverTick();
        h.assertTrue(bobTank.storedAmount() == 0L, "Untrusted Bob must not extract from TRUSTED Drive");

        trustData.add(alice.getUUID(), bob.getUUID(), "Bob");
        trustData.add(bob.getUUID(), alice.getUUID(), "Alice");
        try {
            // Even when trusted, a PUBLIC pipe must NEVER inherit owner rights into a TRUSTED Drive!
            TransportPipeBlock.refreshPipe(level, h.absolutePos(bobPipePos));
            bobPipe.serverTick();
            h.assertTrue(bobTank.storedAmount() == 0L,
                    "P1-1: Bob's PUBLIC pipe illegally accessed Alice's TRUSTED Drive!");

            h.assertTrue(bobPipe.setSecurityMode(bob, SecurityMode.TRUSTED), "Bob sets pipe TRUSTED");
            TransportPipeBlock.refreshPipe(level, h.absolutePos(bobPipePos));
            bobPipe.serverTick();
            h.assertTrue(bobTank.storedAmount() == 1_000L && drive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 4_000L,
                    "Trusted Bob's TRUSTED pipe should extract 1,000 u H2 from TRUSTED Drive, got tank=" + bobTank.storedAmount());
        } finally {
            trustData.remove(alice.getUUID(), bob.getUUID());
            trustData.remove(bob.getUUID(), alice.getUUID());
        }
        // After trust revoked, direct push right away is rejected cleanly:
        try (var tx = Transaction.openRoot()) {
            long afterRevoke = PipeNetwork.pushGasTransactional(level, h.absolutePos(bobPipePos), Direction.EAST,
                    new PipeNetwork.AccessContext(bob.getUUID(), SecurityMode.TRUSTED),
                    BuiltinChemistry.HYDROGEN, null, 500L, tx);
            h.assertTrue(afterRevoke == 0L, "Revoked Bob must be blocked from pushing into TRUSTED Drive");
        }

        // --- P0-2: Live Drive with full cell + H2 Void Cell — aborted gas insert must NOT delete existing stock! ---
        var voidDrivePos = new BlockPos(1, 2, 5);
        h.setBlock(voidDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var voidDrive = h.getBlockEntity(voidDrivePos, MachineBlockEntity.class);
        voidDrive.placedBy(alice, ItemStack.EMPTY);
        voidDrive.toggleAutomation();
        ItemStack normalCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
        ItemStack voidCell = new ItemStack(ModContent.VOID_MATTER_CELL.get());
        voidCell.set(CellPartitionData.TYPE.get(), CellPartitionData.allowOnly(List.of(BuiltinChemistry.HYDROGEN)));
        voidDrive.setItem(voidDrive.cellSlotForBay(0), normalCell);
        voidDrive.setItem(voidDrive.cellSlotForBay(1), voidCell);
        voidDrive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 4_000_000L)); // completely fill 4M cell
        try (var sim = Transaction.openRoot()) {
            long acc = PipeNetwork.insertGasIntoEndpoint(level, h.absolutePos(voidDrivePos), Direction.EAST,
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                    BuiltinChemistry.HYDROGEN, null, 1_000L, sim);
            h.assertTrue(acc == 1_000L, "Void-backed Drive should accept 1,000 u overflow, got " + acc);
            // deliberately ABORT!
        }
        h.assertTrue(voidDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 4_000_000L,
                "P0-2: Aborted void-overflow gas insert deleted existing H2 from full Drive cell! Left="
                        + voidDrive.matterStore().amount(BuiltinChemistry.HYDROGEN));

        // --- P1-1: Pipe & Valve security chain, cached handler revocation, and PRIVATE pipe display_fluid redaction ---
        var bobFluidPipePos = new BlockPos(5, 2, 2);
        var alicePrivPipePos = new BlockPos(6, 2, 2);
        var alicePubTankPos = new BlockPos(7, 2, 2);
        var bobFluidPipe = placePipe(h, bobFluidPipePos, PipeMedium.FLUID, PipeTier.BASIC, bob);
        var alicePrivPipe = placePipe(h, alicePrivPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var alicePubTank = placeTank(h, alicePubTankPos, PressurizedTankTier.BASIC, alice);
        alicePrivPipe.markFluidFlow(FluidResource.of(Fluids.LAVA));
        var cachedPipeHandler = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(alicePrivPipePos), Direction.WEST);
        h.assertTrue(cachedPipeHandler != null, "PUBLIC pipe should expose fluid capability");
        h.assertTrue(alicePrivPipe.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets her pipe PRIVATE");

        // PRIVATE pipe's update tag MUST redact display_fluid!
        CompoundTag pipeTag = alicePrivPipe.getUpdateTag(level.registryAccess());
        h.assertTrue(!pipeTag.contains("display_fluid"), "P1-1: PRIVATE Fluid Pipe leaked display_fluid in update tag!");

        // Cached handler obtained BEFORE switching to PRIVATE must now be completely inert!
        h.assertTrue(!cachedPipeHandler.isValid(0, FluidResource.of(Fluids.LAVA)), "Cached handler must reject after pipe became PRIVATE");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedPipeHandler.insert(0, FluidResource.of(Fluids.LAVA), 500, tx) == 0,
                    "P1-1: Cached Fluid Pipe handler still routed after switching to PRIVATE!");
        }
        // Bob pushing through Bob's PUBLIC pipe CANNOT traverse Alice's PRIVATE pipe to reach Alice's PUBLIC tank!
        try (var tx = Transaction.openRoot()) {
            int leaked = PipeNetwork.pushFluidTransactional(level, h.absolutePos(bobFluidPipePos), Direction.WEST,
                    new PipeNetwork.AccessContext(bob.getUUID(), SecurityMode.PUBLIC),
                    FluidResource.of(Fluids.LAVA), 500, tx);
            h.assertTrue(leaked == 0, "P1-1: Bob's PUBLIC pipe traversed Alice's PRIVATE pipe to reach tank: " + leaked);
        }
        h.assertTrue(alicePubTank.storedAmount() == 0L, "Alice's tank behind PRIVATE pipe received fluid");

        // --- P1-2: Gas Pipe MUST NOT extract liquid Water or Lava from Tanks, and GAS_LEVEL Emitter MUST NOT count liquids ---
        var waterTankPos = new BlockPos(5, 2, 5);
        var gasPipePos = new BlockPos(6, 2, 5);
        var gasDstPos = new BlockPos(7, 2, 5);
        var waterTank = placeTank(h, waterTankPos, PressurizedTankTier.BASIC, alice);
        var gasPipe = placePipe(h, gasPipePos, PipeMedium.GAS, PipeTier.BASIC, alice);
        var gasDst = placeTank(h, gasDstPos, PressurizedTankTier.BASIC, alice);
        gasPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        try (var tx = Transaction.openRoot()) {
            waterTank.insertSubstance(BuiltinChemistry.WATER, 2_000, tx);
            tx.commit();
        }
        h.assertTrue(BuiltinChemistry.WATER.equals(waterTank.storedSubstance()) && waterTank.storedFluid().isEmpty()
                        && waterTank.storedAmount() == 2_000L,
                "Liquid Matter Water should remain strictly storedSubstance");
        gasPipe.serverTick();
        h.assertTrue(gasDst.storedAmount() == 0L && waterTank.storedAmount() == 2_000L,
                "P1-2: Gas Pipe illegally extracted liquid Matter Water from Pressurized Tank!");
        var gasMeasure = PipeNetwork.measureGasFromSides(level, h.absolutePos(waterTankPos.above()),
                List.of(Direction.DOWN), new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(gasMeasure.connected() && gasMeasure.amount() == 0L,
                "P1-2: GAS_LEVEL Emitter illegally counted liquid Matter Water: " + gasMeasure.amount());

        // P1-2: Unknown external chemical loaded from NBT locks Tank (cannot clear/break/extract) & preserves raw NBT verbatim!
        CompoundTag extNbt = new CompoundTag();
        extNbt.putInt("schema", 2);
        extNbt.putString("owner", alice.getUUID().toString());
        extNbt.putString("ext_chem", "fakemod:mystery_gas");
        extNbt.putLong("amount", 777L);
        gasDst.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), extNbt));
        h.assertTrue(gasDst.locked() && !gasDst.canRemove(alice),
                "P1-2: Tank with unresolvable ext_chem must lock and block removal");
        h.assertTrue(!MachineProtection.canBreak(level, h.absolutePos(gasDstPos), h.getBlockState(gasDstPos), gasDst, alice)
                        && MachineProtection.withstandsExplosion(level, h.absolutePos(gasDstPos)),
                "P1-2: Locked unknown ext_chem tank must be protected from break and explosion");
        gasDst.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        gasPipe.setSideOverride(Direction.WEST, PipeSideOverride.AUTO);
        gasPipe.setSideOverride(Direction.EAST, PipeSideOverride.EXTRACT);
        gasPipe.serverTick();
        CompoundTag savedExt = gasDst.saveWithoutMetadata(level.registryAccess());
        h.assertTrue("fakemod:mystery_gas".equals(savedExt.getStringOr("ext_chem", ""))
                        && savedExt.getLongOr("amount", 0L) == 777L,
                "P1-2: Unknown ext_chem was cleared or lost instead of preserved verbatim: " + savedExt);

        h.succeed();
    }

    /** P0-4 & P1-6: CanisterShapedRecipe protects filled/locked canisters & real Shift+RightClick works with occupied offhand across all 4 tiers. */
    private static void canisterCraftingAndShiftInteractions(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var bob = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var recipes = level.getServer().getRecipeManager();

        // --- P0-4a: Tank recipe REJECTS filled Matter, filled Fluid, and Locked canisters; ACCEPTS empty canister ---
        var tankRecipeKey = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("rematter", "pressurized_tank"));
        RecipeHolder<?> tankHolder = recipes.byKey(tankRecipeKey).orElse(null);
        h.assertTrue(tankHolder != null && tankHolder.value() instanceof CanisterShapedRecipe,
                "pressurized_tank must use CanisterShapedRecipe");
        var tankRecipe = (CanisterShapedRecipe) tankHolder.value();

        var mintCrystal = BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("rematter", "mint_matrix_crystal"));
        var violetCrystal = BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("rematter", "violet_matrix_crystal"));
        java.util.function.Function<ItemStack, CraftingInput> tankGrid = can -> CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.RHEVON_INGOT.get()), can, new ItemStack(ModContent.RHEVON_INGOT.get()),
                new ItemStack(Items.GLASS), new ItemStack(ModContent.PRESSURE_SEAL.get()), new ItemStack(Items.GLASS),
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.MACHINE_FRAME.get()), new ItemStack(ModContent.RHEVON_INGOT.get())));

        var emptyBasic = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        var filledMatterBasic = emptyBasic.copy();
        PressurizedCanisterData.writeMatter(filledMatterBasic, BuiltinChemistry.HYDROGEN, 5_000);
        var filledFluidBasic = emptyBasic.copy();
        PressurizedCanisterData.writeFluid(filledFluidBasic, Identifier.withDefaultNamespace("lava"), 5_000);
        var lockedFutureBasic = emptyBasic.copy();
        CompoundTag futureTag = new CompoundTag();
        futureTag.putInt("schema", 99);
        futureTag.putInt("amount", 100);
        lockedFutureBasic.set(PressurizedCanisterData.TYPE.get(), new PressurizedCanisterData(futureTag));

        h.assertTrue(tankRecipe.matches(tankGrid.apply(emptyBasic), level), "Tank recipe should accept empty canister");
        h.assertTrue(!tankRecipe.matches(tankGrid.apply(filledMatterBasic), level), "P0-4: Tank recipe accepted filled Matter canister!");
        h.assertTrue(!tankRecipe.matches(tankGrid.apply(filledFluidBasic), level), "P0-4: Tank recipe accepted filled Fluid canister!");
        h.assertTrue(!tankRecipe.matches(tankGrid.apply(lockedFutureBasic), level), "P0-4: Tank recipe accepted locked/future-schema canister!");

        // --- P0-4b: Canister Tier Upgrade (Resonant -> Primal) preserves Matter & Fluid and REJECTS Locked ---
        var upgKey = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath("rematter", "primal_pressurized_canister"));
        RecipeHolder<?> upgHolder = recipes.byKey(upgKey).orElse(null);
        h.assertTrue(upgHolder != null && upgHolder.value() instanceof CanisterShapedRecipe,
                "primal_pressurized_canister must use CanisterShapedRecipe");
        var upgRecipe = (CanisterShapedRecipe) upgHolder.value();

        java.util.function.Function<ItemStack, CraftingInput> upgGrid = can -> CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(PrimalContent.PRIMAL_MATRIX_CORE.get()), ItemStack.EMPTY,
                new ItemStack(violetCrystal), can, new ItemStack(ModContent.RESONANT_CIRCUIT.get()),
                new ItemStack(ModContent.PARTICLE_RESONATOR.get()), new ItemStack(ModContent.PRESSURE_SEAL.get()), new ItemStack(ModContent.PARTICLE_RESONATOR.get())));

        var resonantMatter = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.RESONANT).get());
        PressurizedCanisterData.writeMatter(resonantMatter, BuiltinChemistry.HYDROGEN, 256_000);
        h.assertTrue(upgRecipe.matches(upgGrid.apply(resonantMatter), level), "Upgrade should match filled Resonant Matter canister");
        ItemStack primalOutMatter = upgRecipe.assemble(upgGrid.apply(resonantMatter));
        h.assertTrue(PressurizedCanisterData.read(primalOutMatter) instanceof PressurizedCanisterData.State.Matter m
                && BuiltinChemistry.HYDROGEN.equals(m.key()) && m.amount() == 256_000,
                "P0-4: Primal Canister upgrade lost 256,000 u Hydrogen!");

        var resonantFluid = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.RESONANT).get());
        PressurizedCanisterData.writeFluid(resonantFluid, Identifier.withDefaultNamespace("lava"), 128_000);
        h.assertTrue(upgRecipe.matches(upgGrid.apply(resonantFluid), level), "Upgrade should match filled Resonant Fluid canister");
        ItemStack primalOutFluid = upgRecipe.assemble(upgGrid.apply(resonantFluid));
        h.assertTrue(PressurizedCanisterData.read(primalOutFluid) instanceof PressurizedCanisterData.State.Fluid f
                && Identifier.withDefaultNamespace("lava").equals(f.fluidId()) && f.amount() == 128_000,
                "P0-4: Primal Canister upgrade lost 128,000 mB Lava!");

        var resonantLocked = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.RESONANT).get());
        resonantLocked.set(PressurizedCanisterData.TYPE.get(), new PressurizedCanisterData(futureTag));
        h.assertTrue(!upgRecipe.matches(upgGrid.apply(resonantLocked), level), "P0-4: Upgrade accepted locked/future-schema canister!");

        // --- P1-6 & Rev 3 P1-2: Real Shift+RightClick through FULL ServerPlayerGameMode.useItemOn() across ALL 4 tiers + occupied offhand + claim veto! ---
        var tankPos = new BlockPos(2, 2, 2);
        var absTankPos = h.absolutePos(tankPos);
        var tank = placeTank(h, tankPos, PressurizedTankTier.PRIMAL, alice);
        try (var tx = Transaction.openRoot()) {
            tank.insertSubstance(BuiltinChemistry.HYDROGEN, 2_000_000L, tx);
            tx.commit();
        }
        var fakeAlice = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level, alice.getGameProfile());
        var fakeBob = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level, bob.getGameProfile());
        fakeAlice.setPos(Vec3.atCenterOf(absTankPos));
        fakeBob.setPos(Vec3.atCenterOf(absTankPos));
        fakeAlice.setShiftKeyDown(true);
        // Occupy offhand with an ordinary block item (which does NOT bypass sneak in Vanilla!)
        fakeAlice.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.COBBLESTONE));
        try {
            // Rev 3 P1-2: Claim veto (useBlock=FALSE, useItem=DEFAULT) MUST block Shift+RightClick Canister on PUBLIC tank!
            java.util.function.Consumer<net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock> claimVeto =
                    e -> {
                        if (e.getPos().equals(absTankPos)) {
                            e.setUseBlock(net.minecraft.util.TriState.FALSE);
                        }
                    };
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                    net.neoforged.bus.api.EventPriority.HIGH, false,
                    net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock.class, claimVeto);
            try {
                ItemStack vetoCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
                fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, vetoCan);
                var vetoHit = new BlockHitResult(Vec3.atCenterOf(absTankPos), Direction.UP, absTankPos, false);
                fakeAlice.gameMode.useItemOn(fakeAlice, level, vetoCan, InteractionHand.MAIN_HAND, vetoHit);
                h.assertTrue(tank.storedAmount() == 2_000_000L && PressurizedCanisterItem.storedAmount(vetoCan) == 0,
                        "P1-2: Shift+RightClick Canister drained claim-protected PUBLIC tank despite useBlock=FALSE veto!");
            } finally {
                net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(claimVeto);
            }

            // Without claim veto, full ServerPlayerGameMode.useItemOn() with Cobblestone in offhand tops up ALL 4 tiers!
            for (var tier : PressurizedCanisterTier.values()) {
                ItemStack halfFilled = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(tier).get());
                PressurizedCanisterData.writeMatter(halfFilled, BuiltinChemistry.HYDROGEN, 1_000);
                fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, halfFilled);
                var hit = new BlockHitResult(Vec3.atCenterOf(absTankPos), Direction.UP, absTankPos, false);
                InteractionResult res = fakeAlice.gameMode.useItemOn(fakeAlice, level, halfFilled, InteractionHand.MAIN_HAND, hit);
                h.assertTrue(res == InteractionResult.SUCCESS, "P1-6: Shift+RightClick did not intercept for " + tier.id());
                h.assertTrue(PressurizedCanisterItem.storedAmount(fakeAlice.getMainHandItem()) == tier.capacity(),
                        "P1-6: Shift+RightClick with occupied offhand failed to top up " + tier.id()
                                + ", got " + PressurizedCanisterItem.storedAmount(fakeAlice.getMainHandItem()));
            }

            // Bob sneaking on Alice's PRIVATE tank via full useItemOn must be denied cleanly without touching tank stock
            h.assertTrue(tank.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets tank PRIVATE");
            long stockBefore = tank.storedAmount();
            fakeBob.setShiftKeyDown(true);
            ItemStack bobCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
            fakeBob.setItemInHand(InteractionHand.MAIN_HAND, bobCan);
            var privHit = new BlockHitResult(Vec3.atCenterOf(absTankPos), Direction.UP, absTankPos, false);
            fakeBob.gameMode.useItemOn(fakeBob, level, bobCan, InteractionHand.MAIN_HAND, privHit);
            h.assertTrue(tank.storedAmount() == stockBefore && PressurizedCanisterItem.storedAmount(bobCan) == 0,
                    "P1-6: Bob's Shift+RightClick bypassed PRIVATE tank protection!");

            // Shift+RightClick on Matter Drive with occupied offhand via full useItemOn pulls gas cleanly
            var drivePos = new BlockPos(4, 2, 2);
            var absDrivePos = h.absolutePos(drivePos);
            h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
            var drive = h.getBlockEntity(drivePos, MachineBlockEntity.class);
            drive.placedBy(alice, ItemStack.EMPTY);
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            drive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 50_000L));
            fakeAlice.setPos(Vec3.atCenterOf(absDrivePos));
            ItemStack emptyReinf = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.REINFORCED).get());
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, emptyReinf);
            var driveHit = new BlockHitResult(Vec3.atCenterOf(absDrivePos), Direction.EAST, absDrivePos, false);
            InteractionResult dRes = fakeAlice.gameMode.useItemOn(fakeAlice, level, emptyReinf, InteractionHand.MAIN_HAND, driveHit);
            h.assertTrue(dRes == InteractionResult.SUCCESS && PressurizedCanisterItem.storedAmount(emptyReinf) == 50_000,
                    "P1-6: Shift+RightClick with occupied offhand failed to extract from Drive, got " + PressurizedCanisterItem.storedAmount(emptyReinf));
        } finally {
            fakeAlice.setShiftKeyDown(false);
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            fakeBob.setShiftKeyDown(false);
            fakeBob.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        }

        h.succeed();
    }

    /** P1-3, P2-1, P2-3, P2-4: Shared per-node tick budgets (branched valve & double push), transactional RR cursor, multi-resource candidate skipping, and live port-change arm recovery. */
    private static void sharedBudgetsRoundRobinMultiResourceAndArmRefresh(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();

        // --- P1-3a: 1,000 mB push -> Basic Pipe -> 100 mB/t Valve -> fork to Tank A & Tank B => exact 100 mB total! ---
        var pInPos = new BlockPos(1, 2, 2);
        var valvePos = new BlockPos(2, 2, 2);
        var pForkPos = new BlockPos(3, 2, 2);
        var tankAPos = new BlockPos(3, 2, 1);
        var tankBPos = new BlockPos(3, 2, 3);
        placePipe(h, pInPos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        h.setBlock(valvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var valve = h.getBlockEntity(valvePos, PipeValveBlockEntity.class);
        valve.placedBy(alice, ItemStack.EMPTY);
        valve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, 100, false, List.of());
        placePipe(h, pForkPos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var tankA = placeTank(h, tankAPos, PressurizedTankTier.BASIC, alice);
        var tankB = placeTank(h, tankBPos, PressurizedTankTier.BASIC, alice);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(pInPos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(pForkPos));

        var pushCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(pInPos), Direction.WEST);
        h.assertTrue(pushCap != null, "Missing Fluid Pipe push cap");
        try (var tx = Transaction.openRoot()) {
            int moved = pushCap.insert(FluidResource.of(Fluids.LAVA), 1_000, tx);
            h.assertTrue(moved == 100, "P1-3: Branched 100 mB/t Valve moved " + moved + " instead of exact 100 mB!");
            // A second push inside the SAME root tx must also see 0 remaining valve budget!
            int second = pushCap.insert(FluidResource.of(Fluids.LAVA), 500, tx);
            h.assertTrue(second == 0, "P1-3: Second push in same root exceeded Valve cap: " + second);
            tx.commit();
        }
        h.assertTrue(tankA.storedAmount() + tankB.storedAmount() == 100L,
                "P1-3: Combined forked tanks exceeded 100 mB/t Valve cap: " + (tankA.storedAmount() + tankB.storedAmount()));

        // --- P1-3b: Two sequential 600 mB pushes in SAME tick through ONE Basic Pipe (1,000 mB/t) => exact 1,000 mB! ---
        var pCapPos = new BlockPos(5, 2, 2);
        var pCapDstPos = new BlockPos(6, 2, 2);
        placePipe(h, pCapPos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var pCapDst = placeTank(h, pCapDstPos, PressurizedTankTier.BASIC, alice);
        var pCapHandler = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(pCapPos), Direction.WEST);
        try (var tx1 = Transaction.openRoot()) {
            h.assertTrue(pCapHandler.insert(FluidResource.of(Fluids.LAVA), 600, tx1) == 600, "First 600 mB push failed");
            tx1.commit();
        }
        try (var tx2 = Transaction.openRoot()) {
            int second = pCapHandler.insert(FluidResource.of(Fluids.LAVA), 600, tx2);
            h.assertTrue(second == 400, "P1-3: Second push in same tick should cap at remaining 400 mB, got " + second);
            tx2.commit();
        }
        h.assertTrue(pCapDst.storedAmount() == 1_000L, "P1-3: Pipe moved > 1,000 mB in a single tick: " + pCapDst.storedAmount());

        // --- P2-1: Aborted simulation MUST NOT advance Round-Robin cursor! ---
        var rrPipePos = new BlockPos(1, 2, 5);
        var rrA = placeTank(h, rrPipePos.north(), PressurizedTankTier.BASIC, alice);
        var rrB = placeTank(h, rrPipePos.south(), PressurizedTankTier.BASIC, alice);
        placePipe(h, rrPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var ctrlPipePos = new BlockPos(3, 2, 5);
        var ctrlA = placeTank(h, ctrlPipePos.north(), PressurizedTankTier.BASIC, alice);
        var ctrlB = placeTank(h, ctrlPipePos.south(), PressurizedTankTier.BASIC, alice);
        placePipe(h, ctrlPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);

        var rrCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(rrPipePos), Direction.WEST);
        var ctrlCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(ctrlPipePos), Direction.WEST);
        // Simulate and ABORT on rrCap
        try (var sim = Transaction.openRoot()) {
            h.assertTrue(rrCap.insert(FluidResource.of(Fluids.LAVA), 200, sim) == 200, "RR sim failed");
        }
        // Now commit identical 200 mB on BOTH rrCap and ctrlCap -> exact same target must receive it!
        try (var tx = Transaction.openRoot()) {
            rrCap.insert(FluidResource.of(Fluids.LAVA), 200, tx);
            ctrlCap.insert(FluidResource.of(Fluids.LAVA), 200, tx);
            tx.commit();
        }
        h.assertTrue(rrA.storedAmount() == ctrlA.storedAmount() && rrB.storedAmount() == ctrlB.storedAmount(),
                "P2-1: Aborted simulation shifted Round-Robin cursor! rr=(" + rrA.storedAmount() + "," + rrB.storedAmount()
                        + ") vs ctrl=(" + ctrlA.storedAmount() + "," + ctrlB.storedAmount() + ")");

        // --- P2-3: Multi-resource Drive (H2 + O2) with Valve whitelisting ONLY O2 must skip H2 and deliver O2 in 1 tick! ---
        var multiDrivePos = new BlockPos(5, 2, 5);
        var multiPipe1Pos = new BlockPos(6, 2, 5);
        var multiValvePos = new BlockPos(7, 2, 5);
        var multiDstPos = new BlockPos(8, 2, 5);
        h.setBlock(multiDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var multiDrive = h.getBlockEntity(multiDrivePos, MachineBlockEntity.class);
        multiDrive.placedBy(alice, ItemStack.EMPTY);
        multiDrive.toggleAutomation();
        multiDrive.setItem(multiDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        multiDrive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 5_000L, BuiltinChemistry.OXYGEN, 5_000L));
        var multiPipe1 = placePipe(h, multiPipe1Pos, PipeMedium.GAS, PipeTier.BASIC, alice);
        h.setBlock(multiValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var multiValve = h.getBlockEntity(multiValvePos, PipeValveBlockEntity.class);
        multiValve.placedBy(alice, ItemStack.EMPTY);
        multiValve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL,
                0, true, List.of(Identifier.fromNamespaceAndPath("rematter", "oxygen")));
        var multiDst = placeTank(h, multiDstPos, PressurizedTankTier.BASIC, alice);
        multiPipe1.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        multiPipe1.serverTick();
        h.assertTrue(BuiltinChemistry.OXYGEN.equals(multiDst.storedSubstance()) && multiDst.storedAmount() == 1_000L,
                "P2-3: Filtered first gas (H2) starved second gas (O2)! dst=" + multiDst.storedSubstance() + " amt=" + multiDst.storedAmount());

        // --- P2-4: Tank port DISABLED -> place Pipe (NONE) -> re-enable Tank port -> Pipe arm IMMEDIATELY restores! ---
        var armTankPos = new BlockPos(1, 2, 8);
        var armPipePos = new BlockPos(2, 2, 8);
        var armTank = placeTank(h, armTankPos, PressurizedTankTier.BASIC, alice);
        var eastLocal = MachinePortMode.Side.local(Direction.NORTH, Direction.EAST);
        h.assertTrue(armTank.setPortMode(alice, eastLocal, MachinePortMode.DISABLED), "Disable tank EAST port");
        var armPipe = placePipe(h, armPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        h.assertTrue(armPipe.modeOn(Direction.WEST) == PipeConnectionMode.NONE, "Pipe should not connect to DISABLED tank port");
        h.assertTrue(armTank.setPortMode(alice, eastLocal, MachinePortMode.AUTOMATIC), "Re-enable tank EAST port");
        h.assertTrue(armPipe.modeOn(Direction.WEST) == PipeConnectionMode.NORMAL,
                "P2-4: Pipe arm did not automatically restore when Tank port was re-enabled! mode=" + armPipe.modeOn(Direction.WEST));

        h.succeed();
    }

    /** P1-4, P1-5, P1-7, P1-8, P2-2, P2-5, P2-6, Migration: Atomic Portable Cell vs commit-callback attack, Valve unknown NBT lock & Spectator guard, chemical_tank registry alias + loadStatic migration, Industrial 2-port deduplication, chained Valve sensing, canonical Mekanism filter & normalized overflow-safe Emitter. */
    private static void portableCellReentrancyValveNbtMigrationAndEmitterTopology(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var spectator = h.makeMockPlayer(GameType.SPECTATOR);
        var level = h.getLevel();
        var registries = level.registryAccess();

        // --- P1-8: Atomic Portable Energy Cell vs adversarial onRootCommit callback trying to re-extract from same slot! ---
        ItemStack battery = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        PortableEnergyCellItem.setEnergy(battery, 1_000);
        PortableEnergyCellItem.setAutoCharge(battery, true);
        alice.getInventory().setItem(0, battery);
        var invWrapper = VanillaContainerWrapper.of(alice.getInventory());
        ItemAccess slot0Access = ItemAccess.forHandlerIndexStrict(invWrapper, 0);

        int[] sinkEnergy = {0};
        int[] callbackStolen = {0};
        var adversarialSink = new EnergyHandler() {
            private final SnapshotJournal<Integer> j = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return sinkEnergy[0]; }
                @Override protected void revertToSnapshot(Integer prev) { sinkEnergy[0] = prev; }
                @Override protected void onRootCommit(Integer orig) {
                    // Adversarial callback attempts to drain 1,000 FE from the same slot 0 battery during onRootCommit!
                    EnergyHandler batCap = slot0Access.getCapability(Capabilities.Energy.ITEM);
                    if (batCap != null) {
                        try (var stealTx = Transaction.openRoot()) {
                            int stolen = batCap.extract(1_000, stealTx);
                            if (stolen > 0) {
                                stealTx.commit();
                                callbackStolen[0] += stolen;
                            }
                        }
                    }
                }
            };
            @Override public long getAmountAsLong() { return sinkEnergy[0]; }
            @Override public long getCapacityAsLong() { return 10_000L; }
            @Override public int insert(int amount, TransactionContext tx) {
                j.updateSnapshots(tx);
                sinkEnergy[0] += amount;
                return amount;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        };

        int moved = PortableEnergyCellItem.chargeTargetAtomically(slot0Access, battery.getItem(), true,
                "inv:" + alice.getUUID() + ":0", adversarialSink, 1_000);
        h.assertTrue(moved == 1_000 && sinkEnergy[0] == 1_000, "Atomic charge should deliver exact 1,000 FE");
        h.assertTrue(callbackStolen[0] == 0, "P1-8: Adversarial onRootCommit callback duplicated FE: " + callbackStolen[0]);
        h.assertTrue(PortableEnergyCellItem.energy(alice.getInventory().getItem(0)) == 0,
                "P1-8: Source battery in slot 0 must be at 0 FE");

        // --- P2-5 & P2-6 & P1-7: Valve unknown NBT locks closed verbatim, Spectator rejected in menu, redstone region check ---
        var valvePos = new BlockPos(1, 2, 2);
        h.setBlock(valvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var valve = h.getBlockEntity(valvePos, PipeValveBlockEntity.class);
        valve.placedBy(alice, ItemStack.EMPTY);
        h.assertTrue(PipeValveBlockEntity.isRedstoneRegionLoaded(level, h.absolutePos(valvePos)), "Loaded chunk redstone region check");

        // P2-5: Spectator cannot configure open PipeValveMenu
        var specMenu = new PipeValveMenu(1, spectator.getInventory(), valve);
        spectator.containerMenu = specMenu;
        specMenu.configureFromClient(spectator, new dev.latrox.rematter.network.PipeValvePayload.Configure(
                1, PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.ONE_WAY, 50, true, List.of(), "hacked"));
        h.assertTrue(valve.gateMode() == PipeValveBlockEntity.GateMode.ALWAYS_OPEN && valve.rateLimit() == 0,
                "P2-5: Spectator mutated PipeValve configuration!");

        // P2-6: Unknown schema 99 + unknown gate_mode locks closed & preserves exact raw NBT verbatim on re-save!
        CompoundTag futureValveTag = new CompoundTag();
        futureValveTag.putInt("schema", 99);
        futureValveTag.putString("gate_mode", "quantum_pulse");
        futureValveTag.putString("future_field", "preserve_me");
        valve.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, futureValveTag));
        h.assertTrue(valve.locked() && !valve.isOpen(), "P2-6: Future-schema valve must lock CLOSED!");
        CompoundTag resaved = valve.saveWithoutMetadata(registries);
        h.assertTrue(resaved.getIntOr("schema", 0) == 99 && "preserve_me".equals(resaved.getStringOr("future_field", "")),
                "P2-6: Locked future-schema valve overwrote/lost its raw NBT: " + resaved);

        // --- Full Registry Alias & BlockEntity.loadStatic Migration for rematter:chemical_tank -> rematter:pressurized_tank ---
        Identifier oldTankId = Identifier.fromNamespaceAndPath("rematter", "chemical_tank");
        h.assertTrue(BuiltInRegistries.BLOCK.getValue(oldTankId) == ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get(),
                "Block alias rematter:chemical_tank failed to resolve to basic pressurized_tank");
        h.assertTrue(BuiltInRegistries.ITEM.getValue(oldTankId) == ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem(),
                "Item alias rematter:chemical_tank failed to resolve to basic pressurized_tank item");
        h.assertTrue(BuiltInRegistries.BLOCK_ENTITY_TYPE.getValue(oldTankId) == ModContent.CHEMICAL_TANK_ENTITY.get(),
                "BlockEntityType alias rematter:chemical_tank failed");
        h.assertTrue(BuiltInRegistries.MENU.getValue(oldTankId) == ModContent.CHEMICAL_TANK_MENU.get(),
                "MenuType alias rematter:chemical_tank failed");

        CompoundTag legacyStatic = new CompoundTag();
        legacyStatic.putString("id", "rematter:chemical_tank");
        legacyStatic.putInt("schema", 1);
        legacyStatic.putString("owner", alice.getUUID().toString());
        legacyStatic.putString("sub_id", "rematter:oxygen");
        legacyStatic.putString("sub_phase", "gas");
        legacyStatic.putLong("amount", 9_001L);
        BlockPos migPos = h.absolutePos(new BlockPos(2, 2, 2));
        BlockEntity migrated = BlockEntity.loadStatic(migPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState(),
                legacyStatic, registries);
        h.assertTrue(migrated instanceof ChemicalTankBlockEntity mt && !mt.locked()
                && BuiltinChemistry.OXYGEN.equals(mt.storedSubstance()) && mt.storedAmount() == 9_001L,
                "BlockEntity.loadStatic with legacy id=rematter:chemical_tank failed!");
        CompoundTag reSavedTank = migrated.saveWithoutMetadata(registries);
        h.assertTrue(reSavedTank.getIntOr("schema", 0) == 2 && reSavedTank.getLongOr("amount", 0L) == 9_001L,
                "Migrated tank did not re-save cleanly as schema 2");

        // --- P2-2: Chained 2-Valve sensing, direct Valve sensing (NOT empty tank!), and inaccessible PRIVATE/FRONT tank rejected ---
        var cTankPos = new BlockPos(1, 2, 5);
        var cValve1Pos = new BlockPos(2, 2, 5);
        var cValve2Pos = new BlockPos(3, 2, 5);
        var cEmitPos = new BlockPos(4, 2, 5);
        var cTank = placeTank(h, cTankPos, PressurizedTankTier.BASIC, alice);
        try (var tx = Transaction.openRoot()) {
            cTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 4_200, tx);
            tx.commit();
        }
        h.setBlock(cValve1Pos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.getBlockEntity(cValve1Pos, PipeValveBlockEntity.class).placedBy(alice, ItemStack.EMPTY);
        h.setBlock(cValve2Pos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.getBlockEntity(cValve2Pos, PipeValveBlockEntity.class).placedBy(alice, ItemStack.EMPTY);

        var chainMeasure = PipeNetwork.measureFluidFromSides(level, h.absolutePos(cEmitPos), List.of(Direction.WEST),
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(chainMeasure.ready() && chainMeasure.amount() == 4_200L,
                "P2-2: Direct Valve + chained 2-Valve sensor failed to measure 4,200 mB, got " + chainMeasure);

        // Front face of cTank (NORTH) MUST NOT count as connected!
        var frontMeasure = PipeNetwork.measureFluidFromSides(level, h.absolutePos(cTankPos.north()), List.of(Direction.SOUTH),
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(!frontMeasure.connected(), "P2-2: Emitter illegally connected to Tank FRONT face!");

        // --- P1-5: Two MachinePorts on ONE formed Industrial Decomposer (3,000 mB) => counted ONCE as 3,000 mB! ---
        BlockPos origin = new BlockPos(5, 2, 5);
        for (int dx = 0; dx < 3; dx++) {
            for (int dy = 0; dy < 4; dy++) {
                for (int dz = 0; dz < 3; dz++) {
                    boolean boundary = dx == 0 || dx == 2 || dy == 0 || dy == 3 || dz == 0 || dz == 2;
                    if (!boundary) continue;
                    boolean edge = (dy == 0 || dy == 3) || ((dx == 0 || dx == 2) && (dz == 0 || dz == 2));
                    h.setBlock(origin.offset(dx, dy, dz), edge ? ModContent.REACTOR_CASING.get() : ModContent.REACTOR_GLASS.get());
                }
            }
        }
        BlockPos ctrlPos = origin.offset(1, 1, 0);
        h.setBlock(ctrlPos, ModContent.MACHINES.get(MachineKind.INDUSTRIAL_DECOMPOSER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var indCtrl = h.getBlockEntity(ctrlPos, MachineBlockEntity.class);
        indCtrl.placedBy(alice, ItemStack.EMPTY);
        indCtrl.toggleAutomation();
        h.setBlock(origin.offset(1, 1, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.FIELD_COIL).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, false));
        h.setBlock(origin.offset(1, 2, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTION_CHAMBER).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, true));
        BlockPos port1Pos = origin.offset(2, 1, 1);
        BlockPos port2Pos = origin.offset(2, 2, 1);
        h.setBlock(port1Pos, ModContent.MACHINE_PORT.get());
        h.setBlock(port2Pos, ModContent.MACHINE_PORT.get());
        h.getBlockEntity(port1Pos, MachinePortBlockEntity.class).refreshNow();
        h.getBlockEntity(port2Pos, MachinePortBlockEntity.class).refreshNow();
        try (var tx = Transaction.openRoot()) {
            indCtrl.fluidTank().insert(0, FluidResource.of(Fluids.LAVA), 3_000, tx);
            tx.commit();
        }
        // Connect BOTH east ports together with a vertical Fluid Pipe chain and measure from the pipe!
        BlockPos indPipe1 = port1Pos.east();
        BlockPos indPipe2 = port2Pos.east();
        placePipe(h, indPipe1, PipeMedium.FLUID, PipeTier.BASIC, alice);
        placePipe(h, indPipe2, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var indMeasure = PipeNetwork.measureFluidFromSides(level, h.absolutePos(indPipe1.south()), List.of(Direction.NORTH),
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(indMeasure.ready() && indMeasure.amount() == 3_000L,
                "P1-5: Two Fluid Ports on same Industrial Decomposer double-counted tank! got " + indMeasure);

        // --- P1-4 & P1-5: Canonical Mekanism<->ReMatter filter equivalence + normalized Lithium (x10) + Long.MAX_VALUE saturation ---
        GasExternalBridge.Adapter prevAdapter = GasExternalBridge.get();
        Identifier mekLithium = Identifier.fromNamespaceAndPath("mekanism", "lithium");
        Identifier remLithium = Identifier.fromNamespaceAndPath("rematter", "lithium");
        BlockPos mockExtA = h.absolutePos(new BlockPos(5, 2, 2));
        BlockPos mockExtB = h.absolutePos(new BlockPos(7, 2, 2));
        h.setBlock(new BlockPos(5, 2, 2), Blocks.IRON_BLOCK);
        h.setBlock(new BlockPos(7, 2, 2), Blocks.IRON_BLOCK);
        boolean[] overflowMode = {false};
        GasExternalBridge.install(new GasExternalBridge.Adapter() {
            @Override public boolean hasExternalChemicalEndpoint(Level l, BlockPos p, Direction s) {
                return p.equals(mockExtA) || p.equals(mockExtB);
            }
            @Override public boolean isValidExternalChemical(Identifier id) { return mekLithium.equals(id); }
            @Override public long unitsPerExternalChemical(Identifier id) { return mekLithium.equals(id) ? 10L : 1L; }
            @Override public @Nullable Identifier equivalentExternalId(Identifier m) { return remLithium.equals(m) ? mekLithium : null; }
            @Override public @Nullable Identifier equivalentMatterId(Identifier e) { return mekLithium.equals(e) ? remLithium : null; }
            @Override public long measureExternalChemical(ServerLevel l, BlockPos p, Direction s, @Nullable Identifier filter) {
                if (!p.equals(mockExtA) && !p.equals(mockExtB)) return 0L;
                if (filter != null && !GasExternalBridge.idsEquivalent(filter, mekLithium)) return 0L;
                return overflowMode[0] ? Long.MAX_VALUE : 100L * 10L; // 100 external Lithium normalized to 1,000 u!
            }
            @Override public List<GasExternalBridge.ExtractedGas> listExtractable(ServerLevel l, BlockPos p, Direction s, long max, int off, int lim) { return List.of(); }
            @Override public long extractExternal(ServerLevel l, BlockPos p, Direction s, @Nullable SubstanceKey mk, @Nullable Identifier eid, long amt, TransactionContext tx) { return 0L; }
            @Override public long insertExternal(ServerLevel l, BlockPos p, Direction s, @Nullable SubstanceKey mk, @Nullable Identifier eid, long amt, TransactionContext tx) { return 0L; }
        });
        try {
            // P1-4: Valve blacklisting mekanism:lithium MUST block rematter:lithium stored in a ReMatter Tank!
            var eqValvePos = new BlockPos(6, 2, 3);
            h.setBlock(eqValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
            var eqValve = h.getBlockEntity(eqValvePos, PipeValveBlockEntity.class);
            eqValve.placedBy(alice, ItemStack.EMPTY);
            eqValve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL,
                    0, false, List.of(mekLithium));
            h.assertTrue(!eqValve.allowsResource(remLithium),
                    "P1-4: Valve blacklist mekanism:lithium failed to block rematter:lithium!");

            // P1-5: 100 external Lithium measures identically (1,000 u) whether queried by mekanism:lithium OR rematter:lithium
            var extMeasure = PipeNetwork.measureGasFromSides(level, h.absolutePos(new BlockPos(5, 3, 2)), List.of(Direction.DOWN),
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), remLithium);
            h.assertTrue(extMeasure.ready() && extMeasure.amount() == 1_000L,
                    "P1-5: External Lithium was not normalized to 1,000 u, got " + extMeasure);

            // P1-5: Two external handlers reporting Long.MAX_VALUE saturate cleanly without throwing in MatterLevelEmitterPayload.State!
            overflowMode[0] = true;
            var gPipeMid = placePipe(h, new BlockPos(6, 2, 2), PipeMedium.GAS, PipeTier.BASIC, alice);
            var satMeasure = PipeNetwork.measureGasFromSides(level, h.absolutePos(new BlockPos(6, 3, 2)), List.of(Direction.DOWN),
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
            h.assertTrue(satMeasure.ready() && satMeasure.amount() == Long.MAX_VALUE,
                    "P1-5: Overflowing external stocks did not saturate cleanly to Long.MAX_VALUE, got " + satMeasure);
            var s2cState = new dev.latrox.rematter.network.MatterLevelEmitterPayload.State(
                    1, MatterLevelEmitterBlockEntity.SensorMode.GAS_LEVEL, null, 500L, false, false, 0L,
                    satMeasure.amount(), satMeasure.ready(), true, "", null);
            h.assertTrue(s2cState.observedStock() == Long.MAX_VALUE, "S2C Emitter State rejected saturated stock");
        } finally {
            GasExternalBridge.install(prevAdapter);
        }

        h.succeed();
    }

    /** Pass-2 Codex regressions: Void-cell-only Drive, same-owner PUBLIC pipe wrench attack & symmetric conduit isolation, mapped ext_chem tank scaling (budget + measurement), locked Valve break/explosion protection, corrupted filter_whitelist/normalized NBT, directly adjacent closed Valve, 17th-gas anti-starvation, and same-tier replacement battery callback attack. */
    private static void pass2SecurityVoidScalingStarvationAndValveProtection(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var bob = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var registries = level.registryAccess();

        // --- 1. P0-2: Live Drive with ONLY a matching Void Cell (ZERO ordinary MatterInventory cells!) ---
        var voidOnlyDrivePos = new BlockPos(1, 2, 1);
        h.setBlock(voidOnlyDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var voidOnlyDrive = h.getBlockEntity(voidOnlyDrivePos, MachineBlockEntity.class);
        voidOnlyDrive.placedBy(alice, ItemStack.EMPTY);
        voidOnlyDrive.toggleAutomation();
        ItemStack voidOnlyCell = new ItemStack(ModContent.VOID_MATTER_CELL.get());
        voidOnlyCell.set(CellPartitionData.TYPE.get(), CellPartitionData.allowOnly(List.of(BuiltinChemistry.HYDROGEN)));
        voidOnlyDrive.setItem(voidOnlyDrive.cellSlotForBay(0), voidOnlyCell);
        try (var sim = Transaction.openRoot()) {
            long acc = PipeNetwork.insertGasIntoEndpoint(level, h.absolutePos(voidOnlyDrivePos), Direction.EAST,
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                    BuiltinChemistry.HYDROGEN, null, 1_000L, sim);
            h.assertTrue(acc == 1_000L, "P0-2: Void-cell-only Drive sim failed: " + acc);
        }
        try (var tx = Transaction.openRoot()) {
            long acc = PipeNetwork.insertGasIntoEndpoint(level, h.absolutePos(voidOnlyDrivePos), Direction.EAST,
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                    BuiltinChemistry.HYDROGEN, null, 1_000L, tx);
            h.assertTrue(acc == 1_000L, "P0-2: Void-cell-only Drive commit failed: " + acc);
            tx.commit();
        }

        // --- 2. P1-1: Same-owner PUBLIC pipe wrench attack on PRIVATE tank + PUBLIC Emitter + symmetric conduit isolation ---
        var alicePrivTankPos = new BlockPos(1, 2, 3);
        var alicePubPipePos = new BlockPos(2, 2, 3);
        var bobPubTankPos = new BlockPos(3, 2, 3);
        var alicePrivTank = placeTank(h, alicePrivTankPos, PressurizedTankTier.BASIC, alice);
        h.assertTrue(alicePrivTank.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets tank PRIVATE");
        try (var tx = Transaction.openRoot()) {
            alicePrivTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 5_000, tx);
            tx.commit();
        }
        var alicePubPipe = placePipe(h, alicePubPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var bobPubTank = placeTank(h, bobPubTankPos, PressurizedTankTier.BASIC, bob);
        // Bob wrenches Alice's PUBLIC pipe to EXTRACT from Alice's PRIVATE tank!
        h.assertTrue(alicePubPipe.cycleSideOverride(bob, Direction.WEST, true), "Bob can wrench PUBLIC pipe");
        h.assertTrue(alicePubPipe.sideOverride(Direction.WEST) == PipeSideOverride.EXTRACT, "Side should now be EXTRACT");
        alicePubPipe.serverTick();
        h.assertTrue(bobPubTank.storedAmount() == 0L && alicePrivTank.storedAmount() == 5_000L,
                "P1-1: Foreign wrench on Alice's PUBLIC pipe drained Alice's PRIVATE tank! bob=" + bobPubTank.storedAmount());

        // Alice's PUBLIC Emitter next to Alice's PRIVATE tank MUST NOT connect!
        var pubEmitMeasure = PipeNetwork.measureFluidFromSides(level, h.absolutePos(alicePrivTankPos.above()),
                List.of(Direction.DOWN), new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(!pubEmitMeasure.connected(), "P1-1: Alice's PUBLIC Emitter read Alice's PRIVATE tank!");

        // Symmetric conduit isolation: Alice's PRIVATE pipe next to Alice's PUBLIC pipe MUST NOT link on either side!
        var alicePrivPipePos = new BlockPos(2, 2, 4);
        var alicePrivPipe = placePipe(h, alicePrivPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        h.assertTrue(alicePrivPipe.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets pipe PRIVATE");
        TransportPipeBlock.refreshPipe(level, h.absolutePos(alicePubPipePos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(alicePrivPipePos));
        h.assertTrue(alicePrivPipe.modeOn(Direction.NORTH) == PipeConnectionMode.NONE
                        && alicePubPipe.modeOn(Direction.SOUTH) == PipeConnectionMode.NONE,
                "P1-1: PRIVATE and PUBLIC pipes must stay symmetrically isolated!");

        // P0 Pass-3: Bob places a Vanilla empty Cauldron on an AUTO side of Alice's PRIVATE Fluid Pipe (extracting from PRIVATE Lava tank) -> BLOCKED!
        var cauldronPrivTankPos = new BlockPos(1, 2, 4);
        var cauldronPrivTank = placeTank(h, cauldronPrivTankPos, PressurizedTankTier.BASIC, alice);
        h.assertTrue(cauldronPrivTank.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets second tank PRIVATE");
        try (var tx = Transaction.openRoot()) {
            cauldronPrivTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 5_000, tx);
            tx.commit();
        }
        var foreignCauldronPos = new BlockPos(2, 2, 5);
        h.setBlock(foreignCauldronPos, Blocks.CAULDRON.defaultBlockState());
        alicePrivPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(alicePrivPipePos));
        h.assertTrue(alicePrivPipe.modeOn(Direction.SOUTH) == PipeConnectionMode.NONE,
                "P0: PRIVATE Fluid Pipe must NOT connect to unowned external Cauldron on AUTO side!");
        alicePrivPipe.serverTick();
        h.assertTrue(h.getBlockState(foreignCauldronPos).is(Blocks.CAULDRON) && cauldronPrivTank.storedAmount() == 5_000L,
                "P0: Foreign Cauldron siphoned Lava out of Alice's PRIVATE Fluid Pipe!");

        // Verify PUBLIC Fluid Pipe STILL connects to and fills Vanilla Cauldron cleanly!
        var pubCauldronSrcPos = new BlockPos(6, 2, 6);
        var pubPipe2Pos = new BlockPos(7, 2, 6);
        var pubCaul2Pos = new BlockPos(8, 2, 6);
        var pubCauldronSrc = placeTank(h, pubCauldronSrcPos, PressurizedTankTier.BASIC, alice);
        try (var tx = Transaction.openRoot()) {
            pubCauldronSrc.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 2_000, tx);
            tx.commit();
        }
        h.setBlock(pubCaul2Pos, Blocks.CAULDRON.defaultBlockState());
        var pubPipe2 = placePipe(h, pubPipe2Pos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        pubPipe2.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        pubPipe2.serverTick();
        h.assertTrue(h.getBlockState(pubCaul2Pos).is(Blocks.LAVA_CAULDRON) && pubCauldronSrc.storedAmount() == 1_000L,
                "PUBLIC Fluid Pipe should still fill Vanilla Cauldron with 1,000 mB Lava");

        // --- 3. P1-3 & P1-5: Stored mapped ext_chem (mekanism:lithium, scale=10) on Tank scales budget & GAS_LEVEL ---
        GasExternalBridge.Adapter prevAdapter = GasExternalBridge.get();
        Identifier mekLithium = Identifier.fromNamespaceAndPath("mekanism", "lithium");
        Identifier remLithium = Identifier.fromNamespaceAndPath("rematter", "lithium");
        var lithTankPos = new BlockPos(5, 2, 1);
        var lithPipePos = new BlockPos(6, 2, 1);
        var lithValvePos = new BlockPos(7, 2, 1);
        var lithExtSinkPos = new BlockPos(8, 2, 1);
        var lithTank = placeTank(h, lithTankPos, PressurizedTankTier.BASIC, alice);
        var lithPipe = placePipe(h, lithPipePos, PipeMedium.GAS, PipeTier.BASIC, alice);
        h.setBlock(lithValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var lithValve = h.getBlockEntity(lithValvePos, PipeValveBlockEntity.class);
        lithValve.placedBy(alice, ItemStack.EMPTY);
        lithValve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, 500, false, List.of());
        h.setBlock(lithExtSinkPos, Blocks.IRON_BLOCK);
        BlockPos absLithSink = h.absolutePos(lithExtSinkPos);
        long[] receivedExtLith = {0L};
        var lithSinkJournal = new SnapshotJournal<Long>() {
            @Override protected Long createSnapshot() { return receivedExtLith[0]; }
            @Override protected void revertToSnapshot(Long snap) { receivedExtLith[0] = snap; }
        };
        GasExternalBridge.install(new GasExternalBridge.Adapter() {
            @Override public boolean hasExternalChemicalEndpoint(Level l, BlockPos p, Direction s) { return p.equals(absLithSink); }
            @Override public boolean isValidExternalChemical(Identifier id) { return mekLithium.equals(id); }
            @Override public long unitsPerExternalChemical(Identifier id) { return mekLithium.equals(id) ? 10L : 1L; }
            @Override public @Nullable Identifier equivalentExternalId(Identifier m) { return remLithium.equals(m) ? mekLithium : null; }
            @Override public @Nullable Identifier equivalentMatterId(Identifier e) { return mekLithium.equals(e) ? remLithium : null; }
            @Override public long measureExternalChemical(ServerLevel l, BlockPos p, Direction s, @Nullable Identifier f) { return 0L; }
            @Override public List<GasExternalBridge.ExtractedGas> listExtractable(ServerLevel l, BlockPos p, Direction s, long max, int off, int lim) { return List.of(); }
            @Override public long extractExternal(ServerLevel l, BlockPos p, Direction s, @Nullable SubstanceKey mk, @Nullable Identifier eid, long amt, TransactionContext tx) { return 0L; }
            @Override public long insertExternal(ServerLevel l, BlockPos p, Direction s, @Nullable SubstanceKey mk, @Nullable Identifier eid, long amt, TransactionContext tx) {
                if (!p.equals(absLithSink) || !mekLithium.equals(eid) || amt <= 0L) return 0L;
                lithSinkJournal.updateSnapshots(tx);
                receivedExtLith[0] += amt;
                return amt;
            }
        });
        try {
            // Empty tank must reject mapped mekanism:lithium in acceptsExternalChemical (must use canonical storedSubstance)
            h.assertTrue(!lithTank.acceptsExternalChemical(mekLithium),
                    "Mapped mekanism:lithium should not be accepted as raw ext_chem");

            // Load legacy/edited Tank holding 100 ext_chem mekanism:lithium (= 1,000 u internal)
            CompoundTag lithTag = new CompoundTag();
            lithTag.putInt("schema", 2);
            lithTag.putString("owner", alice.getUUID().toString());
            lithTag.putString("ext_chem", "mekanism:lithium");
            lithTag.putLong("amount", 100L);
            lithTank.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, lithTag));
            h.assertTrue(!lithTank.locked() && lithTank.storedAmount() == 100L, "Valid mapped ext_chem should load cleanly");

            // P1-5: GAS_LEVEL measurement MUST scale 100 * 10 = 1,000 u!
            var lithMeasure = PipeNetwork.measureGasFromSides(level, h.absolutePos(lithTankPos.above()), List.of(Direction.DOWN),
                    new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), remLithium);
            h.assertTrue(lithMeasure.ready() && lithMeasure.amount() == 1_000L,
                    "P1-5: Stored ext_chem mekanism:lithium must measure as 1,000 u, got " + lithMeasure);

            // P1-3: 500 u/t Valve caps transfer at exact 50 external Lithium (= 500 u), leaving 50 in tank!
            lithPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
            lithPipe.serverTick();
            h.assertTrue(receivedExtLith[0] == 50L && lithTank.storedAmount() == 50L,
                    "P1-3: 500 u/t Valve should move exact 50 ext Lithium (= 500 u), got moved="
                            + receivedExtLith[0] + " left=" + lithTank.storedAmount());
        } finally {
            GasExternalBridge.install(prevAdapter);
        }

        // --- 4. P1 Locked Valve protection (owner==null) + P2-6 corrupted filter_whitelist & >256 normalized NBT + P2-2 closed adjacent Valve ---
        var lockValvePos = new BlockPos(5, 2, 3);
        h.setBlock(lockValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var lockValve = h.getBlockEntity(lockValvePos, PipeValveBlockEntity.class);
        lockValve.placedBy(alice, ItemStack.EMPTY);

        // P1 Pass-3: Radius >= 3 redstone check & invalidateGateCache resets cached evaluation cleanly
        h.assertTrue(PipeValveBlockEntity.REDSTONE_CHECK_RADIUS >= 3, "Redstone chunk radius must be >= 3 for conductor+wire");
        h.setBlock(lockValvePos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        lockValve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, 0, false, List.of());
        lockValve.refreshNow();
        h.assertTrue(lockValve.isGateEvaluated() && lockValve.isOpen(), "Powered REDSTONE_HIGH valve should evaluate open");
        lockValve.invalidateGateCache();
        h.assertTrue(!lockValve.isGateEvaluated(), "invalidateGateCache must clear cached gate evaluation");
        h.setBlock(lockValvePos.above(), Blocks.AIR.defaultBlockState());

        // P2 Pass-5: ValvePushFluidHandler.getCapacityAsLong MUST return 0 for filtered-out non-empty resources (ResourceHandler contract)
        lockValve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL,
                500, true, List.of(Identifier.withDefaultNamespace("water")));
        lockValve.refreshNow();
        var valvePushCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(lockValvePos), Direction.WEST);
        h.assertTrue(valvePushCap != null, "Open PUBLIC Valve should expose fluid capability");
        h.assertTrue(!valvePushCap.isValid(0, FluidResource.of(Fluids.LAVA))
                        && valvePushCap.getCapacityAsLong(0, FluidResource.of(Fluids.LAVA)) == 0L,
                "P2: ValvePushFluidHandler must report 0 capacity for blocked Lava resource!");
        h.assertTrue(valvePushCap.isValid(0, FluidResource.of(Fluids.WATER))
                        && valvePushCap.getCapacityAsLong(0, FluidResource.of(Fluids.WATER)) == 500L
                        && valvePushCap.getCapacityAsLong(0, FluidResource.EMPTY) == 500L,
                "P2: ValvePushFluidHandler should report 500 capacity for allowed Water and EMPTY!");

        // P2-2: Directly adjacent CLOSED Valve must NOT report connected=true (no false < 1 alarm!)
        lockValve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, 0, false, List.of());
        lockValve.refreshNow();
        var closedAdj = PipeNetwork.measureFluidFromSides(level, h.absolutePos(lockValvePos.east()), List.of(Direction.WEST),
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC), null);
        h.assertTrue(!closedAdj.connected(), "P2-2: Directly adjacent CLOSED Pipe Valve must report connected=false!");

        // P2-6 Pass-3 & Pass-4: Unqualified 250-char resource_filter in Emitter NBT must NOT crash writeMenuInit,
        // MUST block measurement (never become a wildcard!), MUST preserve raw NBT on save, and recovers only after valid reconfigure!
        var emitTankPos = new BlockPos(7, 2, 3);
        var emitTestPos = emitTankPos.above();
        var emitTank = placeTank(h, emitTankPos, PressurizedTankTier.BASIC, alice);
        try (var tx = Transaction.openRoot()) {
            emitTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 5_000, tx);
            tx.commit();
        }
        h.setBlock(emitTestPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
        var emitTest = h.getBlockEntity(emitTestPos, MatterLevelEmitterBlockEntity.class);
        emitTest.placedBy(alice, ItemStack.EMPTY);
        CompoundTag longEmitNbt = new CompoundTag();
        longEmitNbt.putInt("schema", 1);
        longEmitNbt.putString("owner", alice.getUUID().toString());
        longEmitNbt.putString("sensor_mode", "fluid_level");
        longEmitNbt.putLong("threshold", 1_000L);
        longEmitNbt.putString("resource_filter", "a".repeat(250));
        emitTest.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, longEmitNbt));
        h.assertTrue(emitTest.resourceFilter() == null, "P2-6: 250-char unqualified resource_filter (>256 normalized) must not load");
        var initBuf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        emitTest.writeMenuInit(initBuf);
        emitTest.refreshOutputNow();
        h.assertTrue(!emitTest.networkReady() && emitTest.observedStock() == 0L && !emitTest.emitting(),
                "P2-6: Invalid/overlong stored resource_filter turned Emitter into wildcard! ready="
                        + emitTest.networkReady() + " stock=" + emitTest.observedStock());
        h.assertTrue("a".repeat(250).equals(emitTest.saveWithoutMetadata(registries).getStringOr("resource_filter", "")),
                "P2-6: Invalid stored resource_filter was lost on save before reconfiguration");
        // Rejecting an overlong configure must NOT clear the invalid filter block:
        emitTest.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 1_000L, false, false, 0L, Identifier.withDefaultNamespace("a".repeat(250)));
        emitTest.refreshOutputNow();
        h.assertTrue(!emitTest.networkReady(), "Overlong configure must not unblock invalid filter");
        // P2 Pass-5: Non-StringTag resource_filter (e.g. IntTag 1) must block measurement AND preserve exact IntTag(1) on save!
        CompoundTag intFilterNbt = new CompoundTag();
        intFilterNbt.putInt("schema", 1);
        intFilterNbt.putString("owner", alice.getUUID().toString());
        intFilterNbt.putString("sensor_mode", "fluid_level");
        intFilterNbt.putLong("threshold", 1_000L);
        intFilterNbt.putInt("resource_filter", 1);
        emitTest.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, intFilterNbt));
        emitTest.refreshOutputNow();
        h.assertTrue(!emitTest.networkReady() && emitTest.observedStock() == 0L && !emitTest.emitting(),
                "P2: IntTag resource_filter turned Emitter into wildcard!");
        CompoundTag savedIntFilter = emitTest.saveWithoutMetadata(registries);
        h.assertTrue(savedIntFilter.get("resource_filter") instanceof net.minecraft.nbt.IntTag it && it.intValue() == 1,
                "P2: IntTag resource_filter was not preserved type-faithfully on save: " + savedIntFilter);

        // Valid reconfiguration restores normal sensing cleanly:
        emitTest.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 1_000L, false, false, 0L, Identifier.withDefaultNamespace("lava"));
        emitTest.refreshOutputNow();
        h.assertTrue(emitTest.networkReady() && emitTest.observedStock() == 5_000L && emitTest.emitting(),
                "Valid reconfigure did not restore Emitter sensing, got ready=" + emitTest.networkReady() + " stock=" + emitTest.observedStock());
        emitTest.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 1_000L, false, false, 0L, Identifier.withDefaultNamespace("a".repeat(250)));
        h.assertTrue(Identifier.withDefaultNamespace("lava").equals(emitTest.resourceFilter()),
                "P2-6: Overlong resource_filter in configure must be rejected, not converted into null wildcard");

        // P2-6: Corrupted filter_whitelist StringTag ("yes") locks Valve CLOSED & preserves raw NBT
        CompoundTag badWl = new CompoundTag();
        badWl.putInt("schema", 1);
        badWl.putString("filter_whitelist", "yes");
        lockValve.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, badWl));
        h.assertTrue(lockValve.locked() && !lockValve.isOpen(),
                "P2-6: Non-ByteTag filter_whitelist must lock Valve CLOSED!");
        h.assertTrue("yes".equals(lockValve.saveWithoutMetadata(registries).getStringOr("filter_whitelist", "")),
                "P2-6: Corrupted filter_whitelist raw NBT was not preserved verbatim");

        // P2-6: Normalized >256 filter_0 ("a"*250 -> "minecraft:" + 250 = 260) locks Valve CLOSED!
        CompoundTag longFilterTag = new CompoundTag();
        longFilterTag.putInt("schema", 1);
        longFilterTag.putInt("filter_count", 1);
        longFilterTag.putString("filter_0", "a".repeat(250));
        lockValve.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, longFilterTag));
        h.assertTrue(lockValve.locked() && !lockValve.isOpen(),
                "P2-6: Normalized >256 filter_0 must lock Valve CLOSED!");

        // P1: Locked Valve with owner==null MUST block breaking & explosion for BOTH Alice and Bob!
        BlockState lockValveState = h.getBlockState(lockValvePos);
        BlockPos absLockValve = h.absolutePos(lockValvePos);
        h.assertTrue(!lockValve.canRemove(alice) && !lockValve.canRemove(bob),
                "P1: Locked Valve (owner==null) allowed removal!");
        h.assertTrue(!MachineProtection.canBreak(level, absLockValve, lockValveState, lockValve, alice)
                        && !MachineProtection.canBreak(level, absLockValve, lockValveState, lockValve, bob)
                        && MachineProtection.withstandsExplosion(level, absLockValve),
                "P1: MachineProtection failed to protect locked ownerless Valve from break/explosion!");

        // --- 5. P2-3: 17th Gas Anti-Starvation WITH a second blocked EXTRACT side (exact 16+1=17 mod 17 lockstep regression!) ---
        var starvDrivePos = new BlockPos(1, 2, 6);
        var starvPipePos = new BlockPos(2, 2, 6);
        var starvExtraSrcPos = new BlockPos(2, 2, 7);
        var starvValvePos = new BlockPos(3, 2, 6);
        var starvDstPos = new BlockPos(4, 2, 6);
        h.setBlock(starvDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var starvDrive = h.getBlockEntity(starvDrivePos, MachineBlockEntity.class);
        starvDrive.placedBy(alice, ItemStack.EMPTY);
        starvDrive.toggleAutomation();
        starvDrive.setItem(starvDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var gas17 = new java.util.LinkedHashMap<SubstanceKey, Long>();
        for (int i = 1; i <= 16; i++) {
            gas17.put(SubstanceKey.of(String.format("aaa:gas_%02d", i), Phase.GAS), 1_000L);
        }
        gas17.put(BuiltinChemistry.OXYGEN, 2_000L); // sorts 17th alphabetically ("rematter:oxygen" > "aaa:gas_16")!
        h.assertTrue(starvDrive.matterStore().apply(Map.of(), gas17), "Failed to seed 17 gases into Drive");

        var starvExtraSrc = placeTank(h, starvExtraSrcPos, PressurizedTankTier.BASIC, alice);
        try (var tx = Transaction.openRoot()) {
            starvExtraSrc.insertSubstance(BuiltinChemistry.HYDROGEN, 5_000L, tx); // blocked by OXYGEN whitelist!
            tx.commit();
        }
        var starvPipe = placePipe(h, starvPipePos, PipeMedium.GAS, PipeTier.BASIC, alice);
        h.setBlock(starvValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var starvValve = h.getBlockEntity(starvValvePos, PipeValveBlockEntity.class);
        starvValve.placedBy(alice, ItemStack.EMPTY);
        starvValve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL,
                0, true, List.of(Identifier.fromNamespaceAndPath("rematter", "oxygen")));
        var starvDst = placeTank(h, starvDstPos, PressurizedTankTier.BASIC, alice);
        starvPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        starvPipe.setSideOverride(Direction.SOUTH, PipeSideOverride.EXTRACT);

        // Tick 1 scans candidates 0..15 on WEST (16 blocked) and 1 on SOUTH (1 blocked); per-side cursors prevent 16+1=17 mod 17 lockstep!
        starvPipe.serverTick();
        h.assertTrue(starvDst.storedAmount() == 0L, "Tick 1 should find 0 delivered among first 16 blocked gases");
        // Tick 2 starts WEST at offset 16 -> finds candidate #17 (OXYGEN) and delivers 1,000 u!
        starvPipe.serverTick();
        h.assertTrue(BuiltinChemistry.OXYGEN.equals(starvDst.storedSubstance()) && starvDst.storedAmount() == 1_000L,
                "P2-3: 17th gas starved with dual EXTRACT sides! dst=" + starvDst.storedSubstance() + " amt=" + starvDst.storedAmount());

        // --- 6. P2: Identical-value replacement battery (EXACT 500 FE after 500 FE debit from 1,000 FE) MUST halt loop, while normal 2-target charging succeeds! ---
        ItemStack batteryA = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        PortableEnergyCellItem.setEnergy(batteryA, 1_000);
        PortableEnergyCellItem.setAutoCharge(batteryA, true);
        alice.getInventory().setItem(0, batteryA);
        var invWrapper = VanillaContainerWrapper.of(alice.getInventory());
        ItemAccess slot0Access = ItemAccess.forHandlerIndexStrict(invWrapper, 0);

        int[] sink1Fe = {0};
        int[] sink2Fe = {0};
        EnergyHandler swappingSink1 = new EnergyHandler() {
            private final SnapshotJournal<Integer> j = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return sink1Fe[0]; }
                @Override protected void revertToSnapshot(Integer prev) { sink1Fe[0] = prev; }
                @Override protected void onRootCommit(Integer orig) {
                    // Swap slot 0 with a BRAND NEW Basic battery holding the EXACT SAME 500 FE value!
                    ItemStack identicalBatteryB = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
                    PortableEnergyCellItem.setEnergy(identicalBatteryB, 500);
                    PortableEnergyCellItem.setAutoCharge(identicalBatteryB, true);
                    alice.getInventory().setItem(0, identicalBatteryB);
                }
            };
            @Override public long getAmountAsLong() { return sink1Fe[0]; }
            @Override public long getCapacityAsLong() { return 500L; }
            @Override public int insert(int amount, TransactionContext tx) {
                int accept = Math.min(amount, 500 - sink1Fe[0]);
                if (accept <= 0) return 0;
                j.updateSnapshots(tx);
                sink1Fe[0] += accept;
                return accept;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        };
        EnergyHandler secondSink = new EnergyHandler() {
            private final SnapshotJournal<Integer> j = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return sink2Fe[0]; }
                @Override protected void revertToSnapshot(Integer prev) { sink2Fe[0] = prev; }
            };
            @Override public long getAmountAsLong() { return sink2Fe[0]; }
            @Override public long getCapacityAsLong() { return 10_000L; }
            @Override public int insert(int amount, TransactionContext tx) {
                int accept = Math.min(amount, 10_000 - sink2Fe[0]);
                if (accept <= 0) return 0;
                j.updateSnapshots(tx);
                sink2Fe[0] += accept;
                return accept;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        };

        int totalSent = PortableEnergyCellItem.chargeHandlersAtomically(slot0Access, () -> alice.getInventory().getItem(0),
                batteryA.getItem(), true, "inv:" + alice.getUUID() + ":0", List.of(swappingSink1, secondSink), 16_000);
        h.assertTrue(totalSent == 500 && sink1Fe[0] == 500, "Target 1 should receive exact 500 FE, got " + totalSent);
        h.assertTrue(sink2Fe[0] == 0, "P2: Auto-charge loop kept draining IDENTICAL-VALUE replacement Battery B into Target 2! got " + sink2Fe[0]);
        h.assertTrue(PortableEnergyCellItem.energy(alice.getInventory().getItem(0)) == 500,
                "P2: Identical replacement Battery B lost FE: " + PortableEnergyCellItem.energy(alice.getInventory().getItem(0)));

        // Confirm normal non-swapping 2-target charging STILL charges BOTH targets cleanly from a single battery!
        ItemStack normalBat = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        PortableEnergyCellItem.setEnergy(normalBat, 1_000);
        PortableEnergyCellItem.setAutoCharge(normalBat, true);
        alice.getInventory().setItem(0, normalBat);
        int[] norm1 = {0};
        int[] norm2 = {0};
        EnergyHandler normalSink1 = new EnergyHandler() {
            private final SnapshotJournal<Integer> j = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return norm1[0]; }
                @Override protected void revertToSnapshot(Integer prev) { norm1[0] = prev; }
            };
            @Override public long getAmountAsLong() { return norm1[0]; }
            @Override public long getCapacityAsLong() { return 400L; }
            @Override public int insert(int amount, TransactionContext tx) {
                int accept = Math.min(amount, 400 - norm1[0]);
                if (accept <= 0) return 0;
                j.updateSnapshots(tx);
                norm1[0] += accept;
                return accept;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        };
        EnergyHandler normalSink2 = new EnergyHandler() {
            private final SnapshotJournal<Integer> j = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return norm2[0]; }
                @Override protected void revertToSnapshot(Integer prev) { norm2[0] = prev; }
            };
            @Override public long getAmountAsLong() { return norm2[0]; }
            @Override public long getCapacityAsLong() { return 400L; }
            @Override public int insert(int amount, TransactionContext tx) {
                int accept = Math.min(amount, 400 - norm2[0]);
                if (accept <= 0) return 0;
                j.updateSnapshots(tx);
                norm2[0] += accept;
                return accept;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        };
        int normSent = PortableEnergyCellItem.chargeHandlersAtomically(slot0Access, () -> alice.getInventory().getItem(0),
                normalBat.getItem(), true, "inv:" + alice.getUUID() + ":0", List.of(normalSink1, normalSink2), 16_000);
        h.assertTrue(normSent == 800 && norm1[0] == 400 && norm2[0] == 400
                        && PortableEnergyCellItem.energy(alice.getInventory().getItem(0)) == 200,
                "Normal 2-target charging broke: sent=" + normSent + " s1=" + norm1[0] + " s2=" + norm2[0]);

        h.succeed();
    }

    /** P1 Pass-4: Neighbor chunk ticket demotion 33->34 drops out of getChunkNow WITHOUT ChunkEvent.Unload; PipeValve at x=13 must fail CLOSED without reloading chunk x+1! */
    private static void pipeValveTicket33To34DemotionClosesWithoutReloading(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var chunkSource = level.getChunkSource();
        var chunkA = new net.minecraft.world.level.ChunkPos(500, 500);
        var chunkB = new net.minecraft.world.level.ChunkPos(501, 500);
        BlockPos valvePos = new BlockPos((chunkA.x() << 4) + 13, 64, (chunkA.z() << 4) + 8);

        // Load BOTH chunkA and chunkB at exact FULL ticket level 33 (radius 0)
        chunkSource.addTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, chunkA, 0);
        chunkSource.addTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, chunkB, 0);
        level.getChunk(chunkA.x(), chunkA.z());
        level.getChunk(chunkB.x(), chunkB.z());

        level.setBlockAndUpdate(valvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        level.setBlockAndUpdate(valvePos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        var valve = (PipeValveBlockEntity) level.getBlockEntity(valvePos);
        h.assertTrue(valve != null, "Missing PipeValveBlockEntity in chunkA");
        valve.placedBy(alice, ItemStack.EMPTY);
        valve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.BIDIRECTIONAL, 0, false, List.of());
        valve.refreshNow();
        h.assertTrue(valve.isGateEvaluated() && valve.isOpen(),
                "Powered REDSTONE_HIGH valve in chunkA should evaluate OPEN while chunkB is at level 33");

        // Demote ONLY chunkB from level 33 -> 34 (still kept at 34 by chunkA's level-33 ticket -> NO ChunkEvent.Unload!)
        chunkSource.removeTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, chunkB, 0);

        h.runAfterDelay(2, () -> {
            try {
                h.assertTrue(chunkSource.getChunkNow(chunkA.x(), chunkA.z()) != null,
                        "chunkA should remain loaded at ticket level 33");
                h.assertTrue(chunkSource.getChunkNow(chunkB.x(), chunkB.z()) == null,
                        "chunkB should have dropped out of getChunkNow after ticket demotion 33->34");
                // Querying valve.isOpen() directly (without refreshNow/ChunkEvent.Unload) MUST fail CLOSED and MUST NOT reload chunkB!
                h.assertTrue(!valve.isOpen(),
                        "P1: PipeValve at x=13 kept open cache after chunkB demoted 33->34 without ChunkEvent.Unload!");
                h.assertTrue(chunkSource.getChunkNow(chunkB.x(), chunkB.z()) == null,
                        "P1: PipeValve.isOpen() synchronously reloaded demoted chunkB!");
                h.succeed();
            } finally {
                if (chunkSource.getChunkNow(chunkA.x(), chunkA.z()) != null) {
                    level.setBlockAndUpdate(valvePos.above(), Blocks.AIR.defaultBlockState());
                    level.setBlockAndUpdate(valvePos, Blocks.AIR.defaultBlockState());
                }
                chunkSource.removeTicketWithRadius(net.minecraft.server.level.TicketType.FORCED, chunkA, 0);
            }
        });
    }

    /** Rev 2 regressions: bare-hand Sneak+Right-Click (real useItemOn/useWithoutItem + veto/non-configurable guards), synchronous canister reentrancy, lossy patched-fluid bucket guard, and Tank GUI real clicked() hidden-tab & 16-bucket guards. */
    private static void rev2SneakRightClickAndTankGuiSlots(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var bob = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var registries = level.registryAccess();

        // --- 1. Bare-hand Sneak+Right-Click on Fluid Pipes (hub vs arm targeting, symmetric disconnect/reconnect, offhand Shield, TriState.FALSE veto) ---
        var tankPos = new BlockPos(1, 2, 2);
        var fp1Pos = new BlockPos(2, 2, 2);
        var fp2Pos = new BlockPos(3, 2, 2);
        placeTank(h, tankPos, PressurizedTankTier.BASIC, alice);
        var fp1 = placePipe(h, fp1Pos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var fp2 = placePipe(h, fp2Pos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        var absFp1 = h.absolutePos(fp1Pos);

        alice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        alice.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
        alice.setShiftKeyDown(true);

        // Offhand Shield lifts TriState.DEFAULT -> TriState.TRUE on Fluid Pipe
        var westHubHit = new BlockHitResult(Vec3.atCenterOf(absFp1).add(-0.15, 0.0, 0.0), Direction.WEST, absFp1, false);
        var pipeEvent = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(
                alice, InteractionHand.MAIN_HAND, absFp1, westHubHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(pipeEvent);
        h.assertTrue(pipeEvent.getUseBlock() == net.minecraft.util.TriState.TRUE,
                "Offhand non-block item suppressed Sneak+Right-Click on Fluid Pipe!");

        // P1 Veto via FULL ServerPlayerGameMode.useItemOn() pipeline (useBlock=FALSE, useItem=DEFAULT):
        // Neither bare-hand Sneak+Right-Click nor Matter Wrench (PORTS or DISMANTLE) may bypass a block veto via ItemStack.useOn()!
        var fakeAlice = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level, alice.getGameProfile());
        fakeAlice.setPos(Vec3.atCenterOf(absFp1));
        java.util.function.Consumer<net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock> blockVeto =
                e -> {
                    if (e.getPos().equals(absFp1)) {
                        e.setUseBlock(net.minecraft.util.TriState.FALSE);
                    }
                };
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                net.neoforged.bus.api.EventPriority.HIGH, false,
                net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock.class, blockVeto);
        try {
            // Bare mainhand + offhand Shield under block veto: must stay TriState.FALSE and not mutate fp1
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD));
            fakeAlice.setShiftKeyDown(true);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, westHubHit);
            h.assertTrue(fp1.sideOverride(Direction.WEST) == PipeSideOverride.AUTO,
                    "P1: Bare-hand sneak mutated pipe through ServerPlayerGameMode.useItemOn despite useBlock=FALSE veto!");

            // Matter Wrench in PORTS mode under useBlock=FALSE / useItem=DEFAULT: must NOT mutate via ItemStack.useOn()!
            ItemStack wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, wrench);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            fakeAlice.setShiftKeyDown(false);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wrench, InteractionHand.MAIN_HAND, westHubHit);
            h.assertTrue(fp1.sideOverride(Direction.WEST) == PipeSideOverride.AUTO,
                    "P1: Matter Wrench (PORTS) bypassed useBlock=FALSE veto via MatterWrenchItem.useOn!");

            // Matter Wrench in DISMANTLE mode under useBlock=FALSE / useItem=DEFAULT: must NOT dismantle via ItemStack.useOn()!
            MatterWrenchItem.cycleMode(wrench, fakeAlice, level);
            MatterWrenchItem.cycleMode(wrench, fakeAlice, level);
            h.assertTrue(MatterWrenchItem.mode(wrench) == WrenchMode.DISMANTLE, "Expected DISMANTLE mode");
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wrench, InteractionHand.MAIN_HAND, westHubHit);
            h.assertTrue(level.getBlockState(absFp1).getBlock() instanceof TransportPipeBlock
                            && fp1.sideOverride(Direction.WEST) == PipeSideOverride.AUTO,
                    "P1: Matter Wrench (DISMANTLE) dismantled pipe despite useBlock=FALSE veto!");
        } finally {
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(blockVeto);
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            fakeAlice.setShiftKeyDown(false);
        }
        // Without veto, Matter Wrench (PORTS) through full ServerPlayerGameMode.useItemOn cycles WEST AUTO -> EXTRACT, then restore to AUTO
        ItemStack liveWrench = new ItemStack(ModContent.MATTER_WRENCH.get());
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, liveWrench);
        fakeAlice.gameMode.useItemOn(fakeAlice, level, liveWrench, InteractionHand.MAIN_HAND, westHubHit);
        h.assertTrue(fp1.sideOverride(Direction.WEST) == PipeSideOverride.EXTRACT,
                "Matter Wrench should still work via full ServerPlayerGameMode.useItemOn without veto");
        fp1.setSideOverride(Direction.WEST, PipeSideOverride.AUTO);
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

        alice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        alice.setShiftKeyDown(true);

        // P2: Offhand Shield MUST NOT lift TriState.DEFAULT on non-configurable Matter Terminal or Matter Drive FRONT face,
        // while Matter Drive configurable LEFT face DOES lift to TRUE!
        var termPos = new BlockPos(5, 2, 5);
        var drivePos = new BlockPos(6, 2, 5);
        h.setBlock(termPos, ModContent.MACHINES.get(MachineKind.TERMINAL).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var absTerm = h.absolutePos(termPos);
        var absDrive = h.absolutePos(drivePos);
        var termHit = new BlockHitResult(Vec3.atCenterOf(absTerm).add(0.0, 0.0, -0.5), Direction.NORTH, absTerm, false);
        var termEvt = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(alice, InteractionHand.MAIN_HAND, absTerm, termHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(termEvt);
        h.assertTrue(termEvt.getUseBlock() == net.minecraft.util.TriState.DEFAULT,
                "P2: Offhand Shield should not lift Matter Terminal to TriState.TRUE!");
        var driveFrontHit = new BlockHitResult(Vec3.atCenterOf(absDrive).add(0.0, 0.0, -0.5), Direction.NORTH, absDrive, false);
        var driveFrontEvt = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(alice, InteractionHand.MAIN_HAND, absDrive, driveFrontHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(driveFrontEvt);
        h.assertTrue(driveFrontEvt.getUseBlock() == net.minecraft.util.TriState.DEFAULT,
                "P2: Offhand Shield should not lift Matter Drive FRONT face to TriState.TRUE!");
        var driveSideHit = new BlockHitResult(Vec3.atCenterOf(absDrive).add(0.5, 0.0, 0.0), Direction.EAST, absDrive, false);
        var driveSideEvt = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(alice, InteractionHand.MAIN_HAND, absDrive, driveSideHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(driveSideEvt);
        h.assertTrue(driveSideEvt.getUseBlock() == net.minecraft.util.TriState.TRUE,
                "P2: Offhand Shield should lift Matter Drive configurable EAST side to TriState.TRUE!");

        // Clicking WEST face of hub via real useItemOn -> TRY_WITH_EMPTY_HAND -> useWithoutItem cycles AUTO -> EXTRACT -> INSERT -> DISABLED -> AUTO
        var fpState = level.getBlockState(absFp1);
        h.assertTrue(fp1.sideOverride(Direction.WEST) == PipeSideOverride.AUTO, "Expected initial AUTO on WEST");
        for (PipeSideOverride expected : List.of(PipeSideOverride.EXTRACT, PipeSideOverride.INSERT, PipeSideOverride.DISABLED, PipeSideOverride.AUTO)) {
            InteractionResult itemRes = fpState.useItemOn(ItemStack.EMPTY, level, alice, InteractionHand.MAIN_HAND, westHubHit);
            if (itemRes instanceof InteractionResult.TryEmptyHandInteraction) {
                fpState.useWithoutItem(level, alice, westHubHit);
            }
            h.assertTrue(fp1.sideOverride(Direction.WEST) == expected, "Expected " + expected + ", got " + fp1.sideOverride(Direction.WEST));
        }

        // Clicking protruding EAST arm (even on its UP face!) targets EAST and symmetrically disconnects BOTH fp1 & fp2!
        var eastArmHit = new BlockHitResult(Vec3.atCenterOf(absFp1).add(0.35, 0.125, 0.0), Direction.UP, absFp1, false);
        h.assertTrue(TransportPipeBlock.targetedSide(absFp1, eastArmHit.getLocation(), eastArmHit.getDirection()) == Direction.EAST,
                "Expected targetedSide on protruding east arm to be EAST");
        level.getBlockState(absFp1).useWithoutItem(level, alice, eastArmHit);
        h.assertTrue(fp1.sideOverride(Direction.EAST) == PipeSideOverride.DISABLED
                        && fp2.sideOverride(Direction.WEST) == PipeSideOverride.DISABLED
                        && fp1.modeOn(Direction.EAST) == PipeConnectionMode.NONE,
                "Pipe-to-pipe Sneak+Right-Click should symmetrically disconnect both adjacent pipes!");

        // Sneak+Right-Clicking EAST face of hub symmetrically reconnects BOTH fp1 & fp2!
        var eastHubHit = new BlockHitResult(Vec3.atCenterOf(absFp1).add(0.15, 0.0, 0.0), Direction.EAST, absFp1, false);
        level.getBlockState(absFp1).useWithoutItem(level, alice, eastHubHit);
        h.assertTrue(fp1.sideOverride(Direction.EAST) == PipeSideOverride.AUTO
                        && fp2.sideOverride(Direction.WEST) == PipeSideOverride.AUTO
                        && fp1.modeOn(Direction.EAST) == PipeConnectionMode.PIPE,
                "Pipe-to-pipe Sneak+Right-Click should symmetrically reconnect both adjacent pipes!");

        // P1 Spawn/Border protection: Alice toggling her PUBLIC pipe next to an adjacent PUBLIC pipe outside mayInteract() MUST NOT mirror onto the protected neighbor!
        var border = level.getWorldBorder();
        double prevCx = border.getCenterX();
        double prevCz = border.getCenterZ();
        double prevSize = border.getSize();
        var absFp2 = h.absolutePos(fp2Pos);
        try {
            border.setCenter(absFp1.getX() + 0.5, absFp1.getZ() + 0.5);
            border.setSize(1.0);
            h.assertTrue(level.mayInteract(alice, absFp1) && !level.mayInteract(alice, absFp2),
                    "WorldBorder setup failed for mayInteract boundary check");
            level.getBlockState(absFp1).useWithoutItem(level, alice, eastHubHit);
            h.assertTrue(fp1.sideOverride(Direction.EAST) == PipeSideOverride.DISABLED,
                    "Alice should still disconnect her own pipe inside mayInteract bounds");
            h.assertTrue(fp2.sideOverride(Direction.WEST) == PipeSideOverride.AUTO,
                    "P1: Pipe toggle mirrored across mayInteract boundary onto protected PUBLIC neighbor pipe!");
        } finally {
            border.setCenter(prevCx, prevCz);
            border.setSize(prevSize);
        }
        // Reconnect fp1/fp2 cleanly after border test
        level.getBlockState(absFp1).useWithoutItem(level, alice, eastHubHit);
        h.assertTrue(fp1.sideOverride(Direction.EAST) == PipeSideOverride.AUTO && fp2.sideOverride(Direction.WEST) == PipeSideOverride.AUTO,
                "Expected fp1/fp2 reconnected after border test");

        // Security: Alice toggling her Gas Pipe next to Bob's PRIVATE Gas Pipe must NOT mutate Bob's pipe!
        var aliceGasPos = new BlockPos(1, 2, 5);
        var bobGasPos = new BlockPos(2, 2, 5);
        var aliceGas = placePipe(h, aliceGasPos, PipeMedium.GAS, PipeTier.BASIC, alice);
        var bobGas = placePipe(h, bobGasPos, PipeMedium.GAS, PipeTier.BASIC, bob);
        h.assertTrue(bobGas.setSecurityMode(bob, SecurityMode.PRIVATE), "Bob sets his Gas Pipe PRIVATE");
        var absAliceGas = h.absolutePos(aliceGasPos);
        var aliceGasEastHit = new BlockHitResult(Vec3.atCenterOf(absAliceGas).add(0.15, 0.0, 0.0), Direction.EAST, absAliceGas, false);
        level.getBlockState(absAliceGas).useWithoutItem(level, alice, aliceGasEastHit);
        h.assertTrue(aliceGas.sideOverride(Direction.EAST) == PipeSideOverride.DISABLED, "Alice should disconnect her own side");
        h.assertTrue(bobGas.sideOverride(Direction.WEST) == PipeSideOverride.AUTO, "Alice must NOT modify Bob's PRIVATE neighbor pipe!");

        // --- 2. Bare-hand Sneak+Right-Click on Pressurized Tank ports (with offhand Shield, non-front only) ---
        var absTank = h.absolutePos(tankPos);
        alice.setPos(Vec3.atCenterOf(absTank));
        var tank = h.getBlockEntity(tankPos, ChemicalTankBlockEntity.class);
        var tankEastHit = new BlockHitResult(Vec3.atCenterOf(absTank).add(0.5, 0.0, 0.0), Direction.EAST, absTank, false);
        var tankEvent = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(
                alice, InteractionHand.MAIN_HAND, absTank, tankEastHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(tankEvent);
        h.assertTrue(tankEvent.getUseBlock() == net.minecraft.util.TriState.TRUE,
                "Offhand Shield suppressed Sneak+Right-Click on Pressurized Tank EAST side!");
        var tankNorthHit = new BlockHitResult(Vec3.atCenterOf(absTank).add(0.0, 0.0, -0.5), Direction.NORTH, absTank, false);
        var tankFrontEvent = new net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.RightClickBlock(
                alice, InteractionHand.MAIN_HAND, absTank, tankNorthHit);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(tankFrontEvent);
        h.assertTrue(tankFrontEvent.getUseBlock() == net.minecraft.util.TriState.DEFAULT,
                "P2: Offhand Shield should not lift Pressurized Tank FRONT face to TriState.TRUE!");
        var leftSide = MachinePortMode.Side.local(Direction.NORTH, Direction.EAST);
        h.assertTrue(tank.portMode(leftSide) == MachinePortMode.AUTOMATIC, "Tank port should start AUTOMATIC");
        level.getBlockState(absTank).useWithoutItem(level, alice, tankEastHit);
        h.assertTrue(tank.portMode(leftSide) == MachinePortMode.FLUID_INPUT,
                "Sneak+Right-Click on Tank side should cycle AUTOMATIC -> FLUID_INPUT, got " + tank.portMode(leftSide));
        level.getBlockState(absTank).useWithoutItem(level, alice, tankNorthHit);
        h.assertTrue(tank.portMode(leftSide) == MachinePortMode.FLUID_INPUT, "Front click mutated Tank port");

        alice.setShiftKeyDown(false);
        alice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);

        // --- 3. P0: Synchronous reentrant serverTick() during setChanged() MUST NOT duplicate canister contents! ---
        var reentPos = new BlockPos(4, 2, 5);
        var absReent = h.absolutePos(reentPos);
        var reentState = ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.NORTH);
        boolean[] reentered = {false};
        long[] seenCanisterOnCallback = {-1L};
        var reentTank = new ChemicalTankBlockEntity(absReent, reentState) {
            @Override public void setChanged() {
                super.setChanged();
                if (!reentered[0] && storedAmount() > 0L) {
                    reentered[0] = true;
                    seenCanisterOnCallback[0] = PressurizedCanisterItem.storedAmount(getItem(SLOT_DRAIN));
                    // Attempt synchronous reentrant serverTick() exactly as a neighbor comparator/callback could!
                    serverTick();
                }
            }
        };
        level.setBlock(absReent, reentState, 3);
        level.setBlockEntity(reentTank);
        reentTank.placedBy(alice, ItemStack.EMPTY);
        ItemStack reentCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(reentCan, BuiltinChemistry.HYDROGEN, 5_000);
        reentTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, reentCan);
        reentTank.serverTick();
        long remInCan = PressurizedCanisterItem.storedAmount(reentTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN));
        h.assertTrue(reentered[0], "Reentrant callback test hook did not trigger");
        h.assertTrue(seenCanisterOnCallback[0] == 1_000L,
                "P0: Canister slot was NOT updated before root commit callback! seen=" + seenCanisterOnCallback[0]);
        h.assertTrue(reentTank.storedAmount() == 4_000L && remInCan == 1_000L,
                "P0: Synchronous reentrant serverTick duplicated Hydrogen! tank=" + reentTank.storedAmount() + " can=" + remInCan);

        // --- 4. P1: Patched fluid (Heavy Water) MUST NOT degrade into plain Water Bucket in GUI OR hand! ---
        var guiTankPos = new BlockPos(5, 2, 2);
        var absGuiTank = h.absolutePos(guiTankPos);
        var guiTank = placeTank(h, guiTankPos, PressurizedTankTier.BASIC, alice);
        var heavyWater = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Heavy Water")).build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(guiTank.internalFluidBridge().insert(0, heavyWater, 2_000, tx) == 2_000, "Failed to seed Heavy Water");
            tx.commit();
        }
        // GUI SLOT_FILL rejects lossy vanilla bucket fill!
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        guiTank.serverTick();
        h.assertTrue(guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.BUCKET)
                        && guiTank.storedAmount() == 2_000L && guiTank.storedFluid().equals(heavyWater),
                "P1: GUI SLOT_FILL stripped DataComponents from Heavy Water into plain Water Bucket!");
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);

        // Hand useItemOn rejects lossy vanilla bucket fill!
        alice.setPos(Vec3.atCenterOf(absGuiTank));
        alice.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        var guiTankHit = new BlockHitResult(Vec3.atCenterOf(absGuiTank).add(0.5, 0.0, 0.0), Direction.EAST, absGuiTank, false);
        level.getBlockState(absGuiTank).useItemOn(alice.getMainHandItem(), level, alice, InteractionHand.MAIN_HAND, guiTankHit);
        h.assertTrue(alice.getMainHandItem().is(Items.BUCKET)
                        && guiTank.storedAmount() == 2_000L && guiTank.storedFluid().equals(heavyWater),
                "P1: Hand bucket click stripped DataComponents from Heavy Water into plain Water Bucket!");
        alice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        // Clear Heavy Water before standard bucket tests
        try (var tx = Transaction.openRoot()) {
            guiTank.internalFluidBridge().extract(0, heavyWater, 2_000, tx);
            tx.commit();
        }
        // P2: Exact BigInteger fluid verification near Long.MAX_VALUE (never saturates or overflows; aborts on negative/unmeasurable slots)
        var nearMaxHandler = new net.neoforged.neoforge.transfer.ResourceHandler<FluidResource>() {
            final long[] amounts = {Long.MAX_VALUE, 0L};
            @Override public int size() { return 2; }
            @Override public FluidResource getResource(int index) { return heavyWater; }
            @Override public long getAmountAsLong(int index) { return amounts[index]; }
            @Override public long getCapacityAsLong(int index, FluidResource r) { return Long.MAX_VALUE; }
            @Override public boolean isValid(int index, FluidResource r) { return true; }
            @Override public int insert(int index, FluidResource r, int a, TransactionContext tx) { return 0; }
            @Override public int extract(int index, FluidResource r, int a, TransactionContext tx) { return 0; }
        };
        var beforeMax = ChemicalTankBlockEntity.exactFluidTotal(nearMaxHandler, heavyWater);
        h.assertTrue(beforeMax != null && !ChemicalTankBlockEntity.preservedExactFill(beforeMax, beforeMax, 1_000),
                "P2: Unchanged Long.MAX_VALUE fluid total falsely passed preservedExactFill!");
        nearMaxHandler.amounts[1] = 1_000L;
        var afterMax = ChemicalTankBlockEntity.exactFluidTotal(nearMaxHandler, heavyWater);
        h.assertTrue(ChemicalTankBlockEntity.preservedExactFill(beforeMax, afterMax, 1_000),
                "P2: Genuine +1,000 mB increase above Long.MAX_VALUE should pass preservedExactFill!");
        nearMaxHandler.amounts[1] = -1L;
        h.assertTrue(ChemicalTankBlockEntity.exactFluidTotal(nearMaxHandler, heavyWater) == null,
                "P2: Negative slot amount must return null (unmeasurable) and abort!");

        // --- 5. Pressurized Tank GUI Fill/Drain Slots (Hopper lock, Water/Lava Buckets, Canister, NBT persistence) ---
        for (Direction d : Direction.values()) {
            h.assertTrue(guiTank.getSlotsForFace(d).length == 0, "Tank GUI slots must never expose WorldlyContainer slots to hoppers");
            h.assertTrue(!guiTank.canPlaceItemThroughFace(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.WATER_BUCKET), d),
                    "Hopper must not insert into Tank drain slot");
            h.assertTrue(!guiTank.canTakeItemThroughFace(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET), d),
                    "Hopper must not extract from Tank fill slot");
        }

        // Drain Water Bucket -> 1,000 mB physical Water (strictly storedFluid, NEVER converted to Matter!) + Empty Bucket; Fill Empty Bucket -> Water Bucket
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.WATER_BUCKET));
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 1_000L && FluidResource.of(Fluids.WATER).equals(guiTank.storedFluid())
                        && guiTank.storedSubstance() == null
                        && guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.BUCKET),
                "Tank drain slot failed on Water Bucket or silently converted physical Water to Matter");
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 0L && guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.WATER_BUCKET),
                "Tank fill slot failed on Water Bucket");

        // Drain Lava Bucket -> 1,000 mB physical Lava (strictly storedFluid, NEVER converted to Mineral Mix Matter!) + Fill Empty Bucket -> Lava Bucket
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.LAVA_BUCKET));
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 1_000L && FluidResource.of(Fluids.LAVA).equals(guiTank.storedFluid())
                        && guiTank.storedSubstance() == null
                        && guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.BUCKET),
                "Tank drain slot failed on Lava Bucket or silently converted physical Lava to Matter");
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 0L && guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.LAVA_BUCKET),
                "Tank fill slot failed on Lava Bucket");

        // Pressurized Canister (Hydrogen gas) -> Drain & Fill across ticks via GUI slots (4,000 u/t on Basic -> 2 ticks for 5,000 u)
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);
        ItemStack h2Can = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(h2Can, BuiltinChemistry.HYDROGEN, 5_000);
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, h2Can);
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 4_000L && BuiltinChemistry.HYDROGEN.equals(guiTank.storedSubstance()),
                "Tick 1 should drain 4,000 u Hydrogen, got " + guiTank.storedAmount());
        guiTank.serverTick();
        h.assertTrue(guiTank.storedAmount() == 5_000L && BuiltinChemistry.HYDROGEN.equals(guiTank.storedSubstance())
                        && PressurizedCanisterData.read(guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN)) instanceof PressurizedCanisterData.State.Empty,
                "Tick 2 should finish draining 5,000 u Hydrogen");
        ItemStack emptyCan = guiTank.removeItemNoUpdate(ChemicalTankBlockEntity.SLOT_DRAIN);
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, emptyCan);
        guiTank.serverTick();
        guiTank.serverTick();
        var refilled = PressurizedCanisterData.read(guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL));
        h.assertTrue(guiTank.storedAmount() == 0L && refilled instanceof PressurizedCanisterData.State.Matter rm
                        && BuiltinChemistry.HYDROGEN.equals(rm.key()) && rm.amount() == 5_000,
                "Tank fill slot failed to refill Hydrogen canister: " + refilled);

        // Slot item counts as stored content and survives NBT save/reload roundtrip!
        h.assertTrue(guiTank.hasStoredContents(), "Tank holding item in GUI slot must report hasStoredContents=true");
        CompoundTag savedTank = guiTank.saveWithoutMetadata(registries);
        var reloaded = new ChemicalTankBlockEntity(absGuiTank, level.getBlockState(absGuiTank));
        reloaded.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, savedTank));
        var reloadedState = PressurizedCanisterData.read(reloaded.getItem(ChemicalTankBlockEntity.SLOT_FILL));
        h.assertTrue(reloadedState instanceof PressurizedCanisterData.State.Matter rm2 && rm2.amount() == 5_000,
                "Tank GUI slot item failed to survive NBT save/reload roundtrip: " + reloadedState);

        // --- 6. Real menu.clicked() path: P2 16-bucket Shift-Click, P1 hidden-tab locking, port cycling & PRIVATE guard ---
        guiTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);
        bob.setPos(Vec3.atCenterOf(absGuiTank));
        alice.getInventory().clearContent();
        alice.getInventory().setItem(0, new ItemStack(Items.BUCKET, 16));
        alice.getInventory().setItem(1, new ItemStack(Items.WATER_BUCKET));
        var menu = new ChemicalTankMenu(1, alice.getInventory(), guiTank);
        alice.containerMenu = menu;
        try {
            // P2: Shift-clicking 16 empty buckets via real clicked(QUICK_MOVE) puts EXACTLY 1 into SLOT_FILL and leaves SLOT_DRAIN empty!
            menu.clicked(29, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, alice);
            h.assertTrue(guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.BUCKET)
                            && guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).getCount() == 1
                            && guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).isEmpty()
                            && alice.getInventory().getItem(0).getCount() == 15,
                    "P2: Shift-clicking 16 empty buckets spilled into SLOT_DRAIN! fill="
                            + guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL) + " drain="
                            + guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN));

            // P1: Switching to Filter/Settings tab (TAB_OTHER) locks Tank slots against clicked(), PICKUP, QUICK_MOVE, PICKUP_ALL & drag!
            h.assertTrue(menu.clickMenuButton(alice, ChemicalTankMenu.TAB_OTHER), "TAB_OTHER button failed");
            menu.clicked(ChemicalTankBlockEntity.SLOT_FILL, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, alice);
            menu.clicked(ChemicalTankBlockEntity.SLOT_FILL, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, alice);
            menu.clicked(30, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, alice); // WATER_BUCKET in hotbar slot 1
            h.assertTrue(guiTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.BUCKET)
                            && guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).isEmpty()
                            && alice.getInventory().getItem(1).is(Items.WATER_BUCKET),
                    "P1: Hidden Tank slots were mutated while Filter/Settings tab was active!");
            h.assertTrue(!menu.canTakeItemForPickAll(new ItemStack(Items.BUCKET), menu.getSlot(ChemicalTankBlockEntity.SLOT_FILL))
                            && !menu.canDragTo(menu.getSlot(ChemicalTankBlockEntity.SLOT_DRAIN)),
                    "P1: Hidden Tank slots allowed pick-all or drag-split!");

            // Switch back to Storage tab (TAB_STORAGE) -> Shift-Click works cleanly again!
            h.assertTrue(menu.clickMenuButton(alice, ChemicalTankMenu.TAB_STORAGE), "TAB_STORAGE button failed");
            menu.clicked(30, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE, alice);
            h.assertTrue(guiTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.WATER_BUCKET),
                    "Shift-clicking Water Bucket on Storage tab should route to SLOT_DRAIN");

            var tankLeft = MachinePortMode.Side.LEFT;
            h.assertTrue(guiTank.portMode(tankLeft) == MachinePortMode.AUTOMATIC, "Expected AUTOMATIC on guiTank LEFT");
            h.assertTrue(menu.clickMenuButton(alice, ChemicalTankMenu.CYCLE_PORT_BASE + tankLeft.ordinal()), "Menu port cycle button failed");
            h.assertTrue(guiTank.portMode(tankLeft) == MachinePortMode.FLUID_INPUT, "Menu port cycle did not advance LEFT to FLUID_INPUT");

            h.assertTrue(guiTank.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice sets guiTank PRIVATE");
            h.assertTrue(menu.stillValid(alice) && !menu.stillValid(bob), "PRIVATE Tank menu must reject foreign players");
        } finally {
            alice.containerMenu = alice.inventoryMenu;
        }

        h.succeed();
    }

    /** P0 Strict Tank Fluid/Matter Isolation + Void Excess toggle + CanisterEmptyRecipe crafting reset. */
    private static void tankFluidMatterIsolationVoidExcessAndCanisterEmpty(GameTestHelper h) {
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var level = h.getLevel();
        var registries = level.registryAccess();
        var waterId = Identifier.withDefaultNamespace("water");

        // --- 1. P0 Strict Isolation: Physical Minecraft Water vs ReMatter Matter Water (NEVER mix, NEVER silently convert!) ---
        var fluidTankPos = new BlockPos(1, 2, 2);
        var fluidTank = placeTank(h, fluidTankPos, PressurizedTankTier.BASIC, alice);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(fluidTankPos)));

        // Deposit 2,000 mB physical Minecraft Water via Pressurized Canister + 1,000 mB via Water Bucket
        ItemStack waterFluidCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeFluid(waterFluidCan, waterId, 2_000);
        h.assertTrue(fluidTank.interactCanister(alice, waterFluidCan), "Water Fluid Canister deposit into empty tank failed");
        h.assertTrue(PressurizedCanisterData.read(waterFluidCan) instanceof PressurizedCanisterData.State.Empty, "Water Fluid Canister should be empty");
        h.assertTrue(FluidResource.of(Fluids.WATER).equals(fluidTank.storedFluid()) && fluidTank.storedSubstance() == null
                        && fluidTank.storedAmount() == 2_000L,
                "P0: Physical Minecraft Water was converted to Matter instead of remaining storedFluid!");

        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.WATER_BUCKET));
        fluidTank.serverTick();
        h.assertTrue(FluidResource.of(Fluids.WATER).equals(fluidTank.storedFluid()) && fluidTank.storedSubstance() == null
                        && fluidTank.storedAmount() == 3_000L,
                "Water Bucket should append losslessly to storedFluid (3,000 mB)");
        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);

        // Attempt to deposit ReMatter Matter Water into the physical Water Tank (hand + GUI slot + direct insertSubstance) -> MUST ALL BE REJECTED with 0 loss!
        ItemStack waterMatterCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(waterMatterCan, BuiltinChemistry.WATER, 1_500);
        h.assertTrue(!fluidTank.interactCanister(alice, waterMatterCan), "P0: Tank holding physical Water accepted ReMatter Matter Water via hand!");
        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, waterMatterCan);
        fluidTank.serverTick();
        var afterAttempt = PressurizedCanisterData.read(fluidTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN));
        h.assertTrue(afterAttempt instanceof PressurizedCanisterData.State.Matter m && m.amount() == 1_500
                        && fluidTank.storedAmount() == 3_000L && FluidResource.of(Fluids.WATER).equals(fluidTank.storedFluid()),
                "P0: Tank holding physical Water mutated or lost contents on Matter Water GUI drain!");
        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);

        // Extracting with an EMPTY Pressurized Canister (hand AND GUI fill slot) MUST return State.Fluid(minecraft:water), NEVER State.Matter!
        ItemStack emptyCan1 = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeFluid(emptyCan1, waterId, 1_000); // partially filled Water Fluid Canister tops up cleanly in GUI Fill Slot!
        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, emptyCan1);
        fluidTank.serverTick();
        var topped = PressurizedCanisterData.read(fluidTank.getItem(ChemicalTankBlockEntity.SLOT_FILL));
        h.assertTrue(topped instanceof PressurizedCanisterData.State.Fluid tf && waterId.equals(tf.fluidId()) && tf.amount() == 4_000
                        && fluidTank.storedAmount() == 0L,
                "P0: Partially filled Water Fluid Canister failed to top up from physical Water Tank: " + topped);
        fluidTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);

        // Re-deposit 2,000 mB Water and extract with a brand-new EMPTY Canister via hand -> State.Fluid(minecraft:water)!
        ItemStack handDeposit = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeFluid(handDeposit, waterId, 2_000);
        h.assertTrue(fluidTank.interactCanister(alice, handDeposit), "Re-deposit Water failed");
        ItemStack emptyCan2 = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        h.assertTrue(fluidTank.interactCanister(alice, emptyCan2), "Empty Canister hand extraction failed");
        var handExtracted = PressurizedCanisterData.read(emptyCan2);
        h.assertTrue(handExtracted instanceof PressurizedCanisterData.State.Fluid ef && waterId.equals(ef.fluidId()) && ef.amount() == 2_000,
                "P0: Empty Canister pulled Matter instead of physical Minecraft Water: " + handExtracted);

        // Reverse direction: Tank holding ReMatter Matter Water strictly rejects physical Minecraft Water (Bucket, Canister, FluidBridge)!
        var matterTankPos = new BlockPos(3, 2, 2);
        var matterTank = placeTank(h, matterTankPos, PressurizedTankTier.BASIC, alice);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(matterTankPos)));
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(matterTank.insertSubstance(BuiltinChemistry.WATER, 2_500, tx) == 2_500L, "Seed Matter Water failed");
            tx.commit();
        }
        ItemStack physCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeFluid(physCan, waterId, 1_000);
        h.assertTrue(!matterTank.interactCanister(alice, physCan), "P0: Matter Water Tank accepted physical Water Canister!");
        h.assertTrue(PressurizedCanisterData.read(physCan) instanceof PressurizedCanisterData.State.Fluid pf && pf.amount() == 1_000,
                "P0: Rejected physical Water Canister lost its water!");
        matterTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.WATER_BUCKET));
        matterTank.serverTick();
        h.assertTrue(matterTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.WATER_BUCKET)
                        && matterTank.storedAmount() == 2_500L && BuiltinChemistry.WATER.equals(matterTank.storedSubstance()),
                "P0: Matter Water Tank drained physical Water Bucket!");
        matterTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);

        // --- 2. Void Excess toggle (Menu button, NBT persistence, Fluid/Matter excess voiding, mismatch safety, FILL_FROM_NETWORK safety) ---
        var voidTankPos = new BlockPos(5, 2, 2);
        var voidTank = placeTank(h, voidTankPos, PressurizedTankTier.BASIC, alice);
        var absVoid = h.absolutePos(voidTankPos);
        alice.setPos(Vec3.atCenterOf(absVoid));
        var menu = new ChemicalTankMenu(9, alice.getInventory(), voidTank);
        alice.containerMenu = menu;
        try {
            h.assertTrue(!voidTank.voidExcess() && !menu.voidExcess(), "Void Excess must default to OFF");
            h.assertTrue(menu.clickMenuButton(alice, ChemicalTankMenu.TOGGLE_VOID_EXCESS), "TOGGLE_VOID_EXCESS button failed");
            h.assertTrue(voidTank.voidExcess() && menu.voidExcess(), "Void Excess should now be ON");
        } finally {
            alice.containerMenu = alice.inventoryMenu;
        }
        // NBT persistence roundtrip of void_excess=true
        CompoundTag savedVoid = voidTank.saveWithoutMetadata(registries);
        var reloadedVoid = new ChemicalTankBlockEntity(absVoid, level.getBlockState(absVoid));
        reloadedVoid.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, savedVoid));
        h.assertTrue(!reloadedVoid.locked() && reloadedVoid.voidExcess(), "void_excess failed NBT save/reload roundtrip");

        // Fill voidTank to 100% (64,000 mB Water): excess matching Water voids cleanly via FluidBridge & GUI Drain Slot; mismatched Lava & Matter stay untouched!
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(voidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 64_000, tx) == 64_000, "Fill tank to cap");
            tx.commit();
        }
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(voidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 2_000, tx) == 2_000,
                    "Void Excess should accept & discard matching excess Water");
            h.assertTrue(voidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.LAVA), 1_000, tx) == 0,
                    "Void Excess MUST NEVER void mismatched Lava!");
            h.assertTrue(voidTank.insertSubstance(BuiltinChemistry.WATER, 1_000, tx) == 0L,
                    "Void Excess MUST NEVER void mismatched Matter into a Fluid Tank!");
            tx.commit();
        }
        h.assertTrue(voidTank.storedAmount() == 64_000L && FluidResource.of(Fluids.WATER).equals(voidTank.storedFluid()),
                "Tank must stay at 64,000 mB Water after voiding excess");
        voidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.WATER_BUCKET));
        voidTank.serverTick();
        h.assertTrue(voidTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.BUCKET) && voidTank.storedAmount() == 64_000L,
                "GUI Drain slot should drain & void excess Water Bucket when Void Excess is ON");
        voidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, new ItemStack(Items.LAVA_BUCKET));
        voidTank.serverTick();
        h.assertTrue(voidTank.getItem(ChemicalTankBlockEntity.SLOT_DRAIN).is(Items.LAVA_BUCKET),
                "GUI Drain slot MUST NOT void mismatched Lava Bucket!");
        voidTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, ItemStack.EMPTY);

        // Dump clears storedFluid cleanly; then test Matter Gas Void Excess + FILL_FROM_NETWORK anti-drain guard!
        voidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        h.assertTrue(voidTank.storedAmount() == 0L && voidTank.storedFluid().isEmpty(), "Dump failed to clear physical fluid");

        // Place a Matter Drive wired to voidTank with 100,000 u Hydrogen & FILL_FROM_NETWORK + voidExcess=true:
        // Tank must stop at 64,000 u and NEVER drain/void the Drive's remaining 36,000 u!
        var drivePos = new BlockPos(5, 2, 4);
        var cablePos = new BlockPos(5, 2, 3);
        h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var drive = h.getBlockEntity(drivePos, MachineBlockEntity.class);
        drive.placedBy(alice, ItemStack.EMPTY);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        drive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 100_000L));
        h.setBlock(cablePos, ModContent.MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(cablePos), alice.getUUID(), SecurityMode.PUBLIC);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cablePos));
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(voidTank.insertSubstance(BuiltinChemistry.HYDROGEN, 63_000, tx) == 63_000L, "Seed 63k Hydrogen");
            tx.commit();
        }
        voidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.FILL_FROM_NETWORK, TankFilter.ofMatter(BuiltinChemistry.HYDROGEN), false);
        for (int t = 0; t < 25; t++) voidTank.serverTick();
        h.assertTrue(voidTank.storedAmount() == 64_000L && drive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 99_000L,
                "CRITICAL: FILL_FROM_NETWORK with Void Excess drained/voided Drive storage! tank="
                        + voidTank.storedAmount() + " drive=" + drive.matterStore().amount(BuiltinChemistry.HYDROGEN));
        // Meanwhile, pushing excess Hydrogen from a Gas Pipe/endpoint into the full voidTank DOES void cleanly while Oxygen is rejected!
        voidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, TankFilter.ofMatter(BuiltinChemistry.HYDROGEN), false);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(voidTank.insertSubstance(BuiltinChemistry.HYDROGEN, 5_000, tx) == 5_000L,
                    "Void Excess should discard matching excess Hydrogen");
            h.assertTrue(voidTank.insertSubstance(BuiltinChemistry.OXYGEN, 5_000, tx) == 0L,
                    "Void Excess MUST reject mismatched Oxygen");
            tx.commit();
        }
        h.assertTrue(voidTank.storedAmount() == 64_000L, "Hydrogen tank should stay at 64,000 u");

        // --- 3. CanisterEmptyRecipe: empties Fluid & Matter canisters (all tiers, preserves CUSTOM_NAME), rejects empty & locked canisters! ---
        ItemStack namedFluidCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeFluid(namedFluidCan, waterId, 4_000);
        namedFluidCan.set(DataComponents.CUSTOM_NAME, Component.literal("Cooling Water"));
        var fluidInput = CraftingInput.of(1, 1, List.of(namedFluidCan));
        var fluidMatch = level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, fluidInput, level);
        h.assertTrue(fluidMatch.isPresent(), "CanisterEmptyRecipe did not match filled Fluid Canister");
        ItemStack fluidOut = fluidMatch.get().value().assemble(fluidInput);
        h.assertTrue(fluidOut.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get())
                        && PressurizedCanisterData.read(fluidOut) instanceof PressurizedCanisterData.State.Empty
                        && fluidOut.get(PressurizedCanisterData.TYPE.get()) == null
                        && Component.literal("Cooling Water").equals(fluidOut.get(DataComponents.CUSTOM_NAME)),
                "CanisterEmptyRecipe failed to empty Fluid Canister cleanly while preserving custom name");

        ItemStack primalMatterCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.PRIMAL).get());
        PressurizedCanisterData.writeMatter(primalMatterCan, BuiltinChemistry.HYDROGEN, 123_456);
        var matterInput = CraftingInput.of(1, 1, List.of(primalMatterCan));
        var matterMatch = level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, matterInput, level);
        h.assertTrue(matterMatch.isPresent(), "CanisterEmptyRecipe did not match filled Primal Matter Canister");
        ItemStack matterOut = matterMatch.get().value().assemble(matterInput);
        h.assertTrue(matterOut.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.PRIMAL).get())
                        && PressurizedCanisterData.read(matterOut) instanceof PressurizedCanisterData.State.Empty,
                "CanisterEmptyRecipe failed to empty Primal Matter Canister");

        // Already-empty Canister MUST NOT match!
        var emptyInput = CraftingInput.of(1, 1, List.of(matterOut));
        h.assertTrue(level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, emptyInput, level).isEmpty(),
                "CanisterEmptyRecipe must reject already-empty canisters");

        // Locked/unknown-schema Canister MUST NOT match!
        ItemStack lockedCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        CompoundTag futureTag = new CompoundTag();
        futureTag.putInt("schema", 99);
        futureTag.putString("mode", "exotic_future");
        lockedCan.set(PressurizedCanisterData.TYPE.get(), new PressurizedCanisterData(futureTag));
        var lockedInput = CraftingInput.of(1, 1, List.of(lockedCan));
        h.assertTrue(level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, lockedInput, level).isEmpty(),
                "CanisterEmptyRecipe MUST reject State.Locked unknown-schema canisters!");

        // CanisterEmptyRecipe: all 4 tiers, empty remainders, reject stacked (count=2) and mixed 2-item grids!
        for (var tier : PressurizedCanisterTier.values()) {
            ItemStack filled = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(tier).get());
            PressurizedCanisterData.writeFluid(filled, waterId, 1_000);
            var singleIn = CraftingInput.of(1, 1, List.of(filled));
            var rec = level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING, singleIn, level);
            h.assertTrue(rec.isPresent(), "CanisterEmptyRecipe missed tier " + tier.id());
            var rem = rec.get().value().getRemainingItems(singleIn);
            h.assertTrue(rem.stream().allMatch(ItemStack::isEmpty), "CanisterEmptyRecipe left unexpected crafting remainder!");
            ItemStack stacked = filled.copy();
            stacked.setCount(2);
            h.assertTrue(level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,
                    CraftingInput.of(1, 1, List.of(stacked)), level).isEmpty(), "CanisterEmptyRecipe accepted stacked count=2!");
            h.assertTrue(level.recipeAccess().getRecipeFor(net.minecraft.world.item.crafting.RecipeType.CRAFTING,
                    CraftingInput.of(2, 1, List.of(filled, new ItemStack(Items.STONE))), level).isEmpty(),
                    "CanisterEmptyRecipe accepted mixed 2-item input!");
        }

        // --- 4. Rev 3 Pass-2 Regressions: P0 Drive callback (DRAIN & FILL), P1-1 Shift full-canister guard, P2-1 flowing_water, P2-2 output cap, P2-3 patched display, partial void rollback, real pipes, unauthorized toggle & invalid NBT ---

        // P0: Synchronous Drive.setChanged() callback during BOTH DRAIN_TO_NETWORK and FILL_FROM_NETWORK MUST observe already-updated Tank state!
        var cbDrivePos = new BlockPos(7, 2, 4);
        var cbCablePos = new BlockPos(7, 2, 3);
        var cbTankPos = new BlockPos(7, 2, 2);
        var absCbDrive = h.absolutePos(cbDrivePos);
        var cbDriveState = ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH);
        var cbTank = placeTank(h, cbTankPos, PressurizedTankTier.BASIC, alice);
        boolean[] cbDrainFired = {false};
        boolean[] cbFillFired = {false};
        long[] cbTankSeenOnDrain = {-1L};
        long[] cbTankSeenOnFill = {-1L};
        ItemStack cbCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        var cbDrive = new MachineBlockEntity(absCbDrive, cbDriveState) {
            @Override public void setChanged() {
                super.setChanged();
                if (!cbDrainFired[0] && cbTank.transferMode() == ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK) {
                    cbDrainFired[0] = true;
                    cbTankSeenOnDrain[0] = cbTank.storedAmount();
                    // Attempt to extract the already-drained 100 u H2 into an empty canister during Drive's setChanged()!
                    cbTank.interactCanister(alice, cbCan);
                } else if (!cbFillFired[0] && cbTank.transferMode() == ChemicalTankBlockEntity.TransferMode.FILL_FROM_NETWORK) {
                    cbFillFired[0] = true;
                    cbTankSeenOnFill[0] = cbTank.storedAmount();
                    // Attempt to insert 1,000 u H2 into the already-filled Tank during Drive's setChanged()!
                    try (var tx = Transaction.openRoot()) {
                        cbTank.insertSubstance(BuiltinChemistry.HYDROGEN, 1_000L, tx);
                        tx.commit();
                    }
                }
            }
        };
        level.setBlock(absCbDrive, cbDriveState, 3);
        level.setBlockEntity(cbDrive);
        cbDrive.placedBy(alice, ItemStack.EMPTY);
        cbDrive.setItem(cbDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.setBlock(cbCablePos, ModContent.MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(cbCablePos), alice.getUUID(), SecurityMode.PUBLIC);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cbCablePos));
        // 4a. DRAIN_TO_NETWORK: Tank has 100 u H2 -> Drive gets 100 u -> callback sees Tank at 0 u -> canister stays EMPTY (no dupe!)
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cbTank.insertSubstance(BuiltinChemistry.HYDROGEN, 100L, tx) == 100L, "Seed 100 u H2");
            tx.commit();
        }
        cbTank.configure(alice, ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, TankFilter.ofMatter(BuiltinChemistry.HYDROGEN), false);
        cbTank.serverTick();
        h.assertTrue(cbDrainFired[0] && cbTankSeenOnDrain[0] == 0L
                        && cbTank.storedAmount() == 0L
                        && cbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 100L
                        && PressurizedCanisterItem.storedAmount(cbCan) == 0,
                "P0: DRAIN_TO_NETWORK Drive callback duplicated H2! seen=" + cbTankSeenOnDrain[0]
                        + " tank=" + cbTank.storedAmount() + " drive=" + cbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN)
                        + " can=" + PressurizedCanisterItem.storedAmount(cbCan));
        // 4b. FILL_FROM_NETWORK: Tank at 63,900 u + Drive has 100 u -> Tank receives 100 u (64,000 u) BEFORE callback -> callback cannot push Tank to 65,000 u!
        cbTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, TankFilter.ofMatter(BuiltinChemistry.HYDROGEN), false);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cbTank.insertSubstance(BuiltinChemistry.HYDROGEN, 63_900L, tx) == 63_900L, "Seed 63,900 u H2");
            tx.commit();
        }
        cbTank.configure(alice, ChemicalTankBlockEntity.TransferMode.FILL_FROM_NETWORK, TankFilter.ofMatter(BuiltinChemistry.HYDROGEN), false);
        cbTank.serverTick();
        h.assertTrue(cbFillFired[0] && cbTankSeenOnFill[0] == 64_000L
                        && cbTank.storedAmount() == 64_000L
                        && cbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 0L,
                "P0: FILL_FROM_NETWORK Drive callback exceeded tank capacity! seen=" + cbTankSeenOnFill[0]
                        + " tank=" + cbTank.storedAmount() + " drive=" + cbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN));

        // P1-1: Holding Shift on full Void-Excess Tank with 15,000/16,000 Canister -> 1st click fills to 16,000, 2nd click MUST NOT deposit/void!
        var shiftVoidPos = new BlockPos(1, 2, 5);
        var shiftVoidTank = placeTank(h, shiftVoidPos, PressurizedTankTier.BASIC, alice);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(shiftVoidPos)));
        shiftVoidTank.setVoidExcess(alice, true);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(shiftVoidTank.insertSubstance(BuiltinChemistry.HYDROGEN, 64_000L, tx) == 64_000L, "Seed full H2 tank");
            tx.commit();
        }
        alice.setShiftKeyDown(true);
        try {
            ItemStack almostFullH2 = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
            PressurizedCanisterData.writeMatter(almostFullH2, BuiltinChemistry.HYDROGEN, 15_000);
            h.assertTrue(shiftVoidTank.interactCanister(alice, almostFullH2), "1st Shift-click should top up 15k -> 16k");
            h.assertTrue(PressurizedCanisterItem.storedAmount(almostFullH2) == 16_000 && shiftVoidTank.storedAmount() == 63_000L,
                    "Expected 16k in canister and 63k in tank after 1st Shift-click");
            try (var tx = Transaction.openRoot()) { shiftVoidTank.insertSubstance(BuiltinChemistry.HYDROGEN, 1_000L, tx); tx.commit(); }
            h.assertTrue(!shiftVoidTank.interactCanister(alice, almostFullH2)
                            && PressurizedCanisterItem.storedAmount(almostFullH2) == 16_000,
                    "P1-1: 2nd Shift-click with full Matter Canister deposited/voided its contents into Void-Excess Tank!");

            // Same check for physical Fluid Canister!
            shiftVoidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 64_000, tx) == 64_000, "Seed full Water tank");
                tx.commit();
            }
            ItemStack almostFullWater = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
            PressurizedCanisterData.writeFluid(almostFullWater, waterId, 15_000);
            h.assertTrue(shiftVoidTank.interactCanister(alice, almostFullWater) && PressurizedCanisterItem.storedAmount(almostFullWater) == 16_000,
                    "1st Shift-click should top up Water Canister 15k -> 16k");
            try (var tx = Transaction.openRoot()) { shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 1_000, tx); tx.commit(); }
            h.assertTrue(!shiftVoidTank.interactCanister(alice, almostFullWater)
                            && PressurizedCanisterItem.storedAmount(almostFullWater) == 16_000,
                    "P1-1: 2nd Shift-click with full Water Canister deposited/voided its contents into Void-Excess Tank!");
        } finally {
            alice.setShiftKeyDown(false);
        }

        // P2-1: Non-patched Fluids.FLOWING_WATER MUST NOT convert to still WATER_BUCKET in GUI OR Hand!
        shiftVoidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        shiftVoidTank.setVoidExcess(alice, false);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.FLOWING_WATER), 1_000, tx) == 1_000, "Seed flowing_water");
            tx.commit();
        }
        shiftVoidTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        shiftVoidTank.serverTick();
        h.assertTrue(shiftVoidTank.getItem(ChemicalTankBlockEntity.SLOT_FILL).is(Items.BUCKET)
                        && shiftVoidTank.storedAmount() == 1_000L
                        && FluidResource.of(Fluids.FLOWING_WATER).equals(shiftVoidTank.storedFluid()),
                "P2-1: GUI SLOT_FILL converted flowing_water into still WATER_BUCKET!");
        shiftVoidTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, ItemStack.EMPTY);
        alice.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        h.assertTrue(!shiftVoidTank.interactBucket(alice, InteractionHand.MAIN_HAND)
                        && alice.getMainHandItem().is(Items.BUCKET) && shiftVoidTank.storedAmount() == 1_000L,
                "P2-1: Hand bucket click converted flowing_water into still WATER_BUCKET!");
        alice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);

        // P2-2: Output-only FLUID_OUTPUT side MUST report 0 capacity for non-empty invalid resources, full capacity for EMPTY!
        var westSide = MachinePortMode.Side.local(Direction.NORTH, Direction.WEST);
        h.assertTrue(shiftVoidTank.setPortMode(alice, westSide, MachinePortMode.FLUID_OUTPUT), "Set WEST to FLUID_OUTPUT");
        var outFluidCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(shiftVoidPos), Direction.WEST);
        h.assertTrue(outFluidCap != null
                        && outFluidCap.getCapacityAsLong(0, FluidResource.of(Fluids.WATER)) == 0L
                        && outFluidCap.getCapacityAsLong(0, FluidResource.EMPTY) == shiftVoidTank.capacity(),
                "P2-2: FLUID_OUTPUT side advertised non-zero capacity for invalid non-empty resource!");

        // P2-3: Patched fluid preserves DataComponents (Heavy Water) in PUBLIC getUpdateTag/handleUpdateTag, fluidDisplayName, and ChemicalTankPayload.State (PRIVATE leaks nothing)!
        shiftVoidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        var heavyWater = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Heavy Water")).build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(shiftVoidTank.internalFluidBridge().insert(0, heavyWater, 1_500, tx) == 1_500, "Seed Heavy Water");
            tx.commit();
        }
        h.assertTrue("Heavy Water".equals(ChemicalTankBlockEntity.fluidDisplayName(heavyWater).getString()),
                "P2-3: fluidDisplayName did not preserve CUSTOM_NAME");
        CompoundTag pubUpdate = shiftVoidTank.getUpdateTag(registries);
        var clientMirror = new ChemicalTankBlockEntity(h.absolutePos(shiftVoidPos), level.getBlockState(h.absolutePos(shiftVoidPos)));
        clientMirror.handleUpdateTag(TagValueInput.create(ProblemReporter.DISCARDING, registries, pubUpdate));
        h.assertTrue(heavyWater.equals(clientMirror.storedFluid()) && clientMirror.storedAmount() == 1_500L,
                "P2-3: PUBLIC tank update tag lost FluidResource DataComponents!");
        var statePacket = new dev.latrox.rematter.network.ChemicalTankPayload.State(
                1, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                null, null, shiftVoidTank.storedDisplayContentId(), 1_500L, false, "", shiftVoidTank.packedPortModes(), heavyWater);
        var regBuf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(regBuf, statePacket);
        var decodedState = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(regBuf);
        h.assertTrue(heavyWater.equals(decodedState.displayFluid())
                        && decodedState.packedPortModes() == shiftVoidTank.packedPortModes()
                        && decodedState.storedAmount() == 1_500L,
                "P2-3: ChemicalTankPayload.State lost patched displayFluid or packedPortModes!");
        h.assertTrue(shiftVoidTank.setSecurityMode(alice, SecurityMode.PRIVATE), "Set shiftVoidTank PRIVATE");
        h.assertTrue(!shiftVoidTank.getUpdateTag(registries).contains("fluid"), "PRIVATE tank leaked patched fluid in update tag!");

        // Partial void overflow with child-commit + root-abort cleanly rolls back Tank amount!
        shiftVoidTank.setSecurityMode(alice, SecurityMode.PUBLIC);
        shiftVoidTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        shiftVoidTank.setVoidExcess(alice, true);
        try (var tx = Transaction.openRoot()) {
            shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 63_000, tx);
            tx.commit();
        }
        try (var root = Transaction.openRoot()) {
            try (var child = Transaction.open(root)) {
                int accepted = shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 2_000, child);
                h.assertTrue(accepted == 2_000 && shiftVoidTank.storedAmount() == 64_000L, "Partial void child insert failed");
                child.commit();
            }
            h.assertTrue(shiftVoidTank.storedAmount() == 64_000L, "Child commit should be visible inside root");
            // Abort root without committing!
        }
        h.assertTrue(shiftVoidTank.storedAmount() == 63_000L, "Partial void child-commit + root-abort failed to roll back Tank to 63,000!");

        // Real Fluid Pipe pushing into full Void-Excess Tank voids excess without backing up!
        var srcPipeTankPos = new BlockPos(3, 2, 5);
        var fPipePos = new BlockPos(2, 2, 5);
        var srcPipeTank = placeTank(h, srcPipeTankPos, PressurizedTankTier.BASIC, alice);
        var fPipe = placePipe(h, fPipePos, PipeMedium.FLUID, PipeTier.BASIC, alice);
        try (var tx = Transaction.openRoot()) {
            srcPipeTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 5_000, tx);
            shiftVoidTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 1_000, tx); // fill to 64,000
            tx.commit();
        }
        fPipe.setSideOverride(Direction.EAST, PipeSideOverride.EXTRACT);
        fPipe.serverTick();
        h.assertTrue(srcPipeTank.storedAmount() == 4_000L && shiftVoidTank.storedAmount() == 64_000L,
                "Real Basic Fluid Pipe (1,000 mB/t) failed to push & void excess into full Void-Excess Tank! src="
                        + srcPipeTank.storedAmount() + " dst=" + shiftVoidTank.storedAmount());

        // Real Gas Pipe pushing into full Void-Excess Tank voids excess Hydrogen without backing up!
        var gSrcPos = new BlockPos(5, 2, 6);
        var gPipePos = new BlockPos(6, 2, 6);
        var gDstPos = new BlockPos(7, 2, 6);
        var gSrc = placeTank(h, gSrcPos, PressurizedTankTier.BASIC, alice);
        var gPipe = placePipe(h, gPipePos, PipeMedium.GAS, PipeTier.BASIC, alice);
        var gDst = placeTank(h, gDstPos, PressurizedTankTier.BASIC, alice);
        gDst.setVoidExcess(alice, true);
        try (var tx = Transaction.openRoot()) {
            gSrc.insertSubstance(BuiltinChemistry.HYDROGEN, 5_000L, tx);
            gDst.insertSubstance(BuiltinChemistry.HYDROGEN, 64_000L, tx);
            tx.commit();
        }
        gPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        gPipe.serverTick();
        h.assertTrue(gSrc.storedAmount() == 4_000L && gDst.storedAmount() == 64_000L,
                "Real Basic Gas Pipe (1,000 u/t) failed to push & void excess Hydrogen into full Void-Excess Tank! src="
                        + gSrc.storedAmount() + " dst=" + gDst.storedAmount());

        // Unauthorized toggle on PRIVATE tank & invalid void_excess NBT type (IntTag instead of ByteTag -> locks Tank!)
        var bob = h.makeMockPlayer(GameType.SURVIVAL);
        bob.setPos(Vec3.atCenterOf(h.absolutePos(shiftVoidPos)));
        shiftVoidTank.setSecurityMode(alice, SecurityMode.PRIVATE);
        h.assertTrue(!shiftVoidTank.setVoidExcess(bob, false) && shiftVoidTank.voidExcess(),
                "Unauthorized player toggled void_excess on PRIVATE tank!");
        CompoundTag badVoidNbt = shiftVoidTank.saveWithoutMetadata(registries);
        badVoidNbt.putInt("void_excess", 1); // IntTag instead of ByteTag!
        var badLoaded = new ChemicalTankBlockEntity(h.absolutePos(shiftVoidPos), level.getBlockState(h.absolutePos(shiftVoidPos)));
        badLoaded.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, registries, badVoidNbt));
        h.assertTrue(badLoaded.locked(), "Invalid IntTag void_excess must lock Tank instead of silently dropping!");

        // --- 5. Rev 3 Pass-2 Follow-up Regressions: P0 Drive/Terminal hand-canister callbacks, P1-1 WorldBorder mayInteract, P1-2 oversized/deep CUSTOM_DATA display bounding ---

        // 5a. P0: Direct Drive & Terminal hand-canister deposit/extract + Terminal inventory transfer update canister BEFORE Drive.setChanged()!
        var hDrivePos = new BlockPos(1, 2, 7);
        var hCablePos = new BlockPos(2, 2, 7);
        var hTermPos = new BlockPos(3, 2, 7);
        var absHDrive = h.absolutePos(hDrivePos);
        var absHTerm = h.absolutePos(hTermPos);
        var hDriveState = ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH);
        var hTermState = ModContent.MACHINES.get(MachineKind.TERMINAL).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.EAST);
        var fakeAlice = net.neoforged.neoforge.common.util.FakePlayerFactory.get(level, alice.getGameProfile());
        fakeAlice.setPos(Vec3.atCenterOf(absHDrive));
        Runnable[] driveCallback = {null};
        var handCbDrive = new MachineBlockEntity(absHDrive, hDriveState) {
            @Override public void setChanged() {
                super.setChanged();
                Runnable action = driveCallback[0];
                if (action != null) {
                    driveCallback[0] = null;
                    action.run();
                }
            }
        };
        level.setBlock(absHDrive, hDriveState, 3);
        level.setBlockEntity(handCbDrive);
        handCbDrive.placedBy(alice, ItemStack.EMPTY);
        handCbDrive.setItem(handCbDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.setBlock(hCablePos, ModContent.MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(hCablePos), alice.getUUID(), SecurityMode.PUBLIC);
        level.setBlock(absHTerm, hTermState, 3);
        var handTerm = (MachineBlockEntity) level.getBlockEntity(absHTerm);
        handTerm.placedBy(alice, ItemStack.EMPTY);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(hCablePos));

        // Direct Drive deposit callback: canister is emptied BEFORE setChanged() -> reentrant hand click cannot deposit 1,000 u twice!
        ItemStack depCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(depCan, BuiltinChemistry.HYDROGEN, 1_000);
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, depCan);
        fakeAlice.setShiftKeyDown(false);
        boolean[] depCbRan = {false};
        driveCallback[0] = () -> {
            depCbRan[0] = true;
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHDrive, fakeAlice, InteractionHand.MAIN_HAND, handCbDrive);
        };
        PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHDrive, fakeAlice, InteractionHand.MAIN_HAND, handCbDrive);
        h.assertTrue(depCbRan[0]
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 1_000L
                        && PressurizedCanisterItem.storedAmount(depCan) == 0,
                "P0: Drive hand deposit setChanged() callback duplicated H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(depCan));

        // Direct Drive Shift-extract callback: canister is topped up BEFORE setChanged() -> reentrant Shift-extract cannot double-debit or overwrite!
        handCbDrive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 3_000L)); // total 4,000 u H2
        ItemStack extCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(extCan, BuiltinChemistry.HYDROGEN, 15_000); // 1,000 u room
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, extCan);
        fakeAlice.setShiftKeyDown(true);
        boolean[] extCbRan = {false};
        driveCallback[0] = () -> {
            extCbRan[0] = true;
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHDrive, fakeAlice, InteractionHand.MAIN_HAND, handCbDrive);
        };
        try {
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHDrive, fakeAlice, InteractionHand.MAIN_HAND, handCbDrive);
        } finally {
            fakeAlice.setShiftKeyDown(false);
        }
        h.assertTrue(extCbRan[0]
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 3_000L
                        && PressurizedCanisterItem.storedAmount(extCan) == 16_000,
                "P0: Drive hand Shift-extract setChanged() callback lost/overwrote H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(extCan));

        // Terminal Shift-deposit & Shift-extract via network: canister updates BEFORE network.markChanged()!
        ItemStack termDepCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(termDepCan, BuiltinChemistry.HYDROGEN, 1_000);
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, termDepCan);
        fakeAlice.setShiftKeyDown(true);
        boolean[] termDepCbRan = {false};
        driveCallback[0] = () -> {
            termDepCbRan[0] = true;
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHTerm, fakeAlice, InteractionHand.MAIN_HAND, handTerm);
        };
        try {
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHTerm, fakeAlice, InteractionHand.MAIN_HAND, handTerm);
        } finally {
            fakeAlice.setShiftKeyDown(false);
        }
        // Terminal Shift-deposit callback: 3,000 u in Drive + 1,000 u in Canister -> canister is emptied BEFORE network.markChanged(),
        // so a reentrant Shift-click on Terminal sees an EMPTY canister and extracts all 4,000 u (total strictly conserved at 4,000 u, NOT duplicated to 5,000 u)!
        h.assertTrue(termDepCbRan[0]
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 0L
                        && PressurizedCanisterItem.storedAmount(termDepCan) == 4_000,
                "P0: Terminal Shift-deposit callback duplicated H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(termDepCan));

        // Terminal Shift-extract callback: with 20,000 u in Drive and empty 16,000 u canister, canister MUST be written BEFORE network.markChanged()
        // so a reentrant Shift-click sees the 16,000 u canister (depositing it back cleanly) instead of extracting another 4,000 u and overwriting!
        handCbDrive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, 20_000L)); // total 20,000 u
        ItemStack termExtCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, termExtCan);
        fakeAlice.setShiftKeyDown(true);
        boolean[] termExtCbRan = {false};
        driveCallback[0] = () -> {
            termExtCbRan[0] = true;
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHTerm, fakeAlice, InteractionHand.MAIN_HAND, handTerm);
        };
        try {
            PressurizedCanisterItem.interactWithMachine(fakeAlice.getMainHandItem(), level, absHTerm, fakeAlice, InteractionHand.MAIN_HAND, handTerm);
        } finally {
            fakeAlice.setShiftKeyDown(false);
        }
        h.assertTrue(termExtCbRan[0]
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 20_000L
                        && PressurizedCanisterItem.storedAmount(termExtCan) == 0,
                "P0: Terminal Shift-extract callback lost/overwrote H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(termExtCan));
        handCbDrive.matterStore().apply(Map.of(BuiltinChemistry.HYDROGEN, 16_000L), Map.of()); // back to 4,000 u for transferInInventory checks

        // Terminal GUI transferInInventory drain & fill callbacks!
        ItemStack invCan = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        PressurizedCanisterData.writeMatter(invCan, BuiltinChemistry.HYDROGEN, 1_000);
        fakeAlice.getInventory().clearContent();
        fakeAlice.getInventory().setItem(0, invCan);
        boolean[] invDrainCbRan = {false};
        var handNet = handTerm.matterNetwork(true);
        driveCallback[0] = () -> {
            invDrainCbRan[0] = true;
            PressurizedCanisterItem.transferInInventory(fakeAlice.getInventory(), handNet, handTerm, BuiltinChemistry.HYDROGEN, true);
        };
        int drainedInv = PressurizedCanisterItem.transferInInventory(fakeAlice.getInventory(), handNet, handTerm, BuiltinChemistry.HYDROGEN, true);
        h.assertTrue(invDrainCbRan[0] && drainedInv == 1_000
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 5_000L
                        && PressurizedCanisterItem.storedAmount(invCan) == 0,
                "P0: Terminal transferInInventory drain callback duplicated H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(invCan));
        PressurizedCanisterData.writeMatter(invCan, BuiltinChemistry.HYDROGEN, 15_000);
        boolean[] invFillCbRan = {false};
        driveCallback[0] = () -> {
            invFillCbRan[0] = true;
            PressurizedCanisterItem.transferInInventory(fakeAlice.getInventory(), handNet, handTerm, BuiltinChemistry.HYDROGEN, false);
        };
        int filledInv = PressurizedCanisterItem.transferInInventory(fakeAlice.getInventory(), handNet, handTerm, BuiltinChemistry.HYDROGEN, false);
        h.assertTrue(invFillCbRan[0] && filledInv == 1_000
                        && handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 4_000L
                        && PressurizedCanisterItem.storedAmount(invCan) == 16_000,
                "P0: Terminal transferInInventory fill callback corrupted H2! drive="
                        + handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) + " can=" + PressurizedCanisterItem.storedAmount(invCan));
        fakeAlice.getInventory().clearContent();

        // 5b. P1-1: WorldBorder mayInteract guard via real FakePlayer.gameMode.useItemOn() on BOTH PUBLIC Tank and PUBLIC Drive!
        var borderTankPos = new BlockPos(4, 2, 7);
        var absBorderTank = h.absolutePos(borderTankPos);
        var borderTank = placeTank(h, borderTankPos, PressurizedTankTier.BASIC, alice);
        borderTank.setSecurityMode(alice, SecurityMode.PUBLIC);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.insertSubstance(BuiltinChemistry.HYDROGEN, 10_000L, tx) == 10_000L, "Seed borderTank");
            tx.commit();
        }
        handCbDrive.setSecurityMode(alice, SecurityMode.PUBLIC);
        var border = level.getWorldBorder();
        double prevCenterX = border.getCenterX();
        double prevCenterZ = border.getCenterZ();
        double prevSize = border.getSize();
        try {
            border.setCenter(absBorderTank.getX() + 10_000.0, absBorderTank.getZ() + 10_000.0);
            border.setSize(16.0);
            h.assertTrue(!level.mayInteract(fakeAlice, absBorderTank) && !level.mayInteract(fakeAlice, absHDrive),
                    "WorldBorder setup failed: mayInteract should be false outside border");

            // Empty canister Shift+Right-Click on PUBLIC Tank outside WorldBorder -> 0 extraction!
            ItemStack wbEmpty = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, wbEmpty);
            fakeAlice.setShiftKeyDown(true);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wbEmpty, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absBorderTank), Direction.NORTH, absBorderTank, false));
            h.assertTrue(borderTank.storedAmount() == 10_000L && PressurizedCanisterItem.storedAmount(wbEmpty) == 0,
                    "P1-1: FakePlayer bypassed WorldBorder mayInteract on PUBLIC Tank Shift-extract!");

            // Filled canister Right-Click on PUBLIC Tank outside WorldBorder -> 0 deposit!
            ItemStack wbFilled = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
            PressurizedCanisterData.writeMatter(wbFilled, BuiltinChemistry.HYDROGEN, 1_000);
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, wbFilled);
            fakeAlice.setShiftKeyDown(false);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wbFilled, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absBorderTank), Direction.NORTH, absBorderTank, false));
            h.assertTrue(borderTank.storedAmount() == 10_000L && PressurizedCanisterItem.storedAmount(wbFilled) == 1_000,
                    "P1-1: FakePlayer bypassed WorldBorder mayInteract on PUBLIC Tank deposit!");

            // Empty canister Shift+Right-Click & Filled canister Right-Click on PUBLIC Drive outside WorldBorder -> 0 transfer!
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, wbEmpty);
            fakeAlice.setShiftKeyDown(true);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wbEmpty, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absHDrive), Direction.SOUTH, absHDrive, false));
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, wbFilled);
            fakeAlice.setShiftKeyDown(false);
            fakeAlice.gameMode.useItemOn(fakeAlice, level, wbFilled, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absHDrive), Direction.SOUTH, absHDrive, false));
            h.assertTrue(handCbDrive.matterStore().amount(BuiltinChemistry.HYDROGEN) == 4_000L
                            && PressurizedCanisterItem.storedAmount(wbEmpty) == 0
                            && PressurizedCanisterItem.storedAmount(wbFilled) == 1_000,
                    "P1-1: FakePlayer bypassed WorldBorder mayInteract on PUBLIC Drive!");

            // P1-1 (Pass 3): Bare-hand (BOTH hands empty!) + Shift outside WorldBorder MUST NOT steal Drive cell or cycle Drive/Tank ports!
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            fakeAlice.setShiftKeyDown(true);
            var drivePortBefore = handCbDrive.portMode(MachinePortMode.Side.local(Direction.SOUTH, Direction.WEST));
            var tankPortBefore = borderTank.portMode(MachinePortMode.Side.local(Direction.NORTH, Direction.WEST));
            fakeAlice.gameMode.useItemOn(fakeAlice, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absHDrive), Direction.SOUTH, absHDrive, false));
            fakeAlice.gameMode.useItemOn(fakeAlice, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absHDrive), Direction.WEST, absHDrive, false));
            fakeAlice.gameMode.useItemOn(fakeAlice, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(absBorderTank), Direction.WEST, absBorderTank, false));
            h.assertTrue(!handCbDrive.getItem(handCbDrive.cellSlotForBay(0)).isEmpty()
                            && fakeAlice.getMainHandItem().isEmpty()
                            && handCbDrive.portMode(MachinePortMode.Side.local(Direction.SOUTH, Direction.WEST)) == drivePortBefore
                            && borderTank.portMode(MachinePortMode.Side.local(Direction.NORTH, Direction.WEST)) == tankPortBefore,
                    "P1-1: Bare-hand Shift FakePlayer outside WorldBorder stole Drive cell or cycled ports!");
        } finally {
            fakeAlice.setShiftKeyDown(false);
            fakeAlice.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            fakeAlice.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
            border.setCenter(prevCenterX, prevCenterZ);
            border.setSize(prevSize);
        }

        // 5c. P0 (Pass 3): Single-transaction scaled chemical deposit & extract (unit=10 like Mekanism Lithium gas) with partial/non-divisible acceptance!
        var lithiumGas = SubstanceKey.of("rematter:lithium", Phase.GAS);
        var scaledDrivePos = new BlockPos(6, 2, 7);
        var absScaledDrive = h.absolutePos(scaledDrivePos);
        var scaledDriveState = ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH);
        level.setBlock(absScaledDrive, scaledDriveState, 3);
        var scaledDrive = (MachineBlockEntity) level.getBlockEntity(absScaledDrive);
        scaledDrive.placedBy(alice, ItemStack.EMPTY);
        scaledDrive.setItem(scaledDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        long cellCapacity = scaledDrive.matterStore().members().getFirst().capacity();
        // Seed Drive with Hydrogen leaving EXACTLY 9 u free (insufficient for 1 Lithium at unit=10!)
        h.assertTrue(scaledDrive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.HYDROGEN, cellCapacity - 9L)),
                "Seed Drive to 9 u free");
        int[] mockItemStock = {5};
        var mockItemJournal = new net.neoforged.neoforge.transfer.transaction.SnapshotJournal<Integer>() {
            @Override protected Integer createSnapshot() { return mockItemStock[0]; }
            @Override protected void revertToSnapshot(Integer snapshot) { mockItemStock[0] = snapshot; }
        };
        // 9 u free for 1 Lithium (10 u): MUST abort atomically — 0 Lithium deposited, item stays at 5 (NO 9 u + 1 Lithium dupe!)
        var abortedDep = PressurizedCanisterItem.transferScaledDeposit(
                scaledDrive, fakeAlice, lithiumGas, 10L, 5, (req, tx) -> {
                    int take = Math.min(req, mockItemStock[0]);
                    if (take > 0) { mockItemJournal.updateSnapshots(tx); mockItemStock[0] -= take; }
                    return take;
                });
        h.assertTrue(abortedDep.matterUnits() == 0
                        && scaledDrive.matterStore().amount(lithiumGas) == 0L
                        && mockItemStock[0] == 5,
                "P0: 9 u free space for 10 u Lithium did not abort atomically! dep=" + abortedDep
                        + " driveLi=" + scaledDrive.matterStore().amount(lithiumGas) + " item=" + mockItemStock[0]);

        // Free 10 more u (EXACTLY 19 u free): attempting 5 Lithium -> Drive accepts 19 u -> aborts & retries at 1 Lithium -> commits exact 10 u / 1 Lithium!
        h.assertTrue(scaledDrive.matterStore().apply(Map.of(BuiltinChemistry.HYDROGEN, 10L), Map.of()), "Free 10 u (total 19 u free)");
        var exactDep = PressurizedCanisterItem.transferScaledDeposit(
                scaledDrive, fakeAlice, lithiumGas, 10L, 5, (req, tx) -> {
                    int take = Math.min(req, mockItemStock[0]);
                    if (take > 0) { mockItemJournal.updateSnapshots(tx); mockItemStock[0] -= take; }
                    return take;
                });
        h.assertTrue(exactDep.chemicalMoved() == 1 && exactDep.matterUnits() == 10
                        && scaledDrive.matterStore().amount(lithiumGas) == 10L
                        && mockItemStock[0] == 4,
                "P0: 19 u free space retry did not commit exact 1 Lithium / 10 u! dep=" + exactDep
                        + " driveLi=" + scaledDrive.matterStore().amount(lithiumGas) + " item=" + mockItemStock[0]);

        // Extract with non-divisible Drive stock (25 u) AND partial item capacity (room for only 1 Lithium):
        // Attempt 1 (30 u -> 25 u non-divisible -> abort), Attempt 2 (20 u -> item takes 1 != 2 -> abort), Attempt 3 (10 u -> item takes 1 == 1 -> commit)!
        h.assertTrue(scaledDrive.matterStore().apply(Map.of(BuiltinChemistry.HYDROGEN, 15L), Map.of(lithiumGas, 15L)),
                "Adjust Lithium to 25 u");
        int[] mockDestStock = {0};
        int mockDestCap = 1;
        var mockDestJournal = new net.neoforged.neoforge.transfer.transaction.SnapshotJournal<Integer>() {
            @Override protected Integer createSnapshot() { return mockDestStock[0]; }
            @Override protected void revertToSnapshot(Integer snapshot) { mockDestStock[0] = snapshot; }
        };
        int extMoved = PressurizedCanisterItem.transferScaledExtract(
                scaledDrive, fakeAlice, lithiumGas, 10L, 3, (reqChem, tx) -> {
                    int put = Math.min(reqChem, mockDestCap - mockDestStock[0]);
                    if (put > 0) { mockDestJournal.updateSnapshots(tx); mockDestStock[0] += put; }
                    return put;
                });
        h.assertTrue(extMoved == 10
                        && scaledDrive.matterStore().amount(lithiumGas) == 15L
                        && mockDestStock[0] == 1,
                "P0: Scaled extract with 25 u stock & 1-chem item room lost/corrupted units! moved=" + extMoved
                        + " driveLi=" + scaledDrive.matterStore().amount(lithiumGas) + " dest=" + mockDestStock[0]);

        // P2-1 (Pass 4): Aborted transaction MUST preserve prior dirty state / revision of untouched brand-new cells (no stamped UUID or MatterCellData!)
        var freshCellBay1 = new ItemStack(ModContent.MATTER_CELL_4M.get());
        scaledDrive.setItem(scaledDrive.cellSlotForBay(1), freshCellBay1);
        int zeroExt = PressurizedCanisterItem.transferScaledExtract(
                scaledDrive, fakeAlice, lithiumGas, 10L, 2, (reqChem, tx) -> 0);
        scaledDrive.setChanged();
        ItemStack bay1AfterAbort = scaledDrive.getItem(scaledDrive.cellSlotForBay(1));
        h.assertTrue(zeroExt == 0 && scaledDrive.matterStore().amount(lithiumGas) == 15L
                        && bay1AfterAbort.get(MatterCellData.TYPE.get()) == null
                        && ItemStack.isSameItemSameComponents(bay1AfterAbort, new ItemStack(ModContent.MATTER_CELL_4M.get())),
                "P2-1: Aborted transaction stamped MatterCellData/UUID onto untouched brand-new cell in bay 1!");

        // P0 (Pass 4): Synchronous Level.destroyBlock(pos, true) during ROOT_CLOSING (onRootCommit -> setChanged()) MUST drop committed cell amounts (both Extract & Deposit)!
        var destroyPos = new BlockPos(7, 2, 7);
        var absDestroy = h.absolutePos(destroyPos);
        var destroyState = ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH);
        boolean[] destroyFired = {false};
        Transaction.Lifecycle[] lifecycleDuringDestroy = {null};
        var destroyExtDrive = new MachineBlockEntity(absDestroy, destroyState) {
            @Override public void setChanged() {
                super.setChanged();
                if (!destroyFired[0] && Transaction.getLifecycle() == Transaction.Lifecycle.ROOT_CLOSING) {
                    destroyFired[0] = true;
                    lifecycleDuringDestroy[0] = Transaction.getLifecycle();
                    level.destroyBlock(absDestroy, true);
                }
            }
        };
        level.setBlock(absDestroy, destroyState, 3);
        level.setBlockEntity(destroyExtDrive);
        destroyExtDrive.placedBy(alice, ItemStack.EMPTY);
        destroyExtDrive.setItem(destroyExtDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.assertTrue(destroyExtDrive.matterStore().apply(Map.of(), Map.of(lithiumGas, 25L)), "Seed 25 u Lithium for ROOT_CLOSING extract destroy");
        destroyExtDrive.setChanged(); // flush initial 25 u while lifecycle == NONE
        int[] extDropDest = {0};
        var extDropJournal = new SnapshotJournal<Integer>() {
            @Override protected Integer createSnapshot() { return extDropDest[0]; }
            @Override protected void revertToSnapshot(Integer s) { extDropDest[0] = s; }
        };
        int extDropMoved = PressurizedCanisterItem.transferScaledExtract(
                destroyExtDrive, fakeAlice, lithiumGas, 10L, 1, (reqChem, tx) -> {
                    extDropJournal.updateSnapshots(tx);
                    extDropDest[0] += reqChem;
                    return reqChem;
                });
        var extDrops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(absDestroy).inflate(2.0),
                e -> e.getItem().is(ModContent.MACHINES.get(MachineKind.DRIVE).get().asItem()));
        h.assertTrue(extDropMoved == 10 && destroyFired[0] && lifecycleDuringDestroy[0] == Transaction.Lifecycle.ROOT_CLOSING
                        && extDrops.size() == 1,
                "P0: ROOT_CLOSING extract destroy test did not fire or drop Drive!");
        var extDropData = extDrops.getFirst().getItem().get(DataComponents.BLOCK_ENTITY_DATA);
        extDrops.forEach(net.minecraft.world.entity.Entity::discard);
        var verifyExtDrive = new MachineBlockEntity(absDestroy, destroyState);
        h.assertTrue(extDropData != null && extDropData.loadInto(verifyExtDrive, registries)
                        && verifyExtDrive.matterStore().amount(lithiumGas) == 15L,
                "P0: Drive destroyed during ROOT_CLOSING extract dropped stale 25 u instead of committed 15 u! got="
                        + verifyExtDrive.matterStore().amount(lithiumGas));

        // Same ROOT_CLOSING Level.destroyBlock(pos, true) check for Deposit (15 u -> 25 u)!
        boolean[] depDestroyFired = {false};
        var destroyDepDrive = new MachineBlockEntity(absDestroy, destroyState) {
            @Override public void setChanged() {
                super.setChanged();
                if (!depDestroyFired[0] && Transaction.getLifecycle() == Transaction.Lifecycle.ROOT_CLOSING) {
                    depDestroyFired[0] = true;
                    level.destroyBlock(absDestroy, true);
                }
            }
        };
        level.setBlock(absDestroy, destroyState, 3);
        level.setBlockEntity(destroyDepDrive);
        destroyDepDrive.placedBy(alice, ItemStack.EMPTY);
        destroyDepDrive.setItem(destroyDepDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.assertTrue(destroyDepDrive.matterStore().apply(Map.of(), Map.of(lithiumGas, 15L)), "Seed 15 u Lithium for ROOT_CLOSING deposit destroy");
        destroyDepDrive.setChanged();
        int[] depDropSrc = {1};
        var depDropJournal = new SnapshotJournal<Integer>() {
            @Override protected Integer createSnapshot() { return depDropSrc[0]; }
            @Override protected void revertToSnapshot(Integer s) { depDropSrc[0] = s; }
        };
        var depDropRes = PressurizedCanisterItem.transferScaledDeposit(
                destroyDepDrive, fakeAlice, lithiumGas, 10L, 1, (reqChem, tx) -> {
                    int take = Math.min(reqChem, depDropSrc[0]);
                    if (take > 0) { depDropJournal.updateSnapshots(tx); depDropSrc[0] -= take; }
                    return take;
                });
        var depDrops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                new net.minecraft.world.phys.AABB(absDestroy).inflate(2.0),
                e -> e.getItem().is(ModContent.MACHINES.get(MachineKind.DRIVE).get().asItem()));
        h.assertTrue(depDropRes.matterUnits() == 10 && depDestroyFired[0] && depDrops.size() == 1,
                "P0: ROOT_CLOSING deposit destroy test did not fire or drop Drive!");
        var depDropData = depDrops.getFirst().getItem().get(DataComponents.BLOCK_ENTITY_DATA);
        depDrops.forEach(net.minecraft.world.entity.Entity::discard);
        var verifyDepDrive = new MachineBlockEntity(absDestroy, destroyState);
        h.assertTrue(depDropData != null && depDropData.loadInto(verifyDepDrive, registries)
                        && verifyDepDrive.matterStore().amount(lithiumGas) == 25L,
                "P0: Drive destroyed during ROOT_CLOSING deposit lost 10 u (dropped 15 u instead of 25 u)! got="
                        + verifyDepDrive.matterStore().amount(lithiumGas));

        // P1 (Pass 5): Monotonic read-cache revision vs revertible storageRevision across abort + retry!
        // 2-cell Drive (20 u Lithium in bay 0, brand-new empty cell in bay 1): Attempt 1 extracts 20 u, populates BOTH
        // contents() and observeAmount(li).amount() caches at 0 u inside insertItem, accepts only 1 of 2 -> aborts & retries
        // committing 10 u -> read caches MUST reflect 10 u (never stale 0 u) while bay 1 remains factory-new!
        level.setBlock(absDestroy, destroyState, 3);
        var cacheDrive = (MachineBlockEntity) level.getBlockEntity(absDestroy);
        cacheDrive.placedBy(alice, ItemStack.EMPTY);
        cacheDrive.setItem(cacheDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        cacheDrive.setItem(cacheDrive.cellSlotForBay(1), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.assertTrue(cacheDrive.matterStore().apply(Map.of(), Map.of(lithiumGas, 20L)), "Seed 20 u Lithium for retry cache test");
        cacheDrive.setChanged();
        var cacheNetInv = (dev.latrox.rematter.chemistry.MatterNetworkInventory) cacheDrive.matterStore();
        var cacheLiObs = cacheNetInv.observeAmount(lithiumGas);
        h.assertTrue(cacheNetInv.contents().getOrDefault(lithiumGas, 0L) == 20L && cacheLiObs.amount() == 20L,
                "Initial cache observations should be 20 u");
        int[] retryItemDest = {0};
        boolean[] populatedStaleCandidate = {false};
        var retryItemJournal = new SnapshotJournal<Integer>() {
            @Override protected Integer createSnapshot() { return retryItemDest[0]; }
            @Override protected void revertToSnapshot(Integer s) { retryItemDest[0] = s; }
        };
        int retryMoved = PressurizedCanisterItem.transferScaledExtract(
                cacheDrive, fakeAlice, lithiumGas, 10L, 2, (reqChem, tx) -> {
                    if (reqChem == 2) {
                        // Populate BOTH MatterNetworkInventory read caches while Attempt 1 holds 0 u!
                        long seenMap = cacheNetInv.contents().getOrDefault(lithiumGas, 0L);
                        long seenObs = cacheLiObs.amount();
                        populatedStaleCandidate[0] = (seenMap == 0L && seenObs == 0L);
                        retryItemJournal.updateSnapshots(tx);
                        retryItemDest[0] += 1;
                        return 1; // partial acceptance (1 != 2) triggers abort + retry at reqChem=1!
                    }
                    retryItemJournal.updateSnapshots(tx);
                    retryItemDest[0] += reqChem;
                    return reqChem;
                });
        cacheDrive.setChanged();
        ItemStack cacheBay1 = cacheDrive.getItem(cacheDrive.cellSlotForBay(1));
        h.assertTrue(populatedStaleCandidate[0] && retryMoved == 10 && retryItemDest[0] == 1
                        && cacheNetInv.contents().getOrDefault(lithiumGas, 0L) == 10L
                        && cacheLiObs.amount() == 10L
                        && cacheBay1.get(MatterCellData.TYPE.get()) == null
                        && ItemStack.isSameItemSameComponents(cacheBay1, new ItemStack(ModContent.MATTER_CELL_4M.get())),
                "P1: Abort+retry caused stale read cache or dirtied untouched bay 1! contents="
                        + cacheNetInv.contents().getOrDefault(lithiumGas, 0L) + " obs=" + cacheLiObs.amount());

        // Terminal (network) scaled deposit & extract: Drive.setChanged() runs AFTER commit AND wired cable pulses fire ONLY on committed root transfers (both Deposit & Extract)!
        var hTerm2Pos = new BlockPos(2, 2, 6);
        var absHTerm2 = h.absolutePos(hTerm2Pos);
        var hTerm2State = ModContent.MACHINES.get(MachineKind.TERMINAL).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH);
        level.setBlock(absHTerm2, hTerm2State, 3);
        var handTerm2 = (MachineBlockEntity) level.getBlockEntity(absHTerm2);
        handTerm2.placedBy(alice, ItemStack.EMPTY);
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(hCablePos));

        boolean[] scaledTermCbRan = {false};
        int[] itemSeenInCb = {-1};
        try (var pulseCap = MenuPacketCapture.connect(level)) {
            pulseCap.player().setPos(Vec3.atCenterOf(absHTerm));
            level.addNewPlayer(pulseCap.player());
            try {
                int basePulses = MatterCableActivity.sentMatterPulses(level);
                // Aborted scaled extract via wired Terminal MUST emit 0 cable pulses!
                int abortedNetExt = PressurizedCanisterItem.transferScaledExtract(
                        handTerm2, fakeAlice, BuiltinChemistry.HYDROGEN, 10L, 1, (reqChem, tx) -> 0);
                h.assertTrue(abortedNetExt == 0
                                && MatterCableActivity.sentMatterPulses(level) == basePulses,
                        "P2-2: Aborted network scaled extract emitted a spurious cable pulse!");

                // Committed scaled deposit via handTerm MUST commit item before Drive.setChanged() AND emit 1 cable pulse!
                driveCallback[0] = () -> {
                    scaledTermCbRan[0] = true;
                    itemSeenInCb[0] = mockItemStock[0];
                };
                var netDep = PressurizedCanisterItem.transferScaledDeposit(
                        handTerm, fakeAlice, lithiumGas, 10L, 1, (req, tx) -> {
                            int take = Math.min(req, mockItemStock[0]);
                            if (take > 0) { mockItemJournal.updateSnapshots(tx); mockItemStock[0] -= take; }
                            return take;
                        });
                int pulsesAfterDeposit = MatterCableActivity.sentMatterPulses(level) - basePulses;
                h.assertTrue(scaledTermCbRan[0] && netDep.matterUnits() == 10 && itemSeenInCb[0] == 3
                                && mockItemStock[0] == 3
                                && handCbDrive.matterStore().amount(lithiumGas) == 10L
                                && pulsesAfterDeposit == 1,
                        "P0/P2-2: Network scaled deposit failed callback order or lost cable pulse! seen=" + itemSeenInCb[0]
                                + " item=" + mockItemStock[0] + " driveLi=" + handCbDrive.matterStore().amount(lithiumGas)
                                + " pulses=" + pulsesAfterDeposit);

                // Committed scaled extract via handTerm2 MUST emit a 2nd cable pulse!
                int[] netExtDest = {0};
                var netExtJournal = new SnapshotJournal<Integer>() {
                    @Override protected Integer createSnapshot() { return netExtDest[0]; }
                    @Override protected void revertToSnapshot(Integer s) { netExtDest[0] = s; }
                };
                int netExtMoved = PressurizedCanisterItem.transferScaledExtract(
                        handTerm2, fakeAlice, lithiumGas, 10L, 1, (reqChem, tx) -> {
                            netExtJournal.updateSnapshots(tx);
                            netExtDest[0] += reqChem;
                            return reqChem;
                        });
                int pulsesAfterExtract = MatterCableActivity.sentMatterPulses(level) - basePulses;
                h.assertTrue(netExtMoved == 10 && netExtDest[0] == 1
                                && handCbDrive.matterStore().amount(lithiumGas) == 0L
                                && pulsesAfterExtract == 2,
                        "P2-2: Network scaled extract lost cable pulse! moved=" + netExtMoved
                                + " pulses=" + pulsesAfterExtract);
            } finally {
                level.removePlayerImmediately(pulseCap.player(), net.minecraft.world.entity.Entity.RemovalReason.DISCARDED);
            }
        }

        // 5d. P1-2 & P2: Oversized (> 1.5 KiB), deeply nested (depth 32), large ByteArrayTag (O(1)), & transient StreamCodec fluids across ALL 3 output paths + cache!
        borderTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        CompoundTag hugeCustom = new CompoundTag();
        hugeCustom.putString("blob", "x".repeat(16_384));
        var hugeFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Heavy Water"))
                .set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(hugeCustom))
                .build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().insert(0, hugeFluid, 2_000, tx) == 2_000, "Seed 16 KiB fluid");
            tx.commit();
        }
        // Server retains exact full fluid losslessly & cachedDisplayFluid returns exact cached reference on repeated calls!
        h.assertTrue(hugeFluid.equals(borderTank.storedFluid()) && borderTank.storedAmount() == 2_000L,
                "P1-2: Server modified storedFluid when bounding display copy!");
        var cachedFirst = borderTank.cachedDisplayFluid(registries);
        var cachedSecond = borderTank.cachedDisplayFluid(registries);
        h.assertTrue(cachedFirst == cachedSecond, "P2: cachedDisplayFluid did not cache immutable FluidResource!");
        try (var sim = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().extract(0, hugeFluid, 500, sim) == 500,
                    "P1-2: Server could not extract exact original 16 KiB fluid!");
        }
        // getUpdateTag is strictly bounded and preserves "Heavy Water" without the 16 KiB CUSTOM_DATA blob!
        CompoundTag boundedUpdate = borderTank.getUpdateTag(registries);
        var updateBytes = new java.io.ByteArrayOutputStream();
        try {
            boundedUpdate.write(new java.io.DataOutputStream(updateBytes));
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        h.assertTrue(updateBytes.size() < 1_024,
                "P1-2: getUpdateTag exceeded safe wire size! bytes=" + updateBytes.size());
        var boundedMirror = new ChemicalTankBlockEntity(absBorderTank, level.getBlockState(absBorderTank));
        boundedMirror.handleUpdateTag(TagValueInput.create(ProblemReporter.DISCARDING, registries, boundedUpdate));
        h.assertTrue("Heavy Water".equals(ChemicalTankBlockEntity.fluidDisplayName(boundedMirror.storedFluid()).getString())
                        && boundedMirror.storedFluid().get(DataComponents.CUSTOM_DATA) == null
                        && boundedMirror.storedAmount() == 2_000L,
                "P1-2: Bounded getUpdateTag lost display name or leaked oversized CUSTOM_DATA!");
        // writeMenuInit and ChemicalTankPayload.State.CODEC are both strictly bounded too!
        var menuInitBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        borderTank.writeMenuInit(menuInitBuf);
        h.assertTrue(menuInitBuf.readableBytes() < 1_024,
                "P1-2: writeMenuInit leaked oversized CUSTOM_DATA! bytes=" + menuInitBuf.readableBytes());
        var decodedInitMenu = new ChemicalTankMenu(1, alice.getInventory(), menuInitBuf);
        h.assertTrue("Heavy Water".equals(ChemicalTankBlockEntity.fluidDisplayName(decodedInitMenu.displayFluid()).getString())
                        && decodedInitMenu.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P1-2: Decoded writeMenuInit lost display name or leaked oversized CUSTOM_DATA!");
        var hugeStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(hugeStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        1, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, borderTank.storedDisplayContentId(), 2_000L, false, "", borderTank.packedPortModes(), hugeFluid));
        h.assertTrue(hugeStateBuf.readableBytes() < 1_024,
                "P1-2: ChemicalTankPayload.State.CODEC leaked oversized CUSTOM_DATA! bytes=" + hugeStateBuf.readableBytes());
        var decodedBounded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(hugeStateBuf);
        h.assertTrue("Heavy Water".equals(ChemicalTankBlockEntity.fluidDisplayName(decodedBounded.displayFluid()).getString())
                        && decodedBounded.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P1-2: Decoded State lost display name or leaked CUSTOM_DATA!");

        // Full 3-path roundtrip for deeply nested (32-level) CUSTOM_DATA + "Deep Water"!
        borderTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        CompoundTag deepRoot = new CompoundTag();
        CompoundTag cursor = deepRoot;
        for (int depth = 0; depth < 32; depth++) {
            CompoundTag next = new CompoundTag();
            cursor.put("n", next);
            cursor = next;
        }
        var deepFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Deep Water"))
                .set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(deepRoot)).build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().insert(0, deepFluid, 1_500, tx) == 1_500, "Seed depth-32 fluid");
            tx.commit();
        }
        h.assertTrue(deepFluid.equals(borderTank.storedFluid()), "Server lost original depth-32 fluid!");
        var deepMirror = new ChemicalTankBlockEntity(absBorderTank, level.getBlockState(absBorderTank));
        deepMirror.handleUpdateTag(TagValueInput.create(ProblemReporter.DISCARDING, registries, borderTank.getUpdateTag(registries)));
        h.assertTrue("Deep Water".equals(ChemicalTankBlockEntity.fluidDisplayName(deepMirror.storedFluid()).getString())
                        && deepMirror.storedFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P1-2: Depth-32 getUpdateTag roundtrip leaked deep CUSTOM_DATA!");
        var deepInitBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        borderTank.writeMenuInit(deepInitBuf);
        var deepInitMenu = new ChemicalTankMenu(2, alice.getInventory(), deepInitBuf);
        h.assertTrue("Deep Water".equals(ChemicalTankBlockEntity.fluidDisplayName(deepInitMenu.displayFluid()).getString())
                        && deepInitMenu.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P1-2: Depth-32 writeMenuInit roundtrip leaked deep CUSTOM_DATA!");
        var deepStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(deepStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        2, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, borderTank.storedDisplayContentId(), 1_500L, false, "", borderTank.packedPortModes(), deepFluid));
        var deepStateDecoded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(deepStateBuf);
        h.assertTrue("Deep Water".equals(ChemicalTankBlockEntity.fluidDisplayName(deepStateDecoded.displayFluid()).getString())
                        && deepStateDecoded.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P1-2: Depth-32 State.CODEC roundtrip leaked deep CUSTOM_DATA!");

        // Huge primitive ByteArrayTag (64 KiB) rejected in O(1) without scanning elements!
        CompoundTag arrayTag = new CompoundTag();
        arrayTag.putByteArray("bytes", new byte[65_536]);
        var arrayFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Dense Water"))
                .set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(arrayTag)).build());
        var boundedArray = ChemicalTankBlockEntity.boundedDisplayFluid(arrayFluid, registries);
        h.assertTrue("Dense Water".equals(ChemicalTankBlockEntity.fluidDisplayName(boundedArray).getString())
                        && boundedArray.get(DataComponents.CUSTOM_DATA) == null,
                "P2: 64 KiB ByteArrayTag was not bounded!");

        // P2-3 (Pass 4): 10 nested mixed ListTags (wire depth = 20 > 16 due to ListTag compound wrappers!) rejected across ALL 3 output paths!
        net.minecraft.nbt.ListTag mixedRoot = new net.minecraft.nbt.ListTag();
        net.minecraft.nbt.ListTag mixedCur = mixedRoot;
        for (int i = 0; i < 10; i++) {
            mixedCur.add(net.minecraft.nbt.IntTag.valueOf(1));
            net.minecraft.nbt.ListTag inner = new net.minecraft.nbt.ListTag();
            mixedCur.add(inner);
            mixedCur = inner;
        }
        CompoundTag mixedTag = new CompoundTag();
        mixedTag.put("m", mixedRoot);
        var mixedFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Mixed List Water"))
                .set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(mixedTag)).build());
        borderTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().insert(0, mixedFluid, 1_000, tx) == 1_000, "Seed mixed list fluid");
            tx.commit();
        }
        var mixedMirror = new ChemicalTankBlockEntity(absBorderTank, level.getBlockState(absBorderTank));
        mixedMirror.handleUpdateTag(TagValueInput.create(ProblemReporter.DISCARDING, registries, borderTank.getUpdateTag(registries)));
        h.assertTrue("Mixed List Water".equals(ChemicalTankBlockEntity.fluidDisplayName(mixedMirror.storedFluid()).getString())
                        && mixedMirror.storedFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P2-3: 10 nested mixed ListTags leaked past getUpdateTag wrapper depth check!");
        var mixedInitBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        borderTank.writeMenuInit(mixedInitBuf);
        var mixedInitMenu = new ChemicalTankMenu(4, alice.getInventory(), mixedInitBuf);
        h.assertTrue("Mixed List Water".equals(ChemicalTankBlockEntity.fluidDisplayName(mixedInitMenu.displayFluid()).getString())
                        && mixedInitMenu.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P2-3: 10 nested mixed ListTags leaked past writeMenuInit wrapper depth check!");
        var mixedStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(mixedStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        4, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, borderTank.storedDisplayContentId(), 1_000L, false, "", borderTank.packedPortModes(), mixedFluid));
        var mixedStateDecoded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(mixedStateBuf);
        h.assertTrue("Mixed List Water".equals(ChemicalTankBlockEntity.fluidDisplayName(mixedStateDecoded.displayFluid()).getString())
                        && mixedStateDecoded.displayFluid().get(DataComponents.CUSTOM_DATA) == null,
                "P2-3: 10 nested mixed ListTags leaked past State.CODEC wrapper depth check!");

        // P1-10 (Rev 5): Registered transient DataComponentType MUST be rejected before accepting any unit into a portable tank
        // (prevents silent identity drift on save/break/upgrade), while boundedDisplayFluid & State.CODEC still bound small/oversized transient fluids defensively!
        CompoundTag smallTransient = new CompoundTag();
        smallTransient.putString("k", "ok");
        var smallTransientFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Small Transient"))
                .set(TEST_TRANSIENT_COMPOUND, smallTransient)
                .build());
        borderTank.configure(alice, ChemicalTankBlockEntity.TransferMode.BUFFER, null, true);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().insert(0, smallTransientFluid, 1_000, tx) == 0,
                    "P1-10: Pressurized Tank must reject non-persistent transient fluid components before accepting any unit!");
        }
        h.assertTrue(smallTransientFluid.equals(ChemicalTankBlockEntity.boundedDisplayFluid(smallTransientFluid, registries)),
                "P2-4: Small registered transient component should still pass boundedDisplayFluid defensively!");
        var smallTransStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(smallTransStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        5, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, "", 1_000L, false, "", borderTank.packedPortModes(), smallTransientFluid));
        var smallTransStateDecoded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(smallTransStateBuf);
        h.assertTrue(smallTransient.equals(smallTransStateDecoded.displayFluid().get(TEST_TRANSIENT_COMPOUND)),
                "P2-4: Small registered transient component was stripped from State.CODEC!");

        // Registered transient 16 KiB overflow: rejected on tank insert AND bounded by boundedDisplayFluid / State.CODEC!
        var bigTransientFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Big Transient"))
                .set(TEST_TRANSIENT_COMPOUND, hugeCustom)
                .build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(borderTank.internalFluidBridge().insert(0, bigTransientFluid, 1_000, tx) == 0,
                    "P1-10: Pressurized Tank must reject oversized transient fluid before accepting any unit!");
        }
        var boundedBigTransient = ChemicalTankBlockEntity.boundedDisplayFluid(bigTransientFluid, registries);
        h.assertTrue("Big Transient".equals(ChemicalTankBlockEntity.fluidDisplayName(boundedBigTransient).getString())
                        && boundedBigTransient.get(TEST_TRANSIENT_COMPOUND) == null
                        && ChemicalTankBlockEntity.boundedDisplayFluid(bigTransientFluid, null).get(TEST_TRANSIENT_COMPOUND) == null,
                "P1-2/P2-4: 16 KiB registered transient component bypassed stream budget!");
        var bigTransStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(bigTransStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        6, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, "fluid:minecraft:water", 1_000L, false, "", borderTank.packedPortModes(), bigTransientFluid));
        h.assertTrue(bigTransStateBuf.readableBytes() < 1_024, "P2-4: 16 KiB registered transient State.CODEC overflowed!");
        var bigTransStateDecoded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(bigTransStateBuf);
        h.assertTrue("Big Transient".equals(ChemicalTankBlockEntity.fluidDisplayName(bigTransStateDecoded.displayFluid()).getString())
                        && bigTransStateDecoded.displayFluid().get(TEST_TRANSIENT_COMPOUND) == null,
                "P2-4: 16 KiB registered transient State.CODEC decode failed!");

        // Unregistered throwing StreamCodec component also falls back cleanly without corrupting packets!
        var unregisteredType = net.minecraft.core.component.DataComponentType.<CompoundTag>builder()
                .networkSynchronized(net.minecraft.network.codec.ByteBufCodecs.COMPOUND_TAG)
                .build();
        var unregFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_NAME, Component.literal("Unreg Fallback"))
                .set(unregisteredType, smallTransient)
                .build());
        var unregStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), registries, net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.encode(unregStateBuf,
                new dev.latrox.rematter.network.ChemicalTankPayload.State(
                        7, PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                        null, null, "fluid:minecraft:water", 1_000L, false, "", 0, unregFluid));
        var unregDecoded = dev.latrox.rematter.network.ChemicalTankPayload.State.CODEC.decode(unregStateBuf);
        h.assertTrue("Unreg Fallback".equals(ChemicalTankBlockEntity.fluidDisplayName(unregDecoded.displayFluid()).getString())
                        && unregDecoded.displayFluid().get(unregisteredType) == null,
                "P1-2: Unregistered throwing StreamCodec component did not fall back safely!");

        // P2 (Pass 5): Exact container depth boundary (16 accepted vs 17 rejected) for BOTH empty CompoundTag and empty ListTag leaves!
        // FluidResource root (1) -> components (2) -> minecraft:custom_data (3) + k nested containers = 3 + k total containers.
        java.util.function.BiFunction<Integer, Boolean, FluidResource> nestedLeafFluid = (innerLevels, listLeaf) -> {
            CompoundTag rootTag = new CompoundTag();
            CompoundTag cur = rootTag;
            for (int i = 1; i < innerLevels; i++) {
                CompoundTag next = new CompoundTag();
                cur.put("n", next);
                cur = next;
            }
            cur.put("leaf", listLeaf ? new net.minecraft.nbt.ListTag() : new CompoundTag());
            return FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                    .set(DataComponents.CUSTOM_NAME, Component.literal("Depth Boundary"))
                    .set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(rootTag)).build());
        };
        // 3 + 13 = 16 containers (ACCEPTED) vs 3 + 14 = 17 containers (REJECTED) for empty CompoundTag AND empty ListTag!
        var compound16 = nestedLeafFluid.apply(13, false);
        var compound17 = nestedLeafFluid.apply(14, false);
        var list16 = nestedLeafFluid.apply(13, true);
        var list17 = nestedLeafFluid.apply(14, true);
        h.assertTrue(compound16.equals(ChemicalTankBlockEntity.boundedDisplayFluid(compound16, registries)),
                "P2: Exact 16-container empty-CompoundTag fluid should be accepted!");
        h.assertTrue(ChemicalTankBlockEntity.boundedDisplayFluid(compound17, registries).get(DataComponents.CUSTOM_DATA) == null,
                "P2: 17-container empty-CompoundTag fluid exceeded limit 16 and must be rejected!");
        h.assertTrue(list16.equals(ChemicalTankBlockEntity.boundedDisplayFluid(list16, registries)),
                "P2: Exact 16-container empty-ListTag fluid should be accepted!");
        h.assertTrue(ChemicalTankBlockEntity.boundedDisplayFluid(list17, registries).get(DataComponents.CUSTOM_DATA) == null,
                "P2: 17-container empty-ListTag fluid exceeded limit 16 and must be rejected!");

        h.succeed();
    }
}
