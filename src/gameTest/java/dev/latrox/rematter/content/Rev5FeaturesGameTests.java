package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import dev.latrox.rematter.chemistry.BuiltinChemistry;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.network.ConfigurationCardPayload;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.primal.PrimalContent;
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
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * Live server GameTests for ReMatter Rev 5 & Balancing:
 * portable Pressurized Tanks + content-preserving tier upgrades, unified generator charge slots & hopper isolation,
 * Resonance Generator Efficiency Upgrade range/ore scaling, Matter Monitor Tank/Overview/Shift-cycle/multi-panel walls,
 * Configuration Card ApplyMask & Tank/Valve/Monitor support + locked-slot Menu, and Primal Cable/Pipe live throughput.
 */
@EventBusSubscriber(modid = "rematter")
public final class Rev5FeaturesGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("rev5_portable_tank_and_upgrades", Rev5FeaturesGameTests::portableTankAndUpgrades),
            Map.entry("rev5_generator_charge_slots_and_isolation", Rev5FeaturesGameTests::generatorChargeSlotsAndIsolation),
            Map.entry("rev5_resonance_efficiency_upgrade_scaling", Rev5FeaturesGameTests::resonanceEfficiencyUpgradeScaling),
            Map.entry("rev5_monitor_tank_overview_cycle_and_walls", Rev5FeaturesGameTests::monitorTankOverviewCycleAndWalls),
            Map.entry("rev5_config_card_mask_and_new_devices", Rev5FeaturesGameTests::configCardMaskAndNewDevices),
            Map.entry("rev5_primal_cables_and_pipes_throughput", Rev5FeaturesGameTests::primalCablesAndPipesThroughput));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("rev5_features_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 140, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static ChemicalTankBlockEntity placeTank(GameTestHelper h, BlockPos pos, PressurizedTankTier tier, Player owner) {
        h.setBlock(pos, ModContent.PRESSURIZED_TANKS.get(tier).get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(pos, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);
        return tank;
    }

    private static MatterMonitorBlockEntity placeMonitor(GameTestHelper h, BlockPos pos, Direction facing, Player owner) {
        h.setBlock(pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, facing));
        var monitor = h.getBlockEntity(pos, MatterMonitorBlockEntity.class);
        monitor.placedBy(owner, ItemStack.EMPTY);
        MatterMonitorWall.recomputeAround(h.getLevel(), h.absolutePos(pos), facing);
        return monitor;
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

    private static void portableTankAndUpgrades(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(2, 2, 2);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(pos)));
        var tank = placeTank(h, pos, PressurizedTankTier.BASIC, owner);

        // Fill with 12,000 mB Water, configure typed FLUID filter, DRAIN_TO_NETWORK mode, voidExcess, custom port, AND dock a bucket in Fill slot.
        var cap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(pos), Direction.EAST);
        h.assertTrue(cap != null, "Tank fluid capability missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cap.insert(FluidResource.of(Fluids.WATER), 12_000, tx) == 12_000, "Failed to insert 12,000 mB water");
            tx.commit();
        }
        var waterFilter = TankFilter.ofFluid(Identifier.fromNamespaceAndPath("minecraft", "water"));
        tank.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, waterFilter, false);
        h.assertTrue(tank.setVoidExcess(owner, true), "Failed to enable voidExcess on source tank");
        h.assertTrue(tank.setPortMode(owner, MachinePortMode.Side.LEFT, MachinePortMode.FLUID_OUTPUT), "Failed to set LEFT port mode");
        ItemStack drainCanister = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        tank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, drainCanister.copy());
        tank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));

        // 1a. Real Survival break: portable tank + BOTH dock items (bucket + canister) drop cleanly with exact conservation & zero "slots" in portable tag!
        var dropBox = new net.minecraft.world.phys.AABB(h.absolutePos(pos)).inflate(3.0);
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, dropBox).forEach(net.minecraft.world.entity.Entity::discard);
        var survBreaker = MenuPacketCapture.connect(level);
        ItemStack tankDrop;
        try {
            var sp = survBreaker.player();
            sp.setGameMode(GameType.SURVIVAL);
            sp.setPos(Vec3.atCenterOf(h.absolutePos(pos)));
            sp.getInventory().setItem(0, new ItemStack(Items.NETHERITE_PICKAXE));
            sp.getInventory().setSelectedSlot(0);
            // Set tank owner to sp so survival break is authorized
            var tankRef = h.getBlockEntity(pos, ChemicalTankBlockEntity.class);
            var lootBefore = tankRef.getBlockState().getDrops(new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(pos)))
                    .withParameter(LootContextParams.TOOL, new ItemStack(Items.NETHERITE_PICKAXE))
                    .withOptionalParameter(LootContextParams.BLOCK_ENTITY, tankRef));
            h.assertTrue(lootBefore.stream().anyMatch(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())),
                    "Loot table did not produce portable tank");
            h.assertTrue(sp.gameMode.destroyBlock(h.absolutePos(pos)), "Real Survival break of Pressurized Tank failed");
        } finally {
            survBreaker.close();
        }
        var survivalItems = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, dropBox).stream()
                .map(net.minecraft.world.entity.item.ItemEntity::getItem).toList();
        tankDrop = survivalItems.stream()
                .filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem()))
                .findFirst().orElse(ItemStack.EMPTY).copy();
        long bucketsDropped = survivalItems.stream().filter(s -> s.is(Items.BUCKET)).mapToLong(ItemStack::getCount).sum();
        long canistersDropped = survivalItems.stream().filter(s -> s.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get())).mapToLong(ItemStack::getCount).sum();
        long tanksDropped = survivalItems.stream().filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())).mapToLong(ItemStack::getCount).sum();
        h.assertTrue(tanksDropped == 1 && bucketsDropped == 1 && canistersDropped == 1,
                "Survival break drop accounting mismatch: tanks=" + tanksDropped + " buckets=" + bucketsDropped + " canisters=" + canistersDropped);
        h.assertTrue(tankDrop.has(DataComponents.BLOCK_ENTITY_DATA), "Portable tank drop missing BLOCK_ENTITY_DATA");
        CompoundTag droppedTag = tankDrop.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId();
        h.assertTrue(!droppedTag.contains("slots") && !droppedTag.contains("items"),
                "Portable tank drop must not embed GUI dock 'slots' (would dupe with dropped contents)");
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, dropBox).forEach(net.minecraft.world.entity.Entity::discard);

        // 1b. Real Creative break & Wrench dismantle with BOTH slots populated: verify exact inventory + world drop conservation!
        var creativePos = new BlockPos(2, 2, 4);
        var cTank = placeTank(h, creativePos, PressurizedTankTier.BASIC, owner);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 5_000, tx) == 5_000, "Seed creative tank");
            tx.commit();
        }
        cTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, drainCanister.copy());
        cTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        var cBox = new net.minecraft.world.phys.AABB(h.absolutePos(creativePos)).inflate(3.0);
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, cBox).forEach(net.minecraft.world.entity.Entity::discard);
        var creativeBreaker = MenuPacketCapture.connect(level);
        try {
            var sp = creativeBreaker.player();
            sp.setGameMode(GameType.CREATIVE);
            sp.setPos(Vec3.atCenterOf(h.absolutePos(creativePos)));
            h.assertTrue(sp.gameMode.destroyBlock(h.absolutePos(creativePos)), "Real Creative break failed");
        } finally {
            creativeBreaker.close();
        }
        var cDrops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, cBox).stream()
                .map(net.minecraft.world.entity.item.ItemEntity::getItem).toList();
        h.assertTrue(cDrops.stream().filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())).count() == 1
                        && cDrops.stream().filter(s -> s.is(Items.BUCKET)).count() == 1
                        && cDrops.stream().filter(s -> s.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get())).count() == 1,
                "Creative break drop accounting mismatch: " + cDrops);
        var cTankDrop = cDrops.stream().filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())).findFirst().orElseThrow();
        h.assertTrue(!cTankDrop.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId().contains("slots"),
                "Creative portable tank drop leaked 'slots'");
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, cBox).forEach(net.minecraft.world.entity.Entity::discard);

        var wrenchPos = new BlockPos(4, 2, 4);
        var wTank = placeTank(h, wrenchPos, PressurizedTankTier.BASIC, owner);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(wTank.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 7_000, tx) == 7_000, "Seed wrench tank");
            tx.commit();
        }
        wTank.setItem(ChemicalTankBlockEntity.SLOT_DRAIN, drainCanister.copy());
        wTank.setItem(ChemicalTankBlockEntity.SLOT_FILL, new ItemStack(Items.BUCKET));
        var wBox = new net.minecraft.world.phys.AABB(h.absolutePos(wrenchPos)).inflate(3.0);
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, wBox).forEach(net.minecraft.world.entity.Entity::discard);
        owner.getInventory().clearContent();
        ItemStack wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
        MatterWrenchItem.cycleMode(wrench, owner, level);
        MatterWrenchItem.cycleMode(wrench, owner, level);
        h.assertTrue(WrenchInteractions.interact(owner, level, h.absolutePos(wrenchPos), wrench,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(wrenchPos)), Direction.UP, h.absolutePos(wrenchPos), false)).consumesAction(),
                "Wrench dismantle of filled Pressurized Tank failed");
        var wWorldDrops = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, wBox).stream()
                .map(net.minecraft.world.entity.item.ItemEntity::getItem).toList();
        int wInvTanks = 0, wInvBuckets = 0, wInvCanisters = 0;
        ItemStack wPortableTank = ItemStack.EMPTY;
        for (int i = 0; i < owner.getInventory().getContainerSize(); i++) {
            ItemStack st = owner.getInventory().getItem(i);
            if (st.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())) { wInvTanks += st.getCount(); wPortableTank = st; }
            if (st.is(Items.BUCKET)) wInvBuckets += st.getCount();
            if (st.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get())) wInvCanisters += st.getCount();
        }
        long wTotalTanks = wInvTanks + wWorldDrops.stream().filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())).mapToLong(ItemStack::getCount).sum();
        long wTotalBuckets = wInvBuckets + wWorldDrops.stream().filter(s -> s.is(Items.BUCKET)).mapToLong(ItemStack::getCount).sum();
        long wTotalCanisters = wInvCanisters + wWorldDrops.stream().filter(s -> s.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get())).mapToLong(ItemStack::getCount).sum();
        h.assertTrue(wTotalTanks == 1 && wTotalBuckets == 1 && wTotalCanisters == 1,
                "Wrench dismantle accounting mismatch: tanks=" + wTotalTanks + " buckets=" + wTotalBuckets + " canisters=" + wTotalCanisters);
        h.assertTrue(!wPortableTank.isEmpty() && !wPortableTank.get(DataComponents.BLOCK_ENTITY_DATA).copyTagWithoutId().contains("slots"),
                "Wrench portable tank leaked 'slots'");
        level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, wBox).forEach(net.minecraft.world.entity.Entity::discard);

        // 2. Re-place portable drop via vanilla BlockItem.updateCustomBlockEntityTag + placedBy and verify exact state restoration.
        var pos2 = new BlockPos(4, 2, 2);
        h.setBlock(pos2, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        BlockItem.updateCustomBlockEntityTag(level, owner, h.absolutePos(pos2), tankDrop);
        var restored = h.getBlockEntity(pos2, ChemicalTankBlockEntity.class);
        restored.placedBy(owner, tankDrop);
        h.assertTrue(restored.storedFluid().equals(FluidResource.of(Fluids.WATER)) && restored.storedAmount() == 12_000L,
                "Restored portable tank lost fluid: " + restored.storedAmount());
        h.assertTrue(waterFilter.equals(restored.filter()), "Restored portable tank lost typed filter");
        h.assertTrue(restored.transferMode() == ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, "Restored portable tank lost TransferMode");
        h.assertTrue(restored.voidExcess(), "Restored portable tank lost voidExcess");
        h.assertTrue(restored.portMode(MachinePortMode.Side.LEFT) == MachinePortMode.FLUID_OUTPUT, "Restored portable tank lost port mode");
        h.assertTrue(restored.getItem(ChemicalTankBlockEntity.SLOT_FILL).isEmpty(), "Restored portable tank unexpectedly contained GUI slot item");

        // 3. Content-preserving Tank upgrade recipe (Basic -> Reinforced) via real RecipeManager.
        var grid = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.LUMIVEX_INGOT.get()), new ItemStack(ModContent.PRESSURE_SEAL.get()), new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                new ItemStack(Items.GLASS), tankDrop.copy(), new ItemStack(Items.GLASS),
                new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.OPTICAL_CIRCUIT.get())));
        var tankUpgradeMatch = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(tankUpgradeMatch.isPresent(), "Reinforced Pressurized Tank upgrade recipe did not match portable Basic Tank");
        ItemStack upgradedTank = tankUpgradeMatch.get().value().assemble(grid);
        h.assertTrue(upgradedTank.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.REINFORCED).get().asItem()),
                "Upgrade recipe did not produce Reinforced Pressurized Tank");
        h.assertTrue(upgradedTank.has(DataComponents.BLOCK_ENTITY_DATA), "Upgraded tank lost BLOCK_ENTITY_DATA");
        var pos3 = new BlockPos(6, 2, 2);
        h.setBlock(pos3, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.REINFORCED).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        BlockItem.updateCustomBlockEntityTag(level, owner, h.absolutePos(pos3), upgradedTank);
        var reinforced = h.getBlockEntity(pos3, ChemicalTankBlockEntity.class);
        reinforced.placedBy(owner, upgradedTank);
        h.assertTrue(reinforced.capacity() == PressurizedTankTier.REINFORCED.capacity(), "Reinforced capacity mismatch");
        h.assertTrue(reinforced.storedAmount() == 12_000L && reinforced.storedFluid().equals(FluidResource.of(Fluids.WATER)),
                "Upgraded Reinforced Tank did not preserve 12,000 mB water");
        h.assertTrue(waterFilter.equals(reinforced.filter()), "Upgraded Reinforced Tank lost typed filter");

        // 4. Reject locked/future-schema tank in upgrade recipe so protected data can never be wiped.
        ItemStack lockedTank = new ItemStack(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get());
        CompoundTag futureTag = new CompoundTag();
        futureTag.putInt("schema", 99);
        lockedTank.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.CHEMICAL_TANK_ENTITY.get(), futureTag));
        var lockedGrid = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.LUMIVEX_INGOT.get()), new ItemStack(ModContent.PRESSURE_SEAL.get()), new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                new ItemStack(Items.GLASS), lockedTank, new ItemStack(Items.GLASS),
                new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.OPTICAL_CIRCUIT.get())));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, lockedGrid, level).isEmpty(),
                "Upgrade recipe must reject future-schema locked tank");

        // 5. Content-preserving Canister upgrade (Basic -> Reinforced) preserves fluid.
        ItemStack waterCanister = new ItemStack(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.BASIC).get());
        var waterId = Identifier.fromNamespaceAndPath("minecraft", "water");
        PressurizedCanisterData.writeFluid(waterCanister, waterId, 4_000);
        var canisterGrid = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.PRESSURE_SEAL.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.LUMIVEX_INGOT.get()), waterCanister, new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.OPTICAL_CIRCUIT.get())));
        var canisterMatch = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, canisterGrid, level);
        h.assertTrue(canisterMatch.isPresent(), "Reinforced Pressurized Canister upgrade recipe did not match filled Basic Canister");
        ItemStack upgradedCanister = canisterMatch.get().value().assemble(canisterGrid);
        h.assertTrue(upgradedCanister.is(ModContent.PRESSURIZED_CANISTERS.get(PressurizedCanisterTier.REINFORCED).get()),
                "Canister upgrade did not produce Reinforced Canister");
        var upgradedState = PressurizedCanisterData.read(upgradedCanister);
        h.assertTrue(upgradedState instanceof PressurizedCanisterData.State.Fluid f
                        && f.amount() == 4_000 && waterId.equals(f.fluidId()),
                "Upgraded Canister lost stored 4,000 mB water: " + upgradedState);
        h.succeed();
    }

    private static void generatorChargeSlotsAndIsolation(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Cover ALL 6 standalone charge-slot generators + formed Energy Matrix + formed Energy Reactor (all 8 total!)
        List<MachineKind> testedKinds = List.of(
                MachineKind.CRYSTAL_GENERATOR,
                MachineKind.INDUSTRIAL_CRYSTAL_GENERATOR,
                MachineKind.THERMAL_GRADIENT_GENERATOR,
                MachineKind.PHOTOVOLTAIC_GENERATOR,
                MachineKind.WIND_GENERATOR,
                MachineKind.RESONANCE_GENERATOR);
        var positions = new java.util.ArrayList<BlockPos>();
        int idx = 0;
        for (var kind : testedKinds) {
            var pos = new BlockPos(1 + (idx % 3) * 3, 2, 2 + (idx / 3) * 4);
            idx++;
            positions.add(pos);
            h.setBlock(pos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
            var gen = h.getBlockEntity(pos, MachineBlockEntity.class);
            gen.placedBy(owner, ItemStack.EMPTY);
            gen.energy().set(50_000);
            ItemStack emptyBattery = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
            gen.setItem(1, emptyBattery);

            // External item handlers on ALL 6 faces must NEVER extract from OR insert into Slot 1!
            for (Direction face : Direction.values()) {
                var itemCap = level.getCapability(Capabilities.Item.BLOCK, h.absolutePos(pos), face);
                if (itemCap == null) continue;
                try (var tx = Transaction.openRoot()) {
                    h.assertTrue(itemCap.extract(ItemResource.of(emptyBattery), 1, tx) == 0,
                            kind.id() + " exposed Slot 1 battery for extraction on face " + face);
                    h.assertTrue(itemCap.insert(ItemResource.of(emptyBattery), 1, tx) == 0,
                            kind.id() + " allowed external insertion of battery into Slot 1 on face " + face);
                }
            }
        }

        // Real Vanilla Hopper below Crystal Generator (pos 0) must NOT pull Slot 1 battery!
        BlockPos crystalPos = positions.get(0);
        BlockPos hopperBelow = crystalPos.below();
        h.setBlock(hopperBelow, Blocks.HOPPER.defaultBlockState());

        // 7th charge-slot device: real formed 4x3x3 Energy Matrix (strictly inside 10x10x10 pad: x=6..9, y=6..8, z=6..8)
        BlockPos matrixCtrl = new BlockPos(7, 7, 6);
        var casing = ModContent.ENERGY_MATRIX_CASING.get();
        var glass = ModContent.ENERGY_MATRIX_GLASS.get();
        var port = ModContent.ENERGY_MATRIX_PORT.get();
        for (int mx = 6; mx <= 9; mx++) {
            for (int my = 6; my <= 8; my++) {
                for (int mz = 6; mz <= 8; mz++) {
                    BlockPos p = new BlockPos(mx, my, mz);
                    if (p.equals(matrixCtrl)) continue;
                    if (mx >= 7 && mx <= 8 && my == 7 && mz == 7) continue;
                    boolean sideWall = my == 7 && ((mx == 6 || mx == 9) && mz == 7 || (mz == 6 || mz == 8) && mx >= 7 && mx <= 8);
                    if (my == 7 && (mx == 6 || mx == 9) && mz == 7) {
                        h.setBlock(p, port.defaultBlockState().setValue(MachinePortBlock.FACING, mx == 6 ? Direction.WEST : Direction.EAST));
                    } else if (sideWall) {
                        h.setBlock(p, glass);
                    } else {
                        h.setBlock(p, casing);
                    }
                }
            }
        }
        h.setBlock(new BlockPos(7, 7, 7), ModContent.ENERGY_MATRIX_CELLS.get(dev.latrox.rematter.energy.EnergyMatrixCellTier.BASIC).get());
        h.setBlock(new BlockPos(8, 7, 7), ModContent.ENERGY_MATRIX_PROVIDERS.get(dev.latrox.rematter.energy.EnergyMatrixProviderTier.BASIC).get());
        h.setBlock(matrixCtrl, ModContent.MACHINES.get(MachineKind.ENERGY_MATRIX).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var matrix = h.getBlockEntity(matrixCtrl, MachineBlockEntity.class);
        matrix.placedBy(owner, ItemStack.EMPTY);
        matrix.serverTick();
        h.assertTrue(IndustrialStructure.inspect(matrix).formed(), "Energy Matrix failed to form for Slot 1 test");
        BlockPos matrixPortPos = new BlockPos(6, 7, 7);
        var matrixPortBe = h.getBlockEntity(matrixPortPos, MachinePortBlockEntity.class);
        matrixPortBe.refreshNow();
        var matrixEnergyCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(matrixPortPos), Direction.WEST);
        h.assertTrue(matrixEnergyCap != null, "Energy Matrix port FE capability missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(matrixEnergyCap.insert(50_000, tx) == 50_000, "Failed to insert 50,000 FE into Energy Matrix");
            tx.commit();
        }
        ItemStack matrixBat = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        matrix.setItem(1, matrixBat);
        var portItemCap = level.getCapability(Capabilities.Item.BLOCK, h.absolutePos(matrixPortPos), Direction.WEST);
        if (portItemCap != null) {
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(portItemCap.extract(ItemResource.of(matrixBat), 1, tx) == 0
                                && portItemCap.insert(ItemResource.of(matrixBat), 1, tx) == 0,
                        "Energy Matrix MachinePort exposed Slot 1!");
            }
        }

        // 8th charge-slot device: real formed 5x5x5 Energy Reactor (strictly inside 10x10x10 pad: x=1..5, y=5..9, z=1..5)
        BlockPos rOrigin = new BlockPos(1, 5, 1);
        for (int dx = 0; dx < 5; dx++) {
            for (int dy = 0; dy < 5; dy++) {
                for (int dz = 0; dz < 5; dz++) {
                    boolean shell = dx == 0 || dx == 4 || dy == 0 || dy == 4 || dz == 0 || dz == 4;
                    if (!shell) continue;
                    boolean edge = (dy == 0 || dy == 4) || ((dx == 0 || dx == 4) && (dz == 0 || dz == 4));
                    h.setBlock(rOrigin.offset(dx, dy, dz), edge ? ModContent.ENERGY_REACTOR_CASING.get() : ModContent.ENERGY_REACTOR_GLASS.get());
                }
            }
        }
        BlockPos reactorCtrlPos = rOrigin.offset(2, 1, 0);
        h.setBlock(reactorCtrlPos, ModContent.MACHINES.get(MachineKind.ENERGY_REACTOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var reactor = h.getBlockEntity(reactorCtrlPos, MachineBlockEntity.class);
        reactor.placedBy(owner, ItemStack.EMPTY);
        h.setBlock(rOrigin.offset(1, 1, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_FUEL_CORE).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, false));
        h.setBlock(rOrigin.offset(1, 3, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_INDUCTION_COIL).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, true));
        BlockPos rPortPos = rOrigin.offset(0, 1, 2);
        BlockPos rPort2Pos = rOrigin.offset(4, 1, 2);
        h.setBlock(rPortPos, ModContent.ENERGY_REACTOR_PORT.get());
        h.setBlock(rPort2Pos, ModContent.ENERGY_REACTOR_PORT.get());
        h.getBlockEntity(rPortPos, MachinePortBlockEntity.class).refreshNow();
        h.getBlockEntity(rPort2Pos, MachinePortBlockEntity.class).refreshNow();
        reactor.serverTick();
        h.assertTrue(IndustrialStructure.inspect(reactor).formed(),
                "Energy Reactor failed to form: " + IndustrialStructure.inspect(reactor).diagnostic());
        reactor.setItem(0, new ItemStack(ModContent.MATRIX_CRYSTAL.get()));
        ItemStack reactorBat = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        reactor.setItem(1, reactorBat);
        if (!reactor.running()) reactor.toggleRunning();
        var rPortItemCap = level.getCapability(Capabilities.Item.BLOCK, h.absolutePos(rPortPos), Direction.WEST);
        if (rPortItemCap != null) {
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(rPortItemCap.extract(ItemResource.of(reactorBat), 1, tx) == 0,
                        "Energy Reactor MachinePort exposed Slot 1 for extraction!");
            }
        }

        h.runAfterDelay(12, () -> {
            // Hopper below Crystal Generator must still be empty!
            var hopper = h.getBlockEntity(hopperBelow, net.minecraft.world.level.block.entity.HopperBlockEntity.class);
            h.assertTrue(hopper.isEmpty(), "Vanilla Hopper pulled Slot 1 battery out of Crystal Generator!");

            for (int i = 0; i < testedKinds.size(); i++) {
                var kind = testedKinds.get(i);
                var gen = h.getBlockEntity(positions.get(i), MachineBlockEntity.class);
                ItemStack battery = gen.getItem(1);
                long charged = PortableEnergyCellItem.energy(battery);
                h.assertTrue(charged > 0L, kind.id() + " did not charge Portable Energy Cell in Slot 1 (FE=" + charged + ")");
                // For idle Crystal Generator (no fuel) and Thermal Gradient Generator (no lava/ice), FE must be strictly conserved!
                if (kind == MachineKind.CRYSTAL_GENERATOR || kind == MachineKind.THERMAL_GRADIENT_GENERATOR) {
                    h.assertTrue(gen.energy().getAmountAsInt() + charged == 50_000L,
                            kind.id() + " violated FE conservation while charging Slot 1: stored=" + gen.energy().getAmountAsInt() + " bat=" + charged);
                }
            }
            long matrixCharged = PortableEnergyCellItem.energy(matrix.getItem(1));
            h.assertTrue(matrixCharged > 0L && matrix.extensions().matrixEnergy() + matrixCharged == 50_000L,
                    "Energy Matrix Slot 1 charging/conservation failed: stored=" + matrix.extensions().matrixEnergy() + " bat=" + matrixCharged);
            long reactorCharged = PortableEnergyCellItem.energy(reactor.getItem(1));
            h.assertTrue(reactorCharged > 0L,
                    "Energy Reactor Slot 1 did not charge Portable Energy Cell (FE=" + reactorCharged + ")");
            h.succeed();
        });
    }

    private static void resonanceEfficiencyUpgradeScaling(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(8, 3, 8);
        // 6 ores at distance <= 5 (0 upgrades caps at 5 = 640 FE/t, 1 upgrade counts 6 = 768 FE/t)
        h.setBlock(pos.offset(2, 0, 0), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(-3, 0, 0), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, 2), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, 4), PrimalContent.NETHER_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, -5), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(5, 0, 0), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());
        // Distance 6 (2 ores -> unlocked at 2 & 3 Efficiency Upgrades: 7 = 896, 8 = 1,024)
        h.setBlock(pos.offset(-6, 0, 0), PrimalContent.NETHER_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.offset(0, 0, 6), PrimalContent.NETHER_PRIMAL_ORE.get().defaultBlockState());
        // Distance 7 (1 ore -> unlocked at 4 Efficiency Upgrades: 9 = 1,152)
        h.setBlock(pos.offset(7, 0, 0), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());
        // Distance 8 (always outside max range 7)
        h.setBlock(pos.offset(-8, 0, 0), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());

        h.setBlock(pos, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState()
                .setValue(MachineBlock.FACING, Direction.NORTH));
        var gen = h.getBlockEntity(pos, MachineBlockEntity.class);
        gen.placedBy(owner, ItemStack.EMPTY);

        // Verify ALL 5 upgrade counts (0, 1, 2, 3, 4): rates 640/768/896/1024/1152 and buffers 1x/2x/4x/8x/16x!
        int[] expectedOreRates = {640, 768, 896, 1_024, 1_152};
        long[] expectedBuffers = {
                MatterLimits.PASSIVE_TIER2_ENERGY,
                MatterLimits.PASSIVE_TIER2_ENERGY * 2L,
                MatterLimits.PASSIVE_TIER2_ENERGY * 4L,
                MatterLimits.PASSIVE_TIER2_ENERGY * 8L,
                MatterLimits.PASSIVE_TIER2_ENERGY * 16L
        };
        for (int upg = 0; upg <= 4; upg++) {
            gen.setItem(MachineCellAccess.EFFICIENCY_SLOT,
                    upg == 0 ? ItemStack.EMPTY : new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), upg));
            var eval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.RESONANCE_GENERATOR, upg);
            h.assertTrue(eval.rate() == expectedOreRates[upg],
                    "Expected " + expectedOreRates[upg] + " FE/t at " + upg + " upgrades, got " + eval.rate());
            h.assertTrue(gen.energyCapacity() == expectedBuffers[upg],
                    upg + "-upgrade Resonance buffer mismatch: " + gen.energyCapacity());
        }
        // Verify End Void scaling (512 / 576 / 640 / 704 / 768 FE/t) in real Level.END with a live Resonance Generator over open void!
        ServerLevel endLevel = h.getLevel().getServer().getLevel(net.minecraft.world.level.Level.END);
        if (endLevel != null) {
            BlockPos endPos = new BlockPos(250, 100, 250);
            endLevel.setBlock(endPos, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState()
                    .setValue(MachineBlock.FACING, Direction.NORTH), Block.UPDATE_ALL);
            try {
                int[] expectedVoidRates = {512, 576, 640, 704, 768};
                for (int upg = 0; upg <= 4; upg++) {
                    var endEval = PassiveGenerators.evaluate(endLevel, endPos, Direction.NORTH, MachineKind.RESONANCE_GENERATOR, upg);
                    h.assertTrue(endEval.rate() == expectedVoidRates[upg],
                            "End Void Resonance expected " + expectedVoidRates[upg] + " FE/t at " + upg + " upgrades, got " + endEval.rate()
                                    + " (status=" + endEval.status() + ")");
                }
            } finally {
                endLevel.setBlock(endPos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                endLevel.setBlock(endPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
        h.succeed();
    }

    private static void monitorTankOverviewCycleAndWalls(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var stranger = h.makeMockPlayer(GameType.SURVIVAL);

        // Build a 2x2 wall facing NORTH: bottom-left (2,2,2), bottom-right (3,2,2), top-left (2,3,2), top-right (3,3,2)
        // Plus a neighbor at (4,2,2) owned by stranger -> must NOT merge!
        var bl = new BlockPos(2, 2, 2);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(bl)));
        stranger.setPos(Vec3.atCenterOf(h.absolutePos(bl)));
        var br = new BlockPos(3, 2, 2);
        var tl = new BlockPos(2, 3, 2);
        var tr = new BlockPos(3, 3, 2);
        var alienPos = new BlockPos(4, 2, 2);

        // Place a Drive + Public Tank behind the wall (facing NORTH -> back is SOUTH = z+1)
        var drivePos = new BlockPos(2, 2, 3);
        h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var drive = h.getBlockEntity(drivePos, MachineBlockEntity.class);
        drive.placedBy(owner, ItemStack.EMPTY);
        drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        ItemStack primalCell = new ItemStack(PrimalContent.PRIMAL_CELL_16K.get());
        try (var tx = Transaction.openRoot()) {
            PrimalCells.load(new PrimalCells.Journal(() -> primalCell), new ItemStack(PrimalContent.PRIMAL_SHARD.get(), 4), 4, tx);
            tx.commit();
        }
        drive.setItem(drive.cellSlotForBay(1), primalCell);
        drive.matterStore().apply(Map.of(), Map.of(BuiltinChemistry.SILICA, 5_000L));

        var tankPos = new BlockPos(3, 2, 3);
        placeTank(h, tankPos, PressurizedTankTier.BASIC, owner);
        var tankCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankPos), Direction.EAST);
        h.assertTrue(tankCap != null, "Rear tank EAST fluid capability missing");
        try (var tx = Transaction.openRoot()) {
            tankCap.insert(FluidResource.of(Fluids.WATER), 8_000, tx);
            tx.commit();
        }

        // Place 2x2 monitors owned by owner + 1 alien monitor owned by stranger
        var mBL = placeMonitor(h, bl, Direction.NORTH, owner);
        var mBR = placeMonitor(h, br, Direction.NORTH, owner);
        var mTL = placeMonitor(h, tl, Direction.NORTH, owner);
        var mTR = placeMonitor(h, tr, Direction.NORTH, owner);
        var mAlien = placeMonitor(h, alienPos, Direction.NORTH, stranger);

        var master = mBL.wallMaster();
        h.assertTrue(master.wallWidth() == 2 && master.wallHeight() == 2,
                "Expected 2x2 monitor wall, got " + master.wallWidth() + "x" + master.wallHeight());
        h.assertTrue(mTR.wallMaster() == master && mTL.wallMaster() == master && mBR.wallMaster() == master,
                "All 4 owner tiles must point to the same wall master");
        h.assertTrue(mAlien.wallMaster() == mAlien && mAlien.wallWidth() == 1 && mAlien.wallHeight() == 1,
                "Stranger-owned monitor must NEVER merge into owner's wall");

        // Traffic-light alert evaluation boundaries
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.OFF, 25, 10, 5) == MatterMonitorBlockEntity.AlertLevel.NONE, "OFF threshold mismatch");
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10, 50) == MatterMonitorBlockEntity.AlertLevel.GOOD, "LOW_ALERT GOOD mismatch");
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10, 20) == MatterMonitorBlockEntity.AlertLevel.WARN, "LOW_ALERT WARN mismatch");
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10, 10) == MatterMonitorBlockEntity.AlertLevel.CRIT, "LOW_ALERT CRIT mismatch");
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 75, 90, 80) == MatterMonitorBlockEntity.AlertLevel.WARN, "HIGH_ALERT WARN mismatch");
        h.assertTrue(MatterMonitorBlockEntity.evaluateAlert(MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 75, 90, 95) == MatterMonitorBlockEntity.AlertLevel.CRIT, "HIGH_ALERT CRIT mismatch");

        // Configure TANK_LEVEL mode on master + create separate probe behind stranger's PRIVATE tank
        master.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10);
        var privateMonitorPos = new BlockPos(6, 2, 2);
        var privateTankPos = new BlockPos(6, 2, 3);
        var privateTank = placeTank(h, privateTankPos, PressurizedTankTier.BASIC, stranger);
        var pTankCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(privateTankPos), Direction.EAST);
        h.assertTrue(pTankCap != null, "Private probe tank capability missing before locking PRIVATE");
        try (var tx = Transaction.openRoot()) {
            pTankCap.insert(FluidResource.of(Fluids.LAVA), 9_000, tx);
            tx.commit();
        }
        privateTank.setSecurityMode(stranger, SecurityMode.PRIVATE);
        var privateProbe = placeMonitor(h, privateMonitorPos, Direction.NORTH, owner);
        privateProbe.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);

        // Test Sneak+Right-Click cycling in-world on wall using real ServerPlayers: stranger denied (mode unchanged), owner cycles TANK_LEVEL -> OVERVIEW!
        var serverOwner = FakePlayerFactory.get(level, new GameProfile(owner.getUUID(), "MonitorOwner"));
        var serverStranger = FakePlayerFactory.get(level, new GameProfile(stranger.getUUID(), "MonitorStranger"));
        serverOwner.setPos(Vec3.atCenterOf(h.absolutePos(tr)));
        serverStranger.setPos(Vec3.atCenterOf(h.absolutePos(tr)));
        serverOwner.setShiftKeyDown(true);
        serverStranger.setShiftKeyDown(true);
        var hitWall = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(tr)), Direction.NORTH, h.absolutePos(tr), false);
        master.setSecurityMode(owner, SecurityMode.PRIVATE);
        h.getBlockState(tr).useWithoutItem(level, serverStranger, hitWall);
        h.assertTrue(master.displayMode() == MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, "Stranger must not cycle PRIVATE monitor wall");

        var cycled = h.getBlockState(tr).useWithoutItem(level, serverOwner, hitWall);
        h.assertTrue(cycled.consumesAction(), "Owner Sneak+Right-Click should cycle monitor mode");
        h.assertTrue(master.displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW,
                "Expected mode to cycle from TANK_LEVEL to OVERVIEW, got " + master.displayMode());
        serverOwner.setShiftKeyDown(false);
        serverStranger.setShiftKeyDown(false);
        // Verify PRIVATE monitor redacts client wire update tag, then restore PUBLIC for live wall OVERVIEW verification
        master.refreshTelemetryNow();
        CompoundTag redactedTag = master.getUpdateTag(level.registryAccess());
        h.assertTrue(redactedTag.getBooleanOr("locked", false) && !redactedTag.contains("ov"),
                "PRIVATE monitor must redact wire update tag overview");
        master.setSecurityMode(owner, SecurityMode.PUBLIC);
        master.refreshTelemetryNow();

        h.runAfterDelay(25, () -> {
            // Verify OVERVIEW read Drive matter + Primal reserve, and privateProbe did NOT leak stranger's PRIVATE tank!
            h.assertTrue(master.overview().storageUsed() == 5_000L, "Overview did not read 5,000 u Drive matter: " + master.overview().storageUsed());
            h.assertTrue(master.overview().primalStored() > 0L, "Overview did not read Primal reserve: " + master.overview().primalStored());
            h.assertTrue(privateProbe.primaryValue() == 0L, "Monitor leaked stranger's PRIVATE tank contents: " + privateProbe.primaryValue());

            // Now break top-right corner of the 2x2 wall -> remaining 3 tiles must split cleanly into 2x1 + 1x1!
            level.setBlock(h.absolutePos(tr), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            MatterMonitorWall.recomputeAround(level, h.absolutePos(tr), Direction.NORTH);
            int totalArea = mBL.wallMaster().wallWidth() * mBL.wallMaster().wallHeight()
                    + (mTL.wallMaster() == mBL.wallMaster() ? 0 : mTL.wallMaster().wallWidth() * mTL.wallMaster().wallHeight())
                    + (mBR.wallMaster() == mBL.wallMaster() || mBR.wallMaster() == mTL.wallMaster()
                            ? 0 : mBR.wallMaster().wallWidth() * mBR.wallMaster().wallHeight());
            h.assertTrue(totalArea == 3, "Remaining 3 tiles after corner break must partition with total area 3, got " + totalArea);
            h.assertTrue(mBL.wallMaster().displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW,
                    "Master config must be preserved after wall split");
            h.succeed();
        });
    }

    private static void configCardMaskAndNewDevices(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var trusted = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Copy Pressurized Tank setup, disable MASK_FILTER & MASK_SECURITY via ApplyMask, paste to target Tank.
        var srcTankPos = new BlockPos(2, 2, 2);
        var dstTankPos = new BlockPos(4, 2, 2);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(4, 2, 4))));
        trusted.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(4, 2, 4))));
        var srcTank = placeTank(h, srcTankPos, PressurizedTankTier.BASIC, owner);
        var dstTank = placeTank(h, dstTankPos, PressurizedTankTier.REINFORCED, owner);

        var waterFilter = TankFilter.ofFluid(Identifier.fromNamespaceAndPath("minecraft", "water"));
        var lavaFilter = TankFilter.ofFluid(Identifier.fromNamespaceAndPath("minecraft", "lava"));
        srcTank.configure(ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, waterFilter, false);
        srcTank.setVoidExcess(owner, true);
        srcTank.setPortMode(owner, MachinePortMode.Side.LEFT, MachinePortMode.FLUID_OUTPUT);
        srcTank.setSecurityMode(owner, SecurityMode.PRIVATE);

        dstTank.configure(ChemicalTankBlockEntity.TransferMode.FILL_FROM_NETWORK, lavaFilter, false);
        dstTank.setSecurityMode(owner, SecurityMode.PUBLIC);

        ItemStack card = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        owner.setShiftKeyDown(true);
        var copyHit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(srcTankPos)), Direction.UP, h.absolutePos(srcTankPos), false);
        var copyRes = ConfigurationCardInteractions.interact(owner, level, h.absolutePos(srcTankPos), card, copyHit);
        h.assertTrue(copyRes.consumesAction(), "Copying Pressurized Tank to Configuration Card failed");
        var copiedData = card.get(ConfigurationCardData.TYPE.get());
        h.assertTrue(copiedData != null && "pressurized_tank".equals(copiedData.kind()), "Card did not store pressurized_tank setup");

        // Disable MASK_FILTER and MASK_SECURITY, paste onto dstTank
        card.set(ConfigurationCardData.TYPE.get(), copiedData.withApplyMask(
                ConfigurationCardData.MASK_SIDES | ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_THRESHOLDS));
        owner.setShiftKeyDown(false);
        var pasteHit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstTankPos)), Direction.UP, h.absolutePos(dstTankPos), false);
        var pasteRes = ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstTankPos), card, pasteHit);
        h.assertTrue(pasteRes.consumesAction(), "Pasting masked Pressurized Tank setup failed");
        h.assertTrue(dstTank.transferMode() == ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK, "MASK_MODE did not apply TransferMode");
        h.assertTrue(dstTank.voidExcess(), "MASK_THRESHOLDS did not apply voidExcess");
        h.assertTrue(dstTank.portMode(MachinePortMode.Side.LEFT) == MachinePortMode.FLUID_OUTPUT, "MASK_SIDES did not apply LEFT port");
        h.assertTrue(lavaFilter.equals(dstTank.filter()), "Disabled MASK_FILTER overwrote target Tank filter");
        h.assertTrue(dstTank.securityMode() == SecurityMode.PUBLIC, "Disabled MASK_SECURITY overwrote target Tank security");

        // 2. Non-owner with MASK_SECURITY enabled must NOT change owner's SecurityMode!
        card.set(ConfigurationCardData.TYPE.get(), copiedData.withApplyMask(ConfigurationCardData.MASK_ALL));
        var trustedRes = ConfigurationCardInteractions.interact(trusted, level, h.absolutePos(dstTankPos), card, pasteHit);
        h.assertTrue(trustedRes.consumesAction(), "Public target tank should still accept non-security settings from other player");
        h.assertTrue(dstTank.securityMode() == SecurityMode.PUBLIC, "Non-owner must NEVER change owner's SecurityMode via Config Card");

        // 3. Pipe Valve copy-paste
        var srcValvePos = new BlockPos(2, 2, 5);
        var dstValvePos = new BlockPos(4, 2, 5);
        h.setBlock(srcValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.setBlock(dstValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var srcValve = h.getBlockEntity(srcValvePos, PipeValveBlockEntity.class);
        var dstValve = h.getBlockEntity(dstValvePos, PipeValveBlockEntity.class);
        srcValve.placedBy(owner, ItemStack.EMPTY);
        dstValve.placedBy(owner, ItemStack.EMPTY);
        srcValve.configure(PipeValveBlockEntity.GateMode.REDSTONE_HIGH, PipeValveBlockEntity.DirectionMode.ONE_WAY,
                2_000, false, List.of(Identifier.fromNamespaceAndPath("minecraft", "water")));
        owner.setShiftKeyDown(true);
        ConfigurationCardInteractions.interact(owner, level, h.absolutePos(srcValvePos), card,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(srcValvePos)), Direction.UP, h.absolutePos(srcValvePos), false));
        owner.setShiftKeyDown(false);
        ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstValvePos), card,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstValvePos)), Direction.UP, h.absolutePos(dstValvePos), false));
        h.assertTrue(dstValve.gateMode() == PipeValveBlockEntity.GateMode.REDSTONE_HIGH
                        && dstValve.directionMode() == PipeValveBlockEntity.DirectionMode.ONE_WAY
                        && dstValve.rateLimit() == 2_000 && !dstValve.filterWhitelist()
                        && dstValve.filterIds().equals(List.of(Identifier.fromNamespaceAndPath("minecraft", "water"))),
                "Pipe Valve copy-paste did not transfer all fields");

        // 4. Matter Monitor copy-paste
        var srcMonPos = new BlockPos(6, 2, 5);
        var dstMonPos = new BlockPos(8, 2, 5);
        var srcMon = placeMonitor(h, srcMonPos, Direction.NORTH, owner);
        var dstMon = placeMonitor(h, dstMonPos, Direction.NORTH, owner);
        srcMon.configure(MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 70, 90);
        owner.setShiftKeyDown(true);
        ConfigurationCardInteractions.interact(owner, level, h.absolutePos(srcMonPos), card,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(srcMonPos)), Direction.NORTH, h.absolutePos(srcMonPos), false));
        owner.setShiftKeyDown(false);
        ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstMonPos), card,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstMonPos)), Direction.NORTH, h.absolutePos(dstMonPos), false));
        h.assertTrue(dstMon.displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW
                        && dstMon.thresholdMode() == MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT
                        && dstMon.warnThreshold() == 70 && dstMon.critThreshold() == 90,
                "Matter Monitor copy-paste did not transfer mode and thresholds");

        // 5. ConfigurationCardMenu locked-slot server action test (toggle mask bit 5 = MASK_THRESHOLDS + clear card)
        var serverOwner = FakePlayerFactory.get(level, new GameProfile(owner.getUUID(), "CardOwner"));
        serverOwner.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(4, 2, 4))));
        serverOwner.getInventory().setSelectedSlot(0);
        serverOwner.getInventory().setItem(0, card);
        var menu = new ConfigurationCardMenu(1, serverOwner.getInventory(), net.minecraft.world.InteractionHand.MAIN_HAND, card);
        serverOwner.containerMenu = menu;
        h.assertTrue(menu.stillValid(serverOwner), "ConfigurationCardMenu should be valid while holding card in locked slot 0");
        h.assertTrue(menu.handleAction(serverOwner, ConfigurationCardPayload.Action.TOGGLE_MASK_BIT, 5),
                "TOGGLE_MASK_BIT action failed");
        var afterToggle = serverOwner.getInventory().getItem(0).get(ConfigurationCardData.TYPE.get());
        h.assertTrue(afterToggle != null && !afterToggle.hasMask(ConfigurationCardData.MASK_THRESHOLDS),
                "TOGGLE_MASK_BIT did not clear MASK_THRESHOLDS on slot 0 card");
        h.assertTrue(menu.handleAction(serverOwner, ConfigurationCardPayload.Action.CLEAR_CARD, 0), "CLEAR_CARD action failed");
        h.assertTrue(serverOwner.getInventory().getItem(0).get(ConfigurationCardData.TYPE.get()) == null,
                "CLEAR_CARD did not erase stored setup");
        h.succeed();
    }

    private static void primalCablesAndPipesThroughput(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Primal Fluid Pipe moving 512,000 mB/t between two Primal Tanks
        var fluidSrcPos = new BlockPos(1, 2, 2);
        var fluidPipePos = new BlockPos(2, 2, 2);
        var fluidDstPos = new BlockPos(3, 2, 2);
        var fluidSrc = placeTank(h, fluidSrcPos, PressurizedTankTier.PRIMAL, owner);
        var fluidPipe = placePipe(h, fluidPipePos, PipeMedium.FLUID, PipeTier.PRIMAL, owner);
        var fluidDst = placeTank(h, fluidDstPos, PressurizedTankTier.PRIMAL, owner);
        fluidPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        fluidPipe.setSideOverride(Direction.EAST, PipeSideOverride.INSERT);
        var srcCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(fluidSrcPos), Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(srcCap.insert(FluidResource.of(Fluids.WATER), 600_000, tx) == 600_000, "Failed to seed 600k mB water");
            tx.commit();
        }

        // 2. Primal Gas Pipe moving 512,000 u/t of ReMatter Gas between two Primal Tanks
        var gasSrcPos = new BlockPos(1, 2, 5);
        var gasPipePos = new BlockPos(2, 2, 5);
        var gasDstPos = new BlockPos(3, 2, 5);
        var gasSrc = placeTank(h, gasSrcPos, PressurizedTankTier.PRIMAL, owner);
        var gasPipe = placePipe(h, gasPipePos, PipeMedium.GAS, PipeTier.PRIMAL, owner);
        var gasDst = placeTank(h, gasDstPos, PressurizedTankTier.PRIMAL, owner);
        gasPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        gasPipe.setSideOverride(Direction.EAST, PipeSideOverride.INSERT);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(gasSrc.insertSubstance(SubstanceKey.of("rematter:hydrogen", Phase.GAS), 600_000L, tx) == 600_000L,
                    "Failed to seed 600k u hydrogen");
            tx.commit();
        }

        // 3. Primal Matter Cable real FE throughput (> 1M FE/t) + mixed-tier Basic Cable cap!
        var srcCubePos = new BlockPos(6, 2, 2);
        var cablePos = new BlockPos(7, 2, 2);
        var dstCubePos = new BlockPos(8, 2, 2);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(7, 2, 3))));
        h.setBlock(srcCubePos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.PRIMAL).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var srcCube = h.getBlockEntity(srcCubePos, EnergyCubeBlockEntity.class);
        srcCube.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(srcCube.applyCopiedSides(owner, 0), "Failed to set srcCube INPUT");
        var srcCubeCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(srcCubePos), Direction.UP);
        for (int i = 0; i < 3; i++) {
            try (var tx = Transaction.openRoot()) {
                srcCubeCap.insert(2_000_000, tx);
                tx.commit();
            }
        }
        h.assertTrue(srcCube.applyCopiedSides(owner, 0b01_01_01_01_01_01), "Failed to set srcCube OUTPUT");
        h.setBlock(cablePos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(cablePos), owner.getUUID(), SecurityMode.PUBLIC);
        h.setBlock(dstCubePos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.PRIMAL).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var dstCube = h.getBlockEntity(dstCubePos, EnergyCubeBlockEntity.class);
        dstCube.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(dstCube.applyCopiedSides(owner, 0), "Failed to set dstCube INPUT");
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(cablePos));

        // Mixed-tier line (Primal Cable -> Basic Cable) must cap at Basic rate (8,192 FE/t), NOT Primal!
        var mixSrcPos = new BlockPos(6, 2, 5);
        var mixPriPos = new BlockPos(7, 2, 5);
        var mixBasPos = new BlockPos(8, 2, 5);
        var mixDstPos = new BlockPos(9, 2, 5);
        h.setBlock(mixSrcPos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.PRIMAL).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var mixSrc = h.getBlockEntity(mixSrcPos, EnergyCubeBlockEntity.class);
        mixSrc.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(mixSrc.applyCopiedSides(owner, 0), "Failed to set mixSrc INPUT");
        var mixSrcCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(mixSrcPos), Direction.UP);
        try (var tx = Transaction.openRoot()) {
            mixSrcCap.insert(1_000_000, tx);
            tx.commit();
        }
        h.assertTrue(mixSrc.applyCopiedSides(owner, 0b01_01_01_01_01_01), "Failed to set mixSrc OUTPUT");
        h.setBlock(mixPriPos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(mixPriPos), owner.getUUID(), SecurityMode.PUBLIC);
        h.setBlock(mixBasPos, ModContent.MATTER_CABLE.get().defaultBlockState());
        CableOwners.set(level, h.absolutePos(mixBasPos), owner.getUUID(), SecurityMode.PUBLIC);
        h.setBlock(mixDstPos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.PRIMAL).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var mixDst = h.getBlockEntity(mixDstPos, EnergyCubeBlockEntity.class);
        mixDst.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(mixDst.applyCopiedSides(owner, 0), "Failed to set mixDst INPUT");
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(mixPriPos));
        MatterCableBlock.refreshLoadedAround(level, h.absolutePos(mixBasPos));

        // Tick-exact pipe check: tick 1 MUST transfer EXACTLY 512,000, tick 2 MUST transfer remaining 88,000!
        h.runAfterDelay(1, () -> {
            h.assertTrue(fluidDst.storedAmount() == 512_000L && fluidSrc.storedAmount() == 88_000L,
                    "Tick 1 Primal Fluid Pipe must transfer EXACTLY 512,000 mB (dst=" + fluidDst.storedAmount() + " src=" + fluidSrc.storedAmount() + ")");
            h.assertTrue(gasDst.storedAmount() == 512_000L && gasSrc.storedAmount() == 88_000L,
                    "Tick 1 Primal Gas Pipe must transfer EXACTLY 512,000 u (dst=" + gasDst.storedAmount() + " src=" + gasSrc.storedAmount() + ")");
            // Primal Cube (2,048,000 FE/t) over Primal Cable (16,777,216 FE/t) moves full 2,048,000 FE on tick 1!
            h.assertTrue(dstCube.energy() == EnergyCubeTier.PRIMAL.transferRate(),
                    "Tick 1 Primal Matter Cable FE throughput mismatch: dst=" + dstCube.energy());
            // Mixed Primal+Basic cable line must cap strictly at Basic cable rate (8,192 FE/t)!
            h.assertTrue(mixDst.energy() == MatterCableBlock.Tier.BASIC.energyRate(),
                    "Tick 1 Mixed Primal+Basic cable line must cap at " + MatterCableBlock.Tier.BASIC.energyRate() + " FE/t, got " + mixDst.energy());
        });

        h.runAfterDelay(2, () -> {
            h.assertTrue(fluidDst.storedAmount() == 600_000L && fluidSrc.storedAmount() == 0L,
                    "Tick 2 Primal Fluid Pipe did not finish remaining 88,000 mB (dst=" + fluidDst.storedAmount() + ")");
            h.assertTrue(gasDst.storedAmount() == 600_000L && gasSrc.storedAmount() == 0L,
                    "Tick 2 Primal Gas Pipe did not finish remaining 88,000 u (dst=" + gasDst.storedAmount() + ")");
            h.assertTrue(h.getBlockState(cablePos).getValue(MatterCableBlock.WEST)
                            && h.getBlockState(cablePos).getValue(MatterCableBlock.EAST),
                    "Primal Matter Cable did not connect between Primal Energy Cubes");
            h.succeed();
        });
    }
}
