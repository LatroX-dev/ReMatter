package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.preparation.PreparationRecipes;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.network.MatterVoidPayload;
import dev.latrox.rematter.network.PipeConnectorPayload;
import dev.latrox.rematter.primal.PrimalCellUpgradeRecipe;
import dev.latrox.rematter.primal.PrimalCells;
import dev.latrox.rematter.primal.PrimalContent;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeMap;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * Live server GameTests covering the 0.58.0 overhaul:
 * Sinter Furnace dual-mode (Sintering priority + Vanilla Smelting FE fallback), lossless Cell & Bin upgrades,
 * 4-tier transparent Item Pipes, built-in Pipe Connectors (Priority, Distribution, Redstone, Filter, Adapter Flange),
 * Pipe Valve item filtering, 4-tier Storage Bins (front-screen Mekanism interact in Survival & Creative, Lock, Void,
 * Auto-Eject, portability, unknown-schema lock, Monitor & Config Card), Fluid Pump (2x2 infinite water +
 * elevated multi-layer lava pool drain with Cobblestone/Air replacement & bore sealing), Charging Pad
 * (wireless standing + GUI bay + security), and Matter Void (Item/Fluid/Gas void + filter + redstone).
 */
@EventBusSubscriber(modid = "rematter")
public final class LogisticsAndOverhaul0580GameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("overhaul_0580_sinter_dual_mode_and_lossless_upgrades", LogisticsAndOverhaul0580GameTests::sinterDualModeAndLosslessUpgrades),
            Map.entry("overhaul_0580_item_pipes_and_valve_filtering", LogisticsAndOverhaul0580GameTests::itemPipesAndValveFiltering),
            Map.entry("overhaul_0580_storage_bins_monitor_and_config_card", LogisticsAndOverhaul0580GameTests::storageBinsMonitorAndConfigCard),
            Map.entry("overhaul_0580_pump_charging_pad_and_void", LogisticsAndOverhaul0580GameTests::pumpChargingPadAndVoid),
            Map.entry("overhaul_0580_audit_a_pipes_auto_eject_and_smelting", LogisticsAndOverhaul0580GameTests::auditAPipesAutoEjectAndSmelting),
            Map.entry("overhaul_0580_audit_a03_item_pipe_real_tick_window", LogisticsAndOverhaul0580GameTests::auditA03ItemPipeRealTickWindow),
            Map.entry("overhaul_0580_audit_b_security_hoppers_menus_and_monitors", LogisticsAndOverhaul0580GameTests::auditBSecurityHoppersMenusAndMonitors),
            Map.entry("overhaul_0580_audit_b_pump_and_lava_lake_hardening", LogisticsAndOverhaul0580GameTests::auditBPumpAndLavaLakeHardening),
            Map.entry("overhaul_0580_audit_b_pass2_hardening", LogisticsAndOverhaul0580GameTests::auditBPass2Hardening),
            Map.entry("overhaul_0580_pipe_connectors_and_bin_front_ux", LogisticsAndOverhaul0580GameTests::pipeConnectorsAndBinFrontUx),
            Map.entry("overhaul_0580_rev2_audit_a_regressions", LogisticsAndOverhaul0580GameTests::rev2AuditARegressions),
            Map.entry("overhaul_0580_rev2_audit_b_regressions", LogisticsAndOverhaul0580GameTests::rev2AuditBRegressions),
            Map.entry("overhaul_0580_rev5_pipe_flow_bin_bounds_and_sneak_ports", LogisticsAndOverhaul0580GameTests::rev5PipeFlowBinBoundsAndSneakPorts),
            Map.entry("overhaul_0580_rev6_void_pause_pipe_card_and_editor", LogisticsAndOverhaul0580GameTests::rev6VoidPausePipeCardAndEditor));

    private static ServerPlayer makeServerPlayer(ServerLevel level, UUID uuid, String name) {
        return makeCapturingServerPlayer(level, uuid, name, null);
    }

    private static ServerPlayer makeCapturingServerPlayer(
            ServerLevel level, UUID uuid, String name,
            @org.jspecify.annotations.Nullable List<net.minecraft.network.protocol.common.custom.CustomPacketPayload> capturedPayloads) {
        var profile = new GameProfile(uuid, name);
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var p = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
            @Override public PermissionSet permissions() { return PermissionSet.NO_PERMISSIONS; }
        };
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        new ServerGamePacketListenerImpl(level.getServer(), conn, p, cookie) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {
                if (capturedPayloads != null
                        && packet instanceof net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket custom) {
                    capturedPayloads.add(custom.payload());
                }
            }
        };
        p.setGameMode(GameType.SURVIVAL);
        return p;
    }

    private static int countChest(ChestBlockEntity chest) {
        int total = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            total += chest.getItem(i).getCount();
        }
        return total;
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("overhaul_0580_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 200, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static BlockHitResult hit(GameTestHelper h, BlockPos rel, Direction face) {
        BlockPos abs = h.absolutePos(rel);
        return new BlockHitResult(Vec3.atCenterOf(abs), face, abs, false);
    }

    private static void aimAt(ServerPlayer player, Vec3 target) {
        player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, target);
    }

    private static void sinterDualModeAndLosslessUpgrades(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        Player owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Sinter Furnace Vanilla Smelting fallback (raw_iron -> iron_ingot at 1,600 FE / 100t)
        BlockPos sinterPos = new BlockPos(1, 2, 1);
        h.setBlock(sinterPos, ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get().defaultBlockState());
        var sinter = h.getBlockEntity(sinterPos, MachineBlockEntity.class);
        sinter.placedBy(owner, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            sinter.energy().insert(32_000, tx);
            tx.commit();
        }
        sinter.setItem(0, new ItemStack(Items.RAW_IRON, 1));
        for (int t = 0; t < 110; t++) sinter.serverTick();
        h.assertTrue(sinter.getItem(1).is(Items.IRON_INGOT),
                "Sinter Furnace must smelt raw_iron via Vanilla SMELTING fallback, output=" + sinter.getItem(1));
        h.assertTrue(sinter.energy().getAmountAsLong() == 32_000L - 1_600L,
                "Expected exact 1,600 FE smelting cost, remaining=" + sinter.energy().getAmountAsLong());

        // 2. Speed upgrade speeds up Vanilla Smelting, and ReMatter Sintering still takes priority for rhevon_dust
        sinter.setItem(1, ItemStack.EMPTY);
        sinter.setItem(MachineCellAccess.SPEED_SLOT, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        sinter.setItem(0, new ItemStack(Items.COBBLESTONE, 1));
        for (int t = 0; t < 15; t++) sinter.serverTick();
        h.assertTrue(sinter.getItem(1).is(Items.STONE),
                "4x Speed Upgrade must smelt cobblestone in <=15t, output=" + sinter.getItem(1));

        sinter.setItem(1, ItemStack.EMPTY);
        sinter.setItem(0, new ItemStack(ModContent.RHEVON_DUST.get(), 1));
        for (int t = 0; t < 50; t++) sinter.serverTick();
        h.assertTrue(sinter.getItem(1).is(ModContent.RHEVON_INGOT.get()),
                "ReMatter sintering recipe must take priority for rhevon_dust");

        // 3. Lossless MatterCellUpgradeRecipe (4M -> 16M preserves contents & partition; rejects corrupt cell)
        ItemStack cell4m = new ItemStack(ModContent.MATTER_CELL_4M.get());
        var ironKey = new SubstanceKey(SubstanceId.parse("rematter:iron"), Phase.SOLID);
        var cellItem4m = (MatterCellItem) ModContent.MATTER_CELL_4M.get();
        var cellItem16m = (MatterCellItem) ModContent.MATTER_CELL_16M.get();
        var inv4m = cellItem4m.open(cell4m).orElseThrow();
        inv4m.insert(ironKey, 12_345L);
        cell4m.set(MatterCellData.TYPE.get(), MatterCellData.from(inv4m));
        CellPartitionData.Spec partSpec = new CellPartitionData.Spec(true, java.util.Set.of(ironKey));
        cell4m.set(CellPartitionData.TYPE.get(), CellPartitionData.from(partSpec));

        var craftingInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.CONTROL_CIRCUIT.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.RHEVON_INGOT.get()), cell4m, new ItemStack(ModContent.RHEVON_INGOT.get()),
                ItemStack.EMPTY, new ItemStack(ModContent.MATRIX_CLUSTER.get()), ItemStack.EMPTY));
        var cellRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, craftingInput, level).orElse(null);
        h.assertTrue(cellRecipe != null && cellRecipe.value() instanceof MatterCellUpgradeRecipe,
                "Expected MatterCellUpgradeRecipe match for 4M -> 16M");
        ItemStack upgradedCell = cellRecipe.value().assemble(craftingInput);
        h.assertTrue(upgradedCell.is(ModContent.MATTER_CELL_16M.get()), "Expected 16M upgraded cell");
        h.assertTrue(cellItem16m.open(upgradedCell).orElseThrow().amount(ironKey) == 12_345L,
                "Upgraded 16M cell must preserve exact stored substance quantity");
        h.assertTrue(CellPartitionData.read(upgradedCell).orElseThrow().equals(partSpec),
                "Upgraded 16M cell must preserve exact Cell Filter partition");

        // Corrupt cell with future schema must NOT craft
        ItemStack corruptCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
        CompoundTag futureCellTag = new CompoundTag();
        futureCellTag.putInt("schema", 99);
        corruptCell.set(MatterCellData.TYPE.get(), new MatterCellData(futureCellTag));
        var corruptInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.CONTROL_CIRCUIT.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.RHEVON_INGOT.get()), corruptCell, new ItemStack(ModContent.RHEVON_INGOT.get()),
                ItemStack.EMPTY, new ItemStack(ModContent.MATRIX_CLUSTER.get()), ItemStack.EMPTY));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, corruptInput, level).isEmpty(),
                "Corrupt/unknown-schema Matter Cell must be rejected by MatterCellUpgradeRecipe");

        // 4. Primal Ore -> Primal Shard Preparator recipes (2x Tier 1 & 3x Tier 2 Industrial Precision) parse & match
        var prepEntries = dev.latrox.rematter.content.preparation.PreparationRecipes.serverRecipes(level);
        var oreT1 = prepEntries.stream().filter(e -> e.id().equals(Identifier.fromNamespaceAndPath("rematter", "primal_shard_from_ore"))).findFirst().orElse(null);
        var oreT2 = prepEntries.stream().filter(e -> e.id().equals(Identifier.fromNamespaceAndPath("rematter", "primal_shard_from_ore_industrial"))).findFirst().orElse(null);
        h.assertTrue(oreT1 != null && oreT1.result().is(dev.latrox.rematter.primal.PrimalContent.PRIMAL_SHARD.get()) && oreT1.result().getCount() == 2
                        && oreT1.minimumTier() == 1
                        && oreT1.recipe().matches(new dev.latrox.rematter.content.preparation.PreparationInput(new ItemStack(dev.latrox.rematter.primal.PrimalContent.DEEPSLATE_PRIMAL_ORE_ITEM.get()), ItemStack.EMPTY), level),
                "Tier 1 Preparator must parse & crush Deepslate Primal Ore into 2x Primal Shard");
        h.assertTrue(oreT2 != null && oreT2.result().is(dev.latrox.rematter.primal.PrimalContent.PRIMAL_SHARD.get()) && oreT2.result().getCount() == 3
                        && oreT2.minimumTier() == 2 && oreT2.minPrecision() == 4
                        && oreT2.recipe().matches(new dev.latrox.rematter.content.preparation.PreparationInput(new ItemStack(dev.latrox.rematter.primal.PrimalContent.END_PRIMAL_ORE_ITEM.get()), ItemStack.EMPTY), level),
                "Tier 2 Industrial Preparator (Precision 4) must parse & crush End Primal Ore into 3x Primal Shard");

        h.succeed();
    }

    private static void itemPipesAndValveFiltering(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        Player owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Layout along +X: Chest(1,2,1) -> ItemPipe(2,2,1)[EXTRACT W] -> PipeValve(3,2,1)[facing EAST] -> ItemPipe(4,2,1) -> Chest(5,2,1)
        // Also place a FluidPipe at (2,2,2) to assert strict cross-medium isolation!
        BlockPos srcChestPos = new BlockPos(1, 2, 1);
        BlockPos p1Pos = new BlockPos(2, 2, 1);
        BlockPos valvePos = new BlockPos(3, 2, 1);
        BlockPos p2Pos = new BlockPos(4, 2, 1);
        BlockPos dstChestPos = new BlockPos(5, 2, 1);
        BlockPos adjFluidPos = new BlockPos(2, 2, 2);

        h.setBlock(srcChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(p1Pos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(valvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.setBlock(p2Pos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(dstChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(adjFluidPos, ModContent.FLUID_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());

        var p1 = h.getBlockEntity(p1Pos, TransportPipeBlockEntity.class);
        var p2 = h.getBlockEntity(p2Pos, TransportPipeBlockEntity.class);
        var valve = h.getBlockEntity(valvePos, PipeValveBlockEntity.class);
        p1.placedBy(owner);
        p2.placedBy(owner);
        valve.placedBy(owner, ItemStack.EMPTY);
        p1.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(p1Pos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(p2Pos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(adjFluidPos));

        // Strict isolation: Item Pipe must NOT connect south to Fluid Pipe, MUST connect west to Chest and east to Valve
        var p1State = level.getBlockState(h.absolutePos(p1Pos));
        h.assertTrue(p1State.getValue(TransportPipeBlock.WEST), "Item Pipe must connect to source chest");
        h.assertTrue(p1State.getValue(TransportPipeBlock.EAST), "Item Pipe must connect to Pipe Valve");
        h.assertFalse(p1State.getValue(TransportPipeBlock.SOUTH), "Item Pipe must NEVER connect to adjacent Fluid Pipe");

        // Configure Pipe Valve with Whitelist = [minecraft:iron_ingot], One-Way (WEST -> EAST)
        valve.configure(PipeValveBlockEntity.GateMode.ALWAYS_OPEN, PipeValveBlockEntity.DirectionMode.ONE_WAY,
                0, true, List.of(Identifier.withDefaultNamespace("iron_ingot")));

        var srcChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(srcChestPos));
        var dstChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(dstChestPos));
        srcChest.setItem(0, new ItemStack(Items.IRON_INGOT, 32));
        srcChest.setItem(1, new ItemStack(Items.GOLD_INGOT, 16));

        for (int t = 0; t < 5; t++) p1.serverTick();

        // Exactly 32 iron_ingot moved, 16 gold_ingot strictly blocked by Pipe Valve whitelist!
        h.assertTrue(srcChest.getItem(0).isEmpty(), "All 32 iron ingots must move through Primal Item Pipe");
        h.assertTrue(srcChest.getItem(1).is(Items.GOLD_INGOT) && srcChest.getItem(1).getCount() == 16,
                "Gold ingots must stay blocked by Pipe Valve whitelist");
        h.assertTrue(dstChest.getItem(0).is(Items.IRON_INGOT) && dstChest.getItem(0).getCount() == 32,
                "Destination chest must hold exact 32 iron ingots");

        h.succeed();
    }

    private static void storageBinsMonitorAndConfigCard(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        Player owner = h.makeMockPlayer(GameType.SURVIVAL);
        Player stranger = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Place Basic Storage Bin + Lock + Void Overflow + Auto-Eject + Nested-Container Rejection
        BlockPos binPos = new BlockPos(2, 2, 2);
        BlockPos ejectChestPos = new BlockPos(3, 2, 2); // EAST = left side when facing NORTH
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(ejectChestPos, Blocks.CHEST.defaultBlockState());
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        bin.placedBy(owner, ItemStack.EMPTY);

        // Reject nested storage_bin / shulker_box
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(bin.insertInternal(ItemResource.of(Items.SHULKER_BOX), 1, tx) == 0, "Shulker box must be rejected");
            h.assertTrue(bin.insertInternal(ItemResource.of(ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().asItem()), 1, tx) == 0,
                    "Nested Storage Bin must be rejected");
            int stored = bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 4096, tx);
            h.assertTrue(stored == 4096, "Basic bin must hold 4,096 items, got " + stored);
            tx.commit();
        }
        // Full without Void Overflow rejects extra
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 64, tx) == 0, "Full bin without Void must reject");
        }
        // Enable Void Overflow + Lock
        bin.toggleLockedFilter();
        bin.toggleVoidOverflow();
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 64, tx) == 64, "Void Overflow must accept & void excess");
            tx.commit();
        }
        h.assertTrue(bin.storedCount() == 4096, "Count stays capped at 4,096 after voiding overflow");

        // Auto-Eject on EAST (LOCAL LEFT when facing NORTH) pushes into adjacent chest
        bin.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT);
        h.assertFalse(bin.setSideMode(MachinePortMode.Side.FRONT, StorageBinSideMode.INPUT),
                "FRONT side must remain permanently non-connectable");
        for (int t = 0; t < 12; t++) bin.serverTick();
        var chest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(ejectChestPos));
        h.assertTrue(chest.getItem(0).is(Items.COBBLESTONE) && chest.getItem(0).getCount() > 0,
                "Auto-Eject must push items into adjacent chest");

        // 2. Matter Monitor reading Storage Bin + privacy enforcement
        BlockPos monPos = new BlockPos(2, 2, 1); // facing NORTH, target behind = SOUTH = binPos
        h.setBlock(monPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var monitor = h.getBlockEntity(monPos, MatterMonitorBlockEntity.class);
        monitor.placedBy(owner, ItemStack.EMPTY);
        monitor.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.ITEMS, 0, List.of(), monitor.options());
        var pubReading = monitor.jadeReading(stranger);
        h.assertTrue(pubReading.ready() && pubReading.secondary() == 4096L && pubReading.primary() == bin.storedCount(),
                "Monitor must report exact Storage Bin count/capacity");

        // Switch Bin to PRIVATE -> stranger's monitor reading must NOT leak!
        bin.setSecurityMode(owner, SecurityMode.PRIVATE);
        var privReading = monitor.jadeReading(stranger);
        h.assertFalse(privReading.ready(), "Private Storage Bin must never leak to unauthorized Monitor viewer");
        bin.setSecurityMode(owner, SecurityMode.PUBLIC);

        // 3. Portable break/place + Lossless StorageBinUpgradeRecipe
        ItemStack portable = new ItemStack(ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get());
        portable.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.STORAGE_BIN_ENTITY.get(), bin.savePortableData(level.registryAccess())));
        var binCraft = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.RHEVON_INGOT.get()),
                new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()), portable, new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()),
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.CONTROL_CIRCUIT.get()), new ItemStack(ModContent.RHEVON_INGOT.get())));
        var binRec = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, binCraft, level).orElse(null);
        h.assertTrue(binRec != null && binRec.value() instanceof StorageBinUpgradeRecipe, "Expected StorageBinUpgradeRecipe");
        ItemStack upgradedBin = binRec.value().assemble(binCraft);
        h.assertTrue(upgradedBin.is(ModContent.STORAGE_BINS.get(StorageBinTier.REINFORCED).get().asItem()), "Expected Reinforced Storage Bin");
        var upgradedData = upgradedBin.get(DataComponents.BLOCK_ENTITY_DATA);
        h.assertTrue(upgradedData != null && upgradedData.copyTagWithoutId().getIntOr("count", 0) == bin.storedCount(),
                "StorageBinUpgradeRecipe must preserve exact stored count");

        // 4. Configuration Card copy/paste & unknown-schema no-owner-claim
        owner.setPos(Vec3.atCenterOf(h.absolutePos(binPos)));
        ItemStack card = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        owner.setShiftKeyDown(true);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(binPos), card, hit(h, binPos, Direction.UP)).consumesAction(),
                "Config Card copy from Storage Bin must succeed");
        owner.setShiftKeyDown(false);

        BlockPos bin2Pos = new BlockPos(2, 2, 4);
        h.setBlock(bin2Pos, ModContent.STORAGE_BINS.get(StorageBinTier.REINFORCED).get().defaultBlockState());
        var bin2 = h.getBlockEntity(bin2Pos, StorageBinBlockEntity.class);
        // Inject schema 91 without owner -> Config Card MUST fail without assigning owner!
        CompoundTag future = new CompoundTag();
        future.putInt("schema", 91);
        bin2.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), future));
        h.assertTrue(bin2.locked() && bin2.owner() == null, "Schema 91 bin must be locked & unowned");
        owner.setPos(Vec3.atCenterOf(h.absolutePos(bin2Pos)));
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(bin2Pos), card, hit(h, bin2Pos, Direction.UP)) == InteractionResult.FAIL,
                "Config Card paste onto locked bin must FAIL");
        h.assertTrue(bin2.owner() == null, "Failed Config Card paste must NEVER claim unowned locked bin");

        // Valid Config Card paste onto a clean Reinforced Storage Bin copies Void Overflow + side modes
        BlockPos bin3Pos = new BlockPos(4, 2, 4);
        h.setBlock(bin3Pos, ModContent.STORAGE_BINS.get(StorageBinTier.REINFORCED).get().defaultBlockState());
        var bin3 = h.getBlockEntity(bin3Pos, StorageBinBlockEntity.class);
        bin3.placedBy(owner, ItemStack.EMPTY);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(bin3Pos)));
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(bin3Pos), card, hit(h, bin3Pos, Direction.UP)).consumesAction(),
                "Config Card paste onto unlocked Storage Bin must succeed");
        h.assertTrue(bin3.voidOverflow() && bin3.sideMode(MachinePortMode.Side.LEFT) == StorageBinSideMode.AUTO_EJECT,
                "Config Card paste must transfer voidOverflow and side modes onto target bin");

        h.succeed();
    }

    private static void pumpChargingPadAndVoid(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        Player owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Fluid Pump: infinite 2x2 water keeps source blocks intact & fills adjacent Pressurized Tank
        BlockPos w00 = new BlockPos(1, 1, 1), w10 = new BlockPos(2, 1, 1), w01 = new BlockPos(1, 1, 2), w11 = new BlockPos(2, 1, 2);
        h.setBlock(w00, Blocks.WATER.defaultBlockState());
        h.setBlock(w10, Blocks.WATER.defaultBlockState());
        h.setBlock(w01, Blocks.WATER.defaultBlockState());
        h.setBlock(w11, Blocks.WATER.defaultBlockState());
        BlockPos pumpPos = new BlockPos(1, 2, 1);
        BlockPos tankPos = new BlockPos(2, 2, 1);
        h.setBlock(pumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        h.setBlock(tankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState());
        var pump = h.getBlockEntity(pumpPos, FluidPumpBlockEntity.class);
        var tank = h.getBlockEntity(tankPos, ChemicalTankBlockEntity.class);
        pump.placedBy(owner, ItemStack.EMPTY);
        tank.placedBy(owner, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            pump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 10; t++) pump.serverTick();
        h.assertTrue(tank.storedAmount() >= 1_000L && tank.storedFluid().is(Fluids.WATER),
                "Fluid Pump must pump infinite 2x2 water and auto-push to tank, stored=" + tank.storedAmount());
        h.assertTrue(level.getFluidState(h.absolutePos(w00)).isSource(),
                "Infinite 2x2 water source block must stay intact");

        // Finite lava pool: drains farthest source first and replaces drained source with Cobblestone by default!
        BlockPos lava1 = new BlockPos(5, 1, 1), lava2 = new BlockPos(6, 1, 1);
        h.setBlock(lava1, Blocks.LAVA.defaultBlockState());
        h.setBlock(lava2, Blocks.LAVA.defaultBlockState());
        BlockPos lavaPumpPos = new BlockPos(5, 2, 1);
        h.setBlock(lavaPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var lavaPump = h.getBlockEntity(lavaPumpPos, FluidPumpBlockEntity.class);
        lavaPump.placedBy(owner, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            lavaPump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        lavaPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 4; t++) lavaPump.serverTick();
        h.assertTrue(lavaPump.storedFluid().is(Fluids.LAVA) && lavaPump.storedFluidAmount() == 1_000L,
                "Lava pump must extract 1 bucket of lava");
        h.assertTrue(level.getBlockState(h.absolutePos(lava2)).is(Blocks.COBBLESTONE) && level.getFluidState(h.absolutePos(lava1)).isSource(),
                "Finite pool must drain farthest source (lava2 -> Cobblestone default) before direct source (lava1)");
        // Toggle replaceDrainedWithCobble = false -> next drained source becomes Air, and clearTank empties internal buffer!
        lavaPump.setReplaceDrainedWithCobble(false);
        for (int t = 0; t < 4; t++) lavaPump.serverTick();
        h.assertTrue(level.getBlockState(h.absolutePos(lava1)).isAir() && lavaPump.storedFluidAmount() == 2_000L,
                "With Air fill mode, lava1 must become Air and buffer must hold 2,000 mB");
        h.assertTrue(lavaPump.clearTank() && lavaPump.storedFluidAmount() == 0L,
                "clearTank() must clear internal Fluid Pump buffer");

        // 2. Charging Pad: charges standing authorized player's carried FE cell & rejects stranger on PRIVATE
        BlockPos padPos = new BlockPos(3, 2, 3);
        h.setBlock(padPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        pad.placedBy(owner, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            pad.energyHandler(Direction.DOWN).insert(100_000, tx);
            tx.commit();
        }
        // Non-bottom side must NOT expose energy capability
        h.assertTrue(pad.energyHandler(Direction.NORTH) == null && pad.energyHandler(Direction.EAST) == null,
                "Charging Pad only accepts connections on BOTTOM");
        ItemStack bayCell = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
        pad.setItem(0, bayCell);
        pad.serverTick();
        h.assertTrue(PortableEnergyCellItem.energy(pad.getItem(0)) > 0, "Charging Pad GUI bay must charge FE item");

        // 3. Matter Void: destroys Items & Fluids respecting Whitelist & Redstone
        BlockPos voidPos = new BlockPos(5, 2, 4);
        h.setBlock(voidPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mv = h.getBlockEntity(voidPos, MatterVoidBlockEntity.class);
        mv.placedBy(owner, ItemStack.EMPTY);
        mv.setPaused(false);
        mv.configureFilter(true, List.of(Identifier.withDefaultNamespace("dirt"), Identifier.withDefaultNamespace("water")), "");
        try (var tx = Transaction.openRoot()) {
            var ih = mv.itemHandler(Direction.UP);
            var fh = mv.fluidHandler(Direction.UP);
            h.assertTrue(ih.insert(0, ItemResource.of(Items.DIAMOND), 4, tx) == 0, "Whitelist must reject diamond");
            h.assertTrue(ih.insert(0, ItemResource.of(Items.DIRT), 16, tx) == 16, "Whitelist must void dirt");
            h.assertTrue(fh.insert(0, FluidResource.of(Fluids.LAVA), 1000, tx) == 0, "Whitelist must reject lava");
            h.assertTrue(fh.insert(0, FluidResource.of(Fluids.WATER), 1000, tx) == 1000, "Whitelist must void water");
            tx.commit();
        }
        h.assertTrue(mv.voidedCount() == 1016L, "Expected 1016 total voided units, got " + mv.voidedCount());

        h.succeed();
    }

    /** Area A Audit Regressions: A01, A02, A04, A05, A06, A07, A08, A09 + B-P0-03. */
    private static void auditAPipesAutoEjectAndSmelting(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "AuditAliceA");
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "AuditBobA");

        // --- A01 + B-P0-03: PRIVATE Bin & PRIVATE Sinter auto-eject MUST NOT leak to Bob's PUBLIC Valve/Chest/Void ---
        BlockPos privBinPos = new BlockPos(1, 2, 1);
        BlockPos bobValvePos = new BlockPos(2, 2, 1);
        BlockPos bobPipePos = new BlockPos(3, 2, 1);
        BlockPos bobChestPos = new BlockPos(4, 2, 1);
        BlockPos bobVoidPos = new BlockPos(1, 3, 1); // UP of privBin
        h.setBlock(privBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(bobValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.setBlock(bobPipePos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(bobChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(bobVoidPos, ModContent.MATTER_VOID.get().defaultBlockState());

        var privBin = h.getBlockEntity(privBinPos, StorageBinBlockEntity.class);
        var bobValve = h.getBlockEntity(bobValvePos, PipeValveBlockEntity.class);
        var bobPipe = h.getBlockEntity(bobPipePos, TransportPipeBlockEntity.class);
        var bobVoid = h.getBlockEntity(bobVoidPos, MatterVoidBlockEntity.class);
        privBin.placedBy(alice, ItemStack.EMPTY);
        privBin.setSecurityMode(alice, SecurityMode.PRIVATE);
        bobValve.placedBy(bob, ItemStack.EMPTY);
        bobValve.setSecurityMode(bob, SecurityMode.PUBLIC);
        bobPipe.placedBy(bob);
        bobPipe.setSecurityMode(bob, SecurityMode.PUBLIC);
        bobVoid.placedBy(bob, ItemStack.EMPTY);
        bobVoid.setSecurityMode(bob, SecurityMode.PUBLIC);
        bobVoid.setPaused(false);

        try (var tx = Transaction.openRoot()) {
            privBin.insertInternal(ItemResource.of(Items.IRON_INGOT), 64, tx);
            tx.commit();
        }
        // EAST = LEFT when facing NORTH; UP = TOP
        privBin.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT);
        privBin.setSideMode(MachinePortMode.Side.TOP, StorageBinSideMode.AUTO_EJECT);
        for (int t = 0; t < 20; t++) privBin.serverTick();
        var bobChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(bobChestPos));
        h.assertTrue(privBin.storedCount() == 64 && countChest(bobChest) == 0 && bobVoid.voidedCount() == 0L,
                "A01/B-P0-03: PRIVATE Bin must NEVER auto-eject into Bob's PUBLIC Valve/Pipe/Chest or PUBLIC Void! bin="
                        + privBin.storedCount() + " chest=" + countChest(bobChest) + " void=" + bobVoid.voidedCount());

        // Matching PRIVATE Alice Pipe + PRIVATE Alice Bin MUST receive Alice's PRIVATE Sinter auto-eject!
        BlockPos aliceSinterPos = new BlockPos(1, 2, 3);
        BlockPos alicePipePos = new BlockPos(2, 2, 3);
        BlockPos aliceDstBinPos = new BlockPos(3, 2, 3);
        h.setBlock(aliceSinterPos, ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get().defaultBlockState()
                .setValue(MachineBlock.FACING, Direction.NORTH));
        h.setBlock(alicePipePos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(aliceDstBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        var aliceSinter = h.getBlockEntity(aliceSinterPos, MachineBlockEntity.class);
        var alicePipe = h.getBlockEntity(alicePipePos, TransportPipeBlockEntity.class);
        var aliceDstBin = h.getBlockEntity(aliceDstBinPos, StorageBinBlockEntity.class);
        aliceSinter.placedBy(alice, ItemStack.EMPTY);
        aliceSinter.setSecurityMode(alice, SecurityMode.PRIVATE);
        alicePipe.placedBy(alice);
        alicePipe.setSecurityMode(alice, SecurityMode.PRIVATE);
        aliceDstBin.placedBy(alice, ItemStack.EMPTY);
        aliceDstBin.setSecurityMode(alice, SecurityMode.PRIVATE);
        aliceSinter.toggleAutomation();
        aliceSinter.toggleAutoEject();
        for (int tries = 0; tries < 16 && aliceSinter.portMode(MachinePortMode.Side.LEFT) != MachinePortMode.ITEM_OUTPUT; tries++) {
            aliceSinter.cyclePort(MachinePortMode.Side.LEFT); // EAST when facing NORTH
        }
        h.assertTrue(aliceSinter.portMode(MachinePortMode.Side.LEFT) == MachinePortMode.ITEM_OUTPUT,
                "Sinter LEFT port must switch to ITEM_OUTPUT");
        aliceSinter.setItem(1, new ItemStack(Items.IRON_INGOT, 8));
        aliceSinter.serverTick();
        h.assertTrue(aliceSinter.getItem(1).isEmpty() && aliceDstBin.storedCount() == 8,
                "A01: PRIVATE Sinter must auto-eject through matching PRIVATE Pipe into matching PRIVATE Bin! dst=" + aliceDstBin.storedCount());

        // --- A02: Full Bin with Void Overflow + looped return pipe MUST NOT self-void! ---
        BlockPos loopBinPos = new BlockPos(5, 2, 1);
        BlockPos lp1 = new BlockPos(6, 2, 1);
        BlockPos lp2 = new BlockPos(6, 3, 1);
        BlockPos lp3 = new BlockPos(5, 3, 1);
        h.setBlock(loopBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(lp1, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(lp2, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(lp3, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        var loopBin = h.getBlockEntity(loopBinPos, StorageBinBlockEntity.class);
        var lp1Be = h.getBlockEntity(lp1, TransportPipeBlockEntity.class);
        var lp2Be = h.getBlockEntity(lp2, TransportPipeBlockEntity.class);
        var lp3Be = h.getBlockEntity(lp3, TransportPipeBlockEntity.class);
        loopBin.placedBy(alice, ItemStack.EMPTY);
        lp1Be.placedBy(alice);
        lp2Be.placedBy(alice);
        lp3Be.placedBy(alice);
        try (var tx = Transaction.openRoot()) {
            loopBin.insertInternal(ItemResource.of(Items.COBBLESTONE), 4096, tx);
            tx.commit();
        }
        loopBin.toggleVoidOverflow();
        loopBin.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT); // EAST
        loopBin.setSideMode(MachinePortMode.Side.TOP, StorageBinSideMode.INPUT_OUTPUT); // UP
        for (int t = 0; t < 15; t++) loopBin.serverTick();
        h.assertTrue(loopBin.storedCount() == 4096,
                "A02: Self-looped full Bin with Void Overflow must NEVER self-void! count=" + loopBin.storedCount());

        // --- A04: Loaded double chest (properly facing into each other, 54 slots) is chunk-safe; unloaded partner stays unloaded ---
        BlockPos dcL = new BlockPos(1, 2, 5);
        BlockPos dcR = new BlockPos(2, 2, 5);
        h.setBlock(dcL, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.LEFT));
        h.setBlock(dcR, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.RIGHT));
        h.assertTrue(ChestBlock.getConnectedDirection(level.getBlockState(h.absolutePos(dcL))) == Direction.EAST
                        && ChestBlock.getConnectedDirection(level.getBlockState(h.absolutePos(dcR))) == Direction.WEST,
                "A04: Double chest halves must face into each other");
        var dcCap = level.getCapability(Capabilities.Item.BLOCK, h.absolutePos(dcL), Direction.UP);
        h.assertTrue(dcCap != null && dcCap.size() == 54,
                "A04: Combined double chest must expose 54 slots, got " + (dcCap == null ? -1 : dcCap.size()));
        h.assertTrue(PipeNetwork.isExternalBlockChunkSafe(level, h.absolutePos(dcL)),
                "A04: Loaded double chest must report chunk-safe");

        // Isolated chunk-boundary half-loaded double chest: partner at x=16 in unloaded chunk (a04Cx+1) MUST stay unloaded!
        int a04Cx = 7810, a04Cz = 6810;
        h.assertTrue(level.getChunkSource().getChunkNow(a04Cx, a04Cz) == null
                        && level.getChunkSource().getChunkNow(a04Cx + 1, a04Cz) == null,
                "A04: Isolated boundary chunks must start unloaded");
        level.getChunk(a04Cx, a04Cz);
        BlockPos edgeLeft = new BlockPos(a04Cx * 16 + 15, 64, a04Cz * 16 + 8);
        BlockPos edgePipe = edgeLeft.west();
        level.setBlock(edgeLeft, Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.LEFT), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        level.setBlock(edgePipe, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        h.assertFalse(PipeNetwork.isExternalBlockChunkSafe(level, edgeLeft),
                "A04: Half-loaded double chest on chunk edge must report unsafe");
        TransportPipeBlock.refreshPipe(level, edgePipe);
        if (level.getBlockEntity(edgePipe) instanceof TransportPipeBlockEntity edgePipeBe) {
            edgePipeBe.setSideOverride(Direction.EAST, PipeSideOverride.EXTRACT);
            edgePipeBe.serverTick();
        }
        h.assertTrue(level.getChunkSource().getChunkNow(a04Cx + 1, a04Cz) == null,
                "A04: Pipe arm query and routing against half-loaded double chest MUST NOT load partner chunk!");

        // --- A05: Direct Pipe Valve push distributes fairly across [full, A, B] without cursor shift on abort ---
        BlockPos rrValvePos = new BlockPos(4, 2, 4);
        BlockPos rrHubPos = new BlockPos(5, 2, 4);
        BlockPos rrFullPos = new BlockPos(5, 2, 3); // NORTH (first in Direction order among N/S/E)
        BlockPos rrAPos = new BlockPos(5, 2, 5);    // SOUTH
        BlockPos rrBPos = new BlockPos(6, 2, 4);    // EAST
        h.setBlock(rrValvePos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        h.setBlock(rrHubPos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(rrFullPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(rrAPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(rrBPos, Blocks.CHEST.defaultBlockState());
        var rrValve = h.getBlockEntity(rrValvePos, PipeValveBlockEntity.class);
        var rrHub = h.getBlockEntity(rrHubPos, TransportPipeBlockEntity.class);
        rrValve.placedBy(alice, ItemStack.EMPTY);
        rrHub.placedBy(alice);
        var rrFull = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(rrFullPos));
        var rrA = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(rrAPos));
        var rrB = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(rrBPos));
        for (int s = 0; s < rrFull.getContainerSize(); s++) rrFull.setItem(s, new ItemStack(Items.STONE, 64));

        var valveIn = level.getCapability(Capabilities.Item.BLOCK, h.absolutePos(rrValvePos), Direction.WEST);
        h.assertTrue(valveIn != null, "Valve WEST item capability must exist");
        for (int k = 0; k < 4; k++) {
            // Aborted push between real pushes must NOT shift round-robin cursor!
            try (var aborted = Transaction.openRoot()) {
                valveIn.insert(0, ItemResource.of(Items.APPLE), 1, aborted);
            }
            try (var tx = Transaction.openRoot()) {
                int pushed = valveIn.insert(0, ItemResource.of(Items.APPLE), 1, tx);
                h.assertTrue(pushed == 1, "A05: Valve push #" + k + " must succeed");
                tx.commit();
            }
        }
        h.assertTrue(countChest(rrA) == 2 && countChest(rrB) == 2,
                "A05: Direct Valve push across [full, A, B] must alternate fairly (2/2), got A=" + countChest(rrA) + " B=" + countChest(rrB));

        // --- A06: PrimalCellUpgradeRecipe accepts single empty cell, rejects filled cells AND count>1 stacked empty cells ---
        ItemStack violetCrystal = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
                Identifier.fromNamespaceAndPath("rematter", "violet_matrix_crystal")));
        ItemStack emptyPrimal = new ItemStack(PrimalContent.PRIMAL_CELL_16K.get());
        var emptyPrimalInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.ENDER_CONDUCTOR.get()), emptyPrimal, new ItemStack(ModContent.ENDER_CONDUCTOR.get()),
                ItemStack.EMPTY, violetCrystal, ItemStack.EMPTY));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, emptyPrimalInput, level)
                        .map(r -> r.value() instanceof PrimalCellUpgradeRecipe).orElse(false),
                "A06: Single empty Primal Cell 16k must match PrimalCellUpgradeRecipe for 64k");

        final ItemStack filledPrimal = new ItemStack(PrimalContent.PRIMAL_CELL_16K.get());
        try (var tx = Transaction.openRoot()) {
            long credited = PrimalCells.credit(new PrimalCells.Journal(() -> filledPrimal), 1_000L, tx);
            h.assertTrue(credited == 1_000L, "Primal Cell credit must succeed");
            tx.commit();
        }
        var filledPrimalInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.ENDER_CONDUCTOR.get()), filledPrimal, new ItemStack(ModContent.ENDER_CONDUCTOR.get()),
                ItemStack.EMPTY, violetCrystal, ItemStack.EMPTY));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, filledPrimalInput, level).isEmpty(),
                "A06: Filled Primal Cell must be rejected by PrimalCellUpgradeRecipe");
        ItemStack stackedEmpty = new ItemStack(PrimalContent.PRIMAL_CELL_16K.get(), 2);
        var stackedPrimalInput = CraftingInput.of(3, 3, List.of(
                ItemStack.EMPTY, new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), ItemStack.EMPTY,
                new ItemStack(ModContent.ENDER_CONDUCTOR.get()), stackedEmpty, new ItemStack(ModContent.ENDER_CONDUCTOR.get()),
                ItemStack.EMPTY, violetCrystal, ItemStack.EMPTY));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, stackedPrimalInput, level).isEmpty(),
                "A06: Stacked count>1 Primal Cell must be rejected by PrimalCellUpgradeRecipe");

        // --- A07: Paid FE conservation when buffer recharged to capacity, work interrupted, saved/reloaded, then resumed ---
        BlockPos feSinterPos = new BlockPos(3, 2, 5);
        h.setBlock(feSinterPos, ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get().defaultBlockState());
        var feSinter = h.getBlockEntity(feSinterPos, MachineBlockEntity.class);
        feSinter.placedBy(alice, ItemStack.EMPTY);
        feSinter.setEnergySilent(64_000);
        feSinter.setItem(0, new ItemStack(Items.RAW_IRON, 1));
        for (int t = 0; t < 50; t++) feSinter.serverTick();
        long afterHalf = feSinter.energy().getAmountAsLong();
        h.assertTrue(afterHalf == 64_000L - 800L, "A07: Expected 800 FE spent after 50/100 smelting ticks, got " + (64_000L - afterHalf));
        // Recharge buffer back to full 64,000 FE (+800 FE externally supplied)
        feSinter.setEnergySilent(64_000);
        // Remove input -> triggers refundWorkEnergy() while buffer is already 64,000!
        feSinter.setItem(0, ItemStack.EMPTY);
        feSinter.serverTick();
        h.assertTrue(feSinter.energy().getAmountAsLong() == 64_000L && feSinter.refundedWorkEnergy() == 800L,
                "A07: Overflow refund must persist in refundedWorkEnergy (800), got buf=" + feSinter.energy().getAmountAsLong() + " ref=" + feSinter.refundedWorkEnergy());
        // Verify NBT save & reload preserves refundedWorkEnergy verbatim
        CompoundTag savedFe = feSinter.saveCustomOnly(level.registryAccess());
        BlockPos feReloadPos = new BlockPos(3, 3, 5);
        h.setBlock(feReloadPos, ModContent.MACHINES.get(MachineKind.SINTER_FURNACE).get().defaultBlockState());
        var feReload = h.getBlockEntity(feReloadPos, MachineBlockEntity.class);
        feReload.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), savedFe));
        h.assertTrue(feReload.energy().getAmountAsLong() == 64_000L && feReload.refundedWorkEnergy() == 800L,
                "A07: Reloaded machine must retain 64,000 buffer + 800 refundedWorkEnergy");
        // Smelt 1 raw_iron (1,600 FE) with NO external charger -> draws 800 from refund + 800 from buffer -> 63,200 remaining!
        feReload.setItem(0, new ItemStack(Items.RAW_IRON, 1));
        for (int t = 0; t < 110; t++) feReload.serverTick();
        h.assertTrue(feReload.getItem(1).is(Items.IRON_INGOT)
                        && feReload.refundedWorkEnergy() == 0L
                        && feReload.energy().getAmountAsLong() == 63_200L,
                "A07: Exact 100% FE conservation expected (63,200 remaining, 0 refund), got buf="
                        + feReload.energy().getAmountAsLong() + " ref=" + feReload.refundedWorkEnergy());

        // --- A08 + B-P1-09: StorageBinUpgradeRecipe rejects stack count > 1, empty {} item tag, and > 4 KiB item tag ---
        ItemStack stackedBin = new ItemStack(ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get(), 2);
        var stackedBinCraft = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.RHEVON_INGOT.get()),
                new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()), stackedBin, new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()),
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.CONTROL_CIRCUIT.get()), new ItemStack(ModContent.RHEVON_INGOT.get())));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, stackedBinCraft, level).isEmpty(),
                "A08: Stacked Storage Bin count>1 must be rejected by StorageBinUpgradeRecipe");

        ItemStack emptyItemBin = new ItemStack(ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get());
        CompoundTag badBinTag = new CompoundTag();
        badBinTag.putInt("schema", StorageBinBlockEntity.SCHEMA);
        badBinTag.put("item", new CompoundTag());
        badBinTag.putInt("count", 1);
        emptyItemBin.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.STORAGE_BIN_ENTITY.get(), badBinTag));
        var badBinCraft = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.RHEVON_INGOT.get()),
                new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()), emptyItemBin, new ItemStack(ModContent.ITEM_PIPES.get(PipeTier.REINFORCED).get()),
                new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.CONTROL_CIRCUIT.get()), new ItemStack(ModContent.RHEVON_INGOT.get())));
        h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, badBinCraft, level).isEmpty(),
                "A08: Storage Bin with empty {} item compound must be rejected");

        // Direct validatePortableTag (registries == null AND non-null) checks for A08, B-P1-09, B-P2-04, B-P0-04
        h.assertFalse(StorageBinBlockEntity.validatePortableTag(badBinTag, StorageBinTier.BASIC, StorageBinTier.REINFORCED.capacity(), null),
                "A08: Empty {} item compound must fail validatePortableTag even without registries");
        CompoundTag bigItem = new CompoundTag();
        bigItem.putString("id", "minecraft:cobblestone");
        CompoundTag bigComp = new CompoundTag();
        bigComp.putString("blob", "A".repeat(4_500));
        bigItem.put("components", bigComp);
        CompoundTag overItemTag = new CompoundTag();
        overItemTag.putInt("schema", StorageBinBlockEntity.SCHEMA);
        overItemTag.put("item", bigItem);
        overItemTag.putInt("count", 1);
        h.assertFalse(StorageBinBlockEntity.validatePortableTag(overItemTag, StorageBinTier.BASIC, StorageBinTier.REINFORCED.capacity(), null),
                "B-P1-09: >4 KiB item compound must fail validatePortableTag even under 8 KiB total cap");
        CompoundTag pulseBinTag = new CompoundTag();
        pulseBinTag.putInt("schema", StorageBinBlockEntity.SCHEMA);
        pulseBinTag.putString("redstone_mode", "pulse");
        h.assertFalse(StorageBinBlockEntity.validatePortableTag(pulseBinTag, StorageBinTier.BASIC, StorageBinTier.REINFORCED.capacity(), null),
                "B-P2-04: PULSE redstone must fail validatePortableTag");
        CompoundTag ownerlessPrivBinTag = new CompoundTag();
        ownerlessPrivBinTag.putInt("schema", StorageBinBlockEntity.SCHEMA);
        ownerlessPrivBinTag.putString("security", "private");
        h.assertFalse(StorageBinBlockEntity.validatePortableTag(ownerlessPrivBinTag, StorageBinTier.BASIC, StorageBinTier.REINFORCED.capacity(), null),
                "B-P0-04: Ownerless PRIVATE must fail validatePortableTag");

        // --- A09: Invalid preparation catalogue blocks Vanilla SMELTING fallback & reports preparation_catalogue_invalid ---
        try {
            Field cacheField = PreparationRecipes.class.getDeclaredField("SERVER_CACHE");
            cacheField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<RecipeMap, PreparationRecipes.Catalogue> cache = (Map<RecipeMap, PreparationRecipes.Catalogue>) cacheField.get(null);
            RecipeMap rm = level.getServer().getRecipeManager().recipeMap();
            PreparationRecipes.Catalogue original = PreparationRecipes.serverCatalogue(level);
            synchronized (cache) {
                cache.put(rm, new PreparationRecipes.Catalogue(List.of(), false));
            }
            try {
                feReload.setItem(1, ItemStack.EMPTY);
                feReload.setItem(0, ItemStack.EMPTY);
                h.assertFalse(feReload.canPlaceItem(0, new ItemStack(Items.RAW_IRON)),
                        "A09: Invalid preparation catalogue must reject smelting input via canPlaceItem");
                feReload.setItem(0, new ItemStack(Items.RAW_IRON, 1));
                feReload.serverTick();
                var snap = feReload.snapshot(alice, 0);
                h.assertTrue("preparation_catalogue_invalid".equals(snap.status()) && snap.preview().equals(MachineSnapshot.Preview.EMPTY),
                        "A09: Invalid catalogue must report preparation_catalogue_invalid with EMPTY preview, got status=" + snap.status());
            } finally {
                synchronized (cache) {
                    cache.put(rm, original);
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }

        h.succeed();
    }

    /** Area A Audit Regression A03: Real game-tick window enforcement for Basic Item Pipes (4 items / 20 ticks, push & pull, across neighbor updates). */
    private static void auditA03ItemPipeRealTickWindow(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "AuditAliceA03");

        // Lane 1 (Push): Basic Storage Bin (AUTO_EJECT EAST) -> Basic Item Pipe -> Chest 1
        BlockPos binPos = new BlockPos(1, 2, 1);
        BlockPos pushPipePos = new BlockPos(2, 2, 1);
        BlockPos pushDstPos = new BlockPos(3, 2, 1);
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(pushPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(pushDstPos, Blocks.CHEST.defaultBlockState());
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        var pushPipe = h.getBlockEntity(pushPipePos, TransportPipeBlockEntity.class);
        bin.placedBy(alice, ItemStack.EMPTY);
        pushPipe.placedBy(alice);
        try (var tx = Transaction.openRoot()) {
            bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 256, tx);
            tx.commit();
        }
        bin.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT);

        // Lane 2 (Pull): Chest 2 -> Basic Item Pipe (EXTRACT WEST) -> Chest 3
        BlockPos pullSrcPos = new BlockPos(1, 2, 3);
        BlockPos pullPipePos = new BlockPos(2, 2, 3);
        BlockPos pullDstPos = new BlockPos(3, 2, 3);
        h.setBlock(pullSrcPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(pullPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(pullDstPos, Blocks.CHEST.defaultBlockState());
        var pullSrc = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(pullSrcPos));
        var pullPipe = h.getBlockEntity(pullPipePos, TransportPipeBlockEntity.class);
        pullPipe.placedBy(alice);
        pullPipe.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        pullSrc.setItem(0, new ItemStack(Items.STONE, 64));

        // Tick 4: Trigger neighbor block update beside BOTH pipes mid-window — MUST NOT reset 20-tick window!
        h.runAtTickTime(4, () -> {
            h.setBlock(new BlockPos(2, 3, 1), Blocks.STONE.defaultBlockState());
            h.setBlock(new BlockPos(2, 3, 3), Blocks.STONE.defaultBlockState());
            h.setBlock(new BlockPos(2, 3, 1), Blocks.AIR.defaultBlockState());
            h.setBlock(new BlockPos(2, 3, 3), Blocks.AIR.defaultBlockState());
        });

        // Tick 15: Still inside first 20-tick window -> strictly <= 4 items moved in BOTH push and pull lanes!
        h.runAtTickTime(15, () -> {
            var pushDst = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(pushDstPos));
            var pullDst = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(pullDstPos));
            h.assertTrue(countChest(pushDst) == 4,
                    "A03: Basic Item Pipe push lane must cap at 4 items during first 20t window, got " + countChest(pushDst));
            h.assertTrue(countChest(pullDst) == 4,
                    "A03: Basic Item Pipe pull lane must cap at 4 items during first 20t window, got " + countChest(pullDst));
        });

        // Tick 26: Second 20-tick window has opened -> exact 8 items in BOTH lanes!
        h.runAtTickTime(26, () -> {
            var pushDst = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(pushDstPos));
            var pullDst = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(pullDstPos));
            h.assertTrue(countChest(pushDst) == 8,
                    "A03: Basic Item Pipe push lane must reach 8 items in second 20t window, got " + countChest(pushDst));
            h.assertTrue(countChest(pullDst) == 8,
                    "A03: Basic Item Pipe pull lane must reach 8 items in second 20t window, got " + countChest(pullDst));
            h.succeed();
        });
    }

    /** Area B Audit Regressions: P0-01, P0-02, P0-04, P0-09, P1-01, P1-06, P1-07, P1-10, P1-11, P2-02, P2-03, P2-04, P2-06. */
    private static void auditBSecurityHoppersMenusAndMonitors(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "AuditAliceB");
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "AuditBobB");

        // --- B-P0-01: Front left-click reach check rejects out-of-reach extraction ---
        BlockPos binPos = new BlockPos(2, 2, 2);
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        bin.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 128, tx);
            tx.commit();
        }
        alice.setPos(Vec3.atCenterOf(h.absolutePos(binPos)).add(20.0, 0.0, 0.0));
        var farEvent = new PlayerInteractEvent.LeftClickBlock(alice, h.absolutePos(binPos), Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(farEvent);
        h.assertFalse(farEvent.isCanceled(), "B-P0-01: Out-of-reach left click must NOT cancel or extract");
        h.assertTrue(bin.storedCount() == 128, "B-P0-01: Out-of-reach left click must leave count=128");

        alice.setPos(Vec3.atCenterOf(h.absolutePos(binPos)).add(0.0, 0.0, -1.5));
        aimAt(alice, new Vec3(h.absolutePos(binPos).getX() + 0.5, h.absolutePos(binPos).getY() + 0.5, h.absolutePos(binPos).getZ()));
        alice.setShiftKeyDown(true);
        var nearEvent = new PlayerInteractEvent.LeftClickBlock(alice, h.absolutePos(binPos), Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(nearEvent);
        alice.setShiftKeyDown(false);
        h.assertTrue(nearEvent.isCanceled() && bin.storedCount() == 64,
                "B-P0-01: In-reach Survival Sneak+Left-Click on display must extract 1 stack cleanly, left=" + bin.storedCount());

        // --- B-P1-01: Empty-hand double-right-click deposits remaining stacks; wrong held item does NOT ---
        alice.getInventory().clearContent();
        alice.getInventory().setSelectedSlot(0);
        alice.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 16));
        alice.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 32));
        alice.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 4));
        h.assertTrue(bin.insertFromPlayerHand(alice, InteractionHand.MAIN_HAND), "First click deposits hand stack");
        h.assertTrue(alice.getInventory().getItem(0).isEmpty() && bin.storedCount() == 80, "Hand now empty, bin=80");
        // Immediate second empty-hand click triggers double-click deposit-all (slot 1 -> bin = 112)
        h.assertTrue(bin.tryDoubleClickDeposit(alice) && bin.storedCount() == 112 && alice.getInventory().getItem(1).isEmpty(),
                "B-P1-01: Second empty-hand click within window must deposit remaining cobblestone stacks, bin=" + bin.storedCount());
        // Now deposit 1 more stack to open window, then click with unrelated Diamond -> MUST NOT deposit slot 1!
        alice.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 4));
        alice.getInventory().setItem(1, new ItemStack(Items.COBBLESTONE, 8));
        h.assertTrue(bin.insertFromPlayerHand(alice, InteractionHand.MAIN_HAND), "Open new window");
        alice.getInventory().setItem(0, new ItemStack(Items.DIAMOND, 1));
        h.assertFalse(bin.insertFromPlayerHand(alice, InteractionHand.MAIN_HAND), "Wrong held item must fail insert");
        h.assertTrue(alice.getInventory().getItem(1).getCount() == 8,
                "B-P1-01: Clicking with unrelated item must NOT deposit matching stacks from inventory");

        // --- B-P0-02 + B-P2-03: Vanilla Hoppers blocked on PRIVATE Pump/Pad & respect charge state on PUBLIC Pad ---
        BlockPos pumpPos = new BlockPos(4, 3, 2);
        BlockPos pumpHopPos = new BlockPos(4, 2, 2);
        h.setBlock(pumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        h.setBlock(pumpHopPos, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
        var pump = h.getBlockEntity(pumpPos, FluidPumpBlockEntity.class);
        var pumpHop = (HopperBlockEntity) level.getBlockEntity(h.absolutePos(pumpHopPos));
        pump.placedBy(alice, ItemStack.EMPTY);
        pump.setSecurityMode(alice, SecurityMode.PRIVATE);
        pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 2));
        for (int t = 0; t < 20; t++) {
            HopperBlockEntity.pushItemsTick(level, h.absolutePos(pumpHopPos), level.getBlockState(h.absolutePos(pumpHopPos)), pumpHop);
        }
        h.assertTrue(pump.getItem(FluidPumpBlockEntity.SLOT_SPEED).getCount() == 2 && pumpHop.isEmpty(),
                "B-P0-02: Vanilla Hopper under Fluid Pump must NEVER extract upgrade slots");

        BlockPos padPos = new BlockPos(5, 3, 2);
        BlockPos padHopBelowPos = new BlockPos(5, 2, 2);
        h.setBlock(padPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        h.setBlock(padHopBelowPos, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        var padHopBelow = (HopperBlockEntity) level.getBlockEntity(h.absolutePos(padHopBelowPos));
        pad.placedBy(alice, ItemStack.EMPTY);
        pad.setSecurityMode(alice, SecurityMode.PRIVATE);
        ItemStack uncharged = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
        pad.setItem(0, uncharged);
        for (int t = 0; t < 20; t++) {
            HopperBlockEntity.pushItemsTick(level, h.absolutePos(padHopBelowPos), level.getBlockState(h.absolutePos(padHopBelowPos)), padHopBelow);
        }
        h.assertTrue(!pad.getItem(0).isEmpty() && padHopBelow.isEmpty(),
                "B-P0-02: Vanilla Hopper under PRIVATE Charging Pad must NEVER extract item");

        // Switch Pad to PUBLIC: still refuses extracting UNCHARGED item AND refuses inserting ALREADY-FULL item (B-P2-03)!
        pad.setSecurityMode(alice, SecurityMode.PUBLIC);
        for (int t = 0; t < 10; t++) {
            HopperBlockEntity.pushItemsTick(level, h.absolutePos(padHopBelowPos), level.getBlockState(h.absolutePos(padHopBelowPos)), padHopBelow);
        }
        h.assertTrue(!pad.getItem(0).isEmpty() && padHopBelow.isEmpty(),
                "B-P2-03: Hopper under PUBLIC Pad must NOT extract uncharged cell");
        ItemStack fullCell = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
        PortableEnergyCellItem.setEnergy(fullCell, PortableEnergyCellItem.capacity(fullCell));
        h.assertFalse(pad.canPlaceItemThroughFace(1, fullCell, Direction.DOWN),
                "B-P2-03: Charging Pad must reject already-full FE item in charging bay");
        // Fully charge slot 0 -> now Hopper extracts it cleanly!
        PortableEnergyCellItem.setEnergy(pad.getItem(0), PortableEnergyCellItem.capacity(pad.getItem(0)));
        for (int t = 0; t < 16; t++) {
            HopperBlockEntity.pushItemsTick(level, h.absolutePos(padHopBelowPos), level.getBlockState(h.absolutePos(padHopBelowPos)), padHopBelow);
        }
        h.assertTrue(pad.getItem(0).isEmpty() && !padHopBelow.isEmpty(),
                "B-P0-02/P2-03: Hopper under PUBLIC Pad must extract once item is fully charged");

        // --- B-P2-02: Standing check on Charging Pad (airborne vs grounded) ---
        try (var tx = Transaction.openRoot()) {
            pad.energyHandler(Direction.DOWN).insert(100_000, tx);
            tx.commit();
        }
        alice.getInventory().clearContent();
        alice.getInventory().setItem(0, new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get()));
        // Hovering in air (onGround=false, y = padY + 0.8) -> 0 FE
        alice.setPos(h.absolutePos(padPos).getX() + 0.5, h.absolutePos(padPos).getY() + 0.8, h.absolutePos(padPos).getZ() + 0.5);
        alice.setOnGround(false);
        level.addFreshEntity(alice);
        pad.serverTick();
        h.assertTrue(PortableEnergyCellItem.energy(alice.getInventory().getItem(0)) == 0,
                "B-P2-02: Airborne player above Charging Pad must NOT charge");
        // Grounded directly on 4px deck (y = padY + 0.25, onGround=true) -> charges!
        alice.setPos(h.absolutePos(padPos).getX() + 0.5, h.absolutePos(padPos).getY() + 0.25, h.absolutePos(padPos).getZ() + 0.5);
        alice.setOnGround(true);
        pad.serverTick();
        h.assertTrue(PortableEnergyCellItem.energy(alice.getInventory().getItem(0)) > 0,
                "B-P2-02: Grounded player on Charging Pad deck must charge wirelessly");
        alice.discard();

        // --- B-P0-04 + B-P0-09 + B-P2-04: Ownerless PRIVATE & unknown schema/pulse locking ---
        BlockPos corruptPumpPos = new BlockPos(1, 2, 4);
        BlockPos corruptPadPos = new BlockPos(2, 2, 4);
        BlockPos corruptVoidPos = new BlockPos(3, 2, 4);
        BlockPos corruptPipePos = new BlockPos(4, 2, 4);
        h.setBlock(corruptPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        h.setBlock(corruptPadPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        h.setBlock(corruptVoidPos, ModContent.MATTER_VOID.get().defaultBlockState());
        h.setBlock(corruptPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        var cPump = h.getBlockEntity(corruptPumpPos, FluidPumpBlockEntity.class);
        var cPad = h.getBlockEntity(corruptPadPos, ChargingPadBlockEntity.class);
        var cVoid = h.getBlockEntity(corruptVoidPos, MatterVoidBlockEntity.class);
        var cPipe = h.getBlockEntity(corruptPipePos, TransportPipeBlockEntity.class);

        // Unowned devices refuse direct setSecurityMode(PRIVATE) without owner
        h.assertFalse(cPump.setSecurityMode(alice, SecurityMode.PRIVATE), "B-P0-04: Unowned Pump must reject PRIVATE");
        h.assertFalse(cPad.setSecurityMode(alice, SecurityMode.PRIVATE), "B-P0-04: Unowned Pad must reject PRIVATE");
        h.assertFalse(cVoid.setSecurityMode(alice, SecurityMode.PRIVATE), "B-P0-04: Unowned Void must reject PRIVATE");

        // Corrupt ownerless PRIVATE NBT locks cleanly without throwing & preserves raw tag!
        CompoundTag ownerlessPrivNbt = new CompoundTag();
        ownerlessPrivNbt.putInt("schema", 1);
        ownerlessPrivNbt.putString("security", "private");
        ownerlessPrivNbt.putString("extra_future_key", "keep_me");
        cPad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), ownerlessPrivNbt));
        h.assertTrue(cPad.locked() && !cPad.interact(bob) && !cPad.canRemove(bob),
                "B-P0-04/P0-09: Corrupt ownerless PRIVATE Pad must lock and refuse interact/remove");
        h.assertTrue("keep_me".equals(cPad.saveCustomOnly(level.registryAccess()).getStringOr("extra_future_key", "")),
                "B-P0-09: Locked Pad must preserve raw NBT verbatim");

        // PULSE redstone & unknown schema 91 lock cleanly across Pump, Void, Pipe
        CompoundTag pulseNbt = new CompoundTag();
        pulseNbt.putInt("schema", 1);
        pulseNbt.putString("redstone_mode", "pulse");
        cPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), pulseNbt));
        h.assertTrue(cPump.locked(), "B-P2-04: PULSE redstone on Fluid Pump must lock");

        CompoundTag schema91 = new CompoundTag();
        schema91.putInt("schema", 91);
        schema91.putString("future_marker", "v91");
        cVoid.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), schema91));
        cPipe.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), schema91));
        h.assertTrue(cVoid.locked() && cPipe.locked()
                        && "v91".equals(cVoid.saveCustomOnly(level.registryAccess()).getStringOr("future_marker", ""))
                        && "v91".equals(cPipe.saveCustomOnly(level.registryAccess()).getStringOr("future_marker", "")),
                "B-P0-09: Schema 91 Void and Pipe must lock and preserve raw NBT verbatim");

        // --- B-P1-07: MatterVoidBlockEntity rejects invalid filter without wiping active blacklist ---
        BlockPos okVoidPos = new BlockPos(5, 2, 4);
        h.setBlock(okVoidPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var okVoid = h.getBlockEntity(okVoidPos, MatterVoidBlockEntity.class);
        okVoid.placedBy(alice, ItemStack.EMPTY);
        h.assertTrue(okVoid.configureFilter(false, List.of(Identifier.withDefaultNamespace("diamond")), "SafeVoid"),
                "Valid blacklist must apply");
        h.assertFalse(okVoid.configureFilter(false, java.util.Arrays.asList(Identifier.withDefaultNamespace("dirt"), null), "BadVoid"),
                "B-P1-07: Malformed filter list must return false");
        h.assertTrue(okVoid.filterIds().equals(List.of(Identifier.withDefaultNamespace("diamond"))),
                "B-P1-07: Active blacklist must stay completely intact after rejected configureFilter");

        // --- B-P1-06 + B-P2-06: Open StorageBinMenu closes immediately on security revocation & rejects Spectator ---
        bob.setPos(Vec3.atCenterOf(h.absolutePos(binPos)));
        bin.setSecurityMode(alice, SecurityMode.PUBLIC);
        var bobMenu = new StorageBinMenu(7, bob.getInventory(), bin);
        bob.containerMenu = bobMenu;
        bobMenu.broadcastChanges();
        h.assertTrue(bob.containerMenu == bobMenu, "Bob can view PUBLIC bin menu");
        bin.setSecurityMode(alice, SecurityMode.PRIVATE);
        bobMenu.broadcastChanges();
        h.assertTrue(bob.containerMenu != bobMenu, "B-P1-06: Open menu must close immediately when access is revoked");

        alice.setGameMode(GameType.SPECTATOR);
        var specMenu = new StorageBinMenu(8, alice.getInventory(), bin);
        h.assertFalse(specMenu.clickMenuButton(alice, StorageBinMenu.TOGGLE_LOCK),
                "B-P2-06: Spectator must not mutate StorageBinMenu buttons");
        alice.setGameMode(GameType.SURVIVAL);

        // --- B-P1-10: PUBLIC Matter Monitor getUpdateTag suppresses stale cached Bin values immediately on PRIVATE switch ---
        BlockPos monPos = new BlockPos(2, 2, 1); // NORTH, target behind = SOUTH = binPos
        h.setBlock(monPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var monitor = h.getBlockEntity(monPos, MatterMonitorBlockEntity.class);
        monitor.placedBy(alice, ItemStack.EMPTY);
        monitor.setSecurityMode(alice, SecurityMode.PUBLIC);
        bin.setSecurityMode(alice, SecurityMode.PUBLIC);
        monitor.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 25, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.ITEMS, 0, List.of(), monitor.options());
        monitor.refreshTelemetryNow();
        CompoundTag pubTag = monitor.getUpdateTag(level.registryAccess());
        h.assertTrue(pubTag.getLongOr("p", -1L) == bin.storedCount() && pubTag.getBooleanOr("ready", false),
                "PUBLIC Monitor update tag must show live Bin count while Bin is PUBLIC, got p=" + pubTag.getLongOr("p", -1L));
        bin.setSecurityMode(alice, SecurityMode.PRIVATE);
        CompoundTag privTag = monitor.getUpdateTag(level.registryAccess());
        h.assertTrue(!privTag.contains("p") && !privTag.getBooleanOr("ready", true),
                "B-P1-10: PUBLIC Monitor getUpdateTag must suppress cached values immediately when Bin switches to PRIVATE");

        // --- B-P1-11: Creative break emits ZERO drop on unauthorized break, exact 1 drop on authorized break ---
        BlockPos crBinPos = new BlockPos(6, 2, 4);
        h.setBlock(crBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        var crBin = h.getBlockEntity(crBinPos, StorageBinBlockEntity.class);
        crBin.placedBy(alice, ItemStack.EMPTY);
        crBin.setSecurityMode(alice, SecurityMode.PRIVATE);
        try (var tx = Transaction.openRoot()) {
            crBin.insertInternal(ItemResource.of(Items.GOLD_INGOT), 32, tx);
            tx.commit();
        }
        bob.setGameMode(GameType.CREATIVE);
        AABB dropBox = new AABB(h.absolutePos(crBinPos)).inflate(2.0);
        BlockState crState = level.getBlockState(h.absolutePos(crBinPos));
        boolean bobDestroyed = crState.getBlock().onDestroyedByPlayer(crState, level, h.absolutePos(crBinPos), bob, ItemStack.EMPTY, false, Fluids.EMPTY.defaultFluidState());
        h.assertFalse(bobDestroyed, "B-P1-11: Unauthorized Creative break must fail");
        h.assertTrue(level.getEntitiesOfClass(ItemEntity.class, dropBox).isEmpty(),
                "B-P1-11: Denied Creative break must drop ZERO items");
        alice.setGameMode(GameType.CREATIVE);
        boolean aliceDestroyed = crState.getBlock().onDestroyedByPlayer(crState, level, h.absolutePos(crBinPos), alice, ItemStack.EMPTY, false, Fluids.EMPTY.defaultFluidState());
        List<ItemEntity> drops = level.getEntitiesOfClass(ItemEntity.class, dropBox);
        h.assertTrue(aliceDestroyed && drops.size() == 1,
                "B-P1-11: Authorized Creative break of filled Bin must drop exact 1 portable Bin, got " + drops.size());
        drops.forEach(ItemEntity::discard);

        h.succeed();
    }

    /** Area B Audit Regressions: Fluid Pump 2x2 infinite, BreakBlock/EntityPlaceEvent guards, multi-layer Lava Lake bore sealing, and capability revocation. */
    private static void auditBPumpAndLavaLakeHardening(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "AuditAliceB2");

        // --- B-P1-03: 3-in-a-row water, L-shape water, and waterlogged stairs are NOT infinite 2x2 ---
        // 3-in-a-row water at (1..3, 1, 1) with pump at (2, 2, 1) -> MUST drain finite farthest source!
        h.setBlock(new BlockPos(1, 1, 1), Blocks.WATER.defaultBlockState());
        h.setBlock(new BlockPos(2, 1, 1), Blocks.WATER.defaultBlockState());
        h.setBlock(new BlockPos(3, 1, 1), Blocks.WATER.defaultBlockState());
        BlockPos linePumpPos = new BlockPos(2, 2, 1);
        h.setBlock(linePumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var linePump = h.getBlockEntity(linePumpPos, FluidPumpBlockEntity.class);
        linePump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            linePump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        linePump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 4; t++) linePump.serverTick();
        boolean drainedEnd = level.getBlockState(h.absolutePos(new BlockPos(1, 1, 1))).is(Blocks.COBBLESTONE)
                || level.getBlockState(h.absolutePos(new BlockPos(3, 1, 1))).is(Blocks.COBBLESTONE);
        h.assertTrue(linePump.storedFluidAmount() == 1_000L && drainedEnd,
                "B-P1-03: 3-in-a-row water must NOT be treated as infinite 2x2 (must drain an end source -> Cobblestone)");

        // Waterlogged stairs directly below pump -> must NOT pump!
        BlockPos wlStairsPos = new BlockPos(5, 1, 1);
        BlockPos wlPumpPos = new BlockPos(5, 2, 1);
        h.setBlock(wlStairsPos, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.WATERLOGGED, true));
        h.setBlock(wlPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var wlPump = h.getBlockEntity(wlPumpPos, FluidPumpBlockEntity.class);
        wlPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            wlPump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        wlPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 6; t++) wlPump.serverTick();
        h.assertTrue(wlPump.storedFluidAmount() == 0L,
                "B-P1-03: Waterlogged non-LiquidBlock must NEVER be pumped");

        // --- B-P0-05 + B-P0-06: Cancelled BreakBlockEvent AND cancelled EntityPlaceEvent block lava drain with 0 FE spent & 0 mB added ---
        BlockPos lavaPos = new BlockPos(1, 1, 3);
        BlockPos lavaPumpPos = new BlockPos(1, 2, 3);
        h.setBlock(lavaPos, Blocks.LAVA.defaultBlockState());
        h.setBlock(lavaPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var lavaPump = h.getBlockEntity(lavaPumpPos, FluidPumpBlockEntity.class);
        lavaPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            lavaPump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        lavaPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        long feBeforeCancel = lavaPump.energyStored();
        h.assertTrue(feBeforeCancel >= 4_000, "Lava pump must have FE loaded before cancel test, got " + feBeforeCancel);
        BlockPos absLavaPos = h.absolutePos(lavaPos);
        Consumer<BreakBlockEvent> cancelLava = evt -> {
            if (evt.getPos().equals(absLavaPos)) evt.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent.class, cancelLava);
        try {
            for (int t = 0; t < 8; t++) lavaPump.serverTick();
            h.assertTrue(level.getFluidState(absLavaPos).isSource()
                            && lavaPump.storedFluidAmount() == 0L
                            && lavaPump.energyStored() == feBeforeCancel,
                    "B-P0-05/P0-06: Cancelled BreakBlockEvent must preserve lava, spend 0 FE, and add 0 mB! fluid="
                            + lavaPump.storedFluidAmount() + " fe=" + lavaPump.energyStored() + " expected=" + feBeforeCancel);
        } finally {
            NeoForge.EVENT_BUS.unregister(cancelLava);
        }
        // Cancelled EntityPlaceEvent when replacing with Cobblestone must ALSO restore lava with 0 FE & 0 mB booked!
        Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> cancelCobble = evt -> {
            if (evt.getPos().equals(absLavaPos)) evt.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent.class, cancelCobble);
        try {
            for (int t = 0; t < 8; t++) lavaPump.serverTick();
            h.assertTrue(level.getFluidState(absLavaPos).isSource()
                            && lavaPump.storedFluidAmount() == 0L
                            && lavaPump.energyStored() == feBeforeCancel,
                    "Cancelled EntityPlaceEvent must preserve lava, spend 0 FE, and add 0 mB!");
        } finally {
            NeoForge.EVENT_BUS.unregister(cancelCobble);
        }
        // Now without cancel listener, lava drains cleanly and places Cobblestone!
        for (int t = 0; t < 6; t++) lavaPump.serverTick();
        h.assertTrue(level.getBlockState(absLavaPos).is(Blocks.COBBLESTONE) && lavaPump.storedFluidAmount() == 1_000L,
                "B-P0-05/P0-06: Once events permit, lava must drain cleanly to Cobblestone");

        // --- B-P1-04 + B-P2-05: Cached fluidHandler & energyHandler immediately revoke on PRIVATE / Redstone OFF ---
        h.assertTrue(lavaPump.fluidHandler(Direction.UP) == null && lavaPump.energyHandler(Direction.UP) == null,
                "FluidPump TOP face is open pump head and must never expose fluid or energy handlers");
        var cachedFluidOut = lavaPump.fluidHandler(Direction.SOUTH);
        var cachedFeIn = lavaPump.energyHandler(Direction.EAST);
        h.assertTrue(cachedFluidOut != null && cachedFeIn != null, "Initial PUBLIC handlers must exist");
        lavaPump.setSecurityMode(alice, SecurityMode.PRIVATE);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedFluidOut.extract(0, FluidResource.of(Fluids.LAVA), 1_000, tx) == 0,
                    "B-P1-04: Cached external fluidHandler must immediately return 0 after switching to PRIVATE");
        }
        lavaPump.setSecurityMode(alice, SecurityMode.PUBLIC);
        lavaPump.setRedstoneMode(RedstoneMode.HIGH); // no signal -> redstone OFF
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedFluidOut.extract(0, FluidResource.of(Fluids.LAVA), 1_000, tx) == 0,
                    "B-P2-05: Cached fluidHandler pull must respect Redstone OFF");
        }
        lavaPump.setRedstoneMode(RedstoneMode.IGNORED);
        lavaPump.setPortMode(MachinePortMode.Side.LEFT, MachinePortMode.DISABLED); // disable EAST port (facing NORTH -> EAST=LEFT)
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cachedFeIn.insert(1_000, tx) == 0,
                    "B-P1-04: Cached energyHandler must immediately return 0 when side port is DISABLED");
        }

        // --- Elevated Multi-Layer Lava Lake: auto-extends intake down through air, drains Layer 1 outer-first keeping bore open, descends to Layer 2, then seals bore with Cobblestone! ---
        // Stone basin walls surrounding a 2x1x2 (2 layers: y=1 and y=2, x=4..5, z=4) lava pool, pump suspended at y=6 above (4,2,4)!
        BlockPos lTopCenter = new BlockPos(4, 2, 4);
        BlockPos lTopOuter = new BlockPos(5, 2, 4);
        BlockPos lBotCenter = new BlockPos(4, 1, 4);
        BlockPos lBotOuter = new BlockPos(5, 1, 4);
        BlockPos highPumpPos = new BlockPos(4, 6, 4);
        // Clear air shaft between y=3..5
        for (int y = 3; y <= 5; y++) h.setBlock(new BlockPos(4, y, 4), Blocks.AIR.defaultBlockState());
        // Containment ring so lava never spills out during test
        for (int x = 3; x <= 6; x++) {
            for (int z = 3; z <= 5; z++) {
                h.setBlock(new BlockPos(x, 0, z), Blocks.STONE.defaultBlockState());
                if (x == 3 || x == 6 || z == 3 || z == 5) {
                    h.setBlock(new BlockPos(x, 1, z), Blocks.STONE.defaultBlockState());
                    h.setBlock(new BlockPos(x, 2, z), Blocks.STONE.defaultBlockState());
                }
            }
        }
        h.setBlock(lBotCenter, Blocks.LAVA.defaultBlockState());
        h.setBlock(lBotOuter, Blocks.LAVA.defaultBlockState());
        h.setBlock(lTopCenter, Blocks.LAVA.defaultBlockState());
        h.setBlock(lTopOuter, Blocks.LAVA.defaultBlockState());
        h.setBlock(highPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var highPump = h.getBlockEntity(highPumpPos, FluidPumpBlockEntity.class);
        highPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            highPump.energyHandler(Direction.EAST).insert(32_000, tx);
            tx.commit();
        }
        highPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));

        // Cycle 1: extracts lTopOuter -> Cobblestone, intakeDepth == 3 (3 air blocks y=5,4,3 down to surface y=2)
        for (int t = 0; t < 4; t++) highPump.serverTick();
        h.assertTrue(highPump.intakeDepth() == 3 && highPump.storedFluidAmount() == 1_000L
                        && level.getBlockState(h.absolutePos(lTopOuter)).is(Blocks.COBBLESTONE)
                        && level.getFluidState(h.absolutePos(lTopCenter)).isSource(),
                "Elevated Lava Pump cycle 1 must reach depth=3 and drain outer top block to Cobblestone! depth="
                        + highPump.intakeDepth() + " amt=" + highPump.storedFluidAmount());
        // Cycle 2: extracts lTopCenter -> kept as AIR (bore open!) because lBotCenter below is still Lava!
        for (int t = 0; t < 4; t++) highPump.serverTick();
        h.assertTrue(highPump.storedFluidAmount() == 2_000L
                        && level.getBlockState(h.absolutePos(lTopCenter)).isAir()
                        && level.getFluidState(h.absolutePos(lBotCenter)).isSource(),
                "Elevated Lava Pump cycle 2 must leave 1x1 vertical bore open (Air) while lava remains below!");
        // Cycle 3: intake automatically descends to depth=4 (4 air blocks y=5..2 down to y=1), drains lBotOuter -> Cobblestone!
        for (int t = 0; t < 4; t++) highPump.serverTick();
        h.assertTrue(highPump.intakeDepth() == 4 && highPump.storedFluidAmount() == 3_000L
                        && level.getBlockState(h.absolutePos(lBotOuter)).is(Blocks.COBBLESTONE),
                "Elevated Lava Pump cycle 3 must extend intake to depth=4 and drain bottom outer block to Cobblestone! depth="
                        + highPump.intakeDepth() + " amt=" + highPump.storedFluidAmount());
        // Cycle 4: extracts final lBotCenter -> seals bottom bore with Cobblestone!
        for (int t = 0; t < 4; t++) highPump.serverTick();
        h.assertTrue(highPump.storedFluidAmount() == 4_000L
                        && level.getBlockState(h.absolutePos(lBotCenter)).is(Blocks.COBBLESTONE),
                "Elevated Lava Pump cycle 4 must drain final lava block and seal bottom bore with Cobblestone! amt="
                        + highPump.storedFluidAmount());

        h.succeed();
    }

    /** Area B Audit Pass 2 Regressions: B2-01..B2-10 end-to-end live server verification. */
    private static void auditBPass2Hardening(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "AuditAliceB3");
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "AuditBobB3");

        // --- B2-01 & B2-02: Strict Fluid Pump tank & Items decoding + Charging Pad Items decoding (with full cell valid!) ---
        BlockPos pumpPos = new BlockPos(1, 2, 1);
        h.setBlock(pumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var pump = h.getBlockEntity(pumpPos, FluidPumpBlockEntity.class);

        // (a) 0-slot tank:{stacks:[]} must lock, survive serverTick() with zero crash, and preserve RAW verbatim
        CompoundTag zeroTank = new CompoundTag();
        zeroTank.putInt("schema", 1);
        CompoundTag t0 = new CompoundTag();
        t0.put("stacks", new ListTag());
        zeroTank.put("tank", t0);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), zeroTank));
        h.assertTrue(pump.locked(), "B2-01: Empty tank.stacks[] must lock Fluid Pump");
        pump.serverTick(); // must NOT throw IndexOutOfBoundsException!
        h.assertTrue(pump.saveCustomOnly(level.registryAccess()).getCompoundOrEmpty("tank").getListOrEmpty("stacks").isEmpty(),
                "B2-01: Locked zero-slot tank NBT must persist verbatim");

        // (b) 2-slot tank.stacks must lock
        CompoundTag twoTank = new CompoundTag();
        twoTank.putInt("schema", 1);
        ListTag twoList = new ListTag();
        twoList.add(new CompoundTag());
        twoList.add(new CompoundTag());
        CompoundTag t2 = new CompoundTag();
        t2.put("stacks", twoList);
        twoTank.put("tank", t2);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), twoTank));
        h.assertTrue(pump.locked(), "B2-01: 2-slot tank.stacks must lock Fluid Pump");

        // (c) Unknown fluid ID must lock
        CompoundTag badFluid = new CompoundTag();
        badFluid.putInt("schema", 1);
        CompoundTag fluidEntry = new CompoundTag();
        fluidEntry.putString("id", "rematter:no_such_fluid");
        fluidEntry.putInt("amount", 1000);
        ListTag badFluidList = new ListTag();
        badFluidList.add(fluidEntry);
        CompoundTag tf = new CompoundTag();
        tf.put("stacks", badFluidList);
        badFluid.put("tank", tf);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badFluid));
        h.assertTrue(pump.locked(), "B2-01: Unknown fluid in tank must lock Fluid Pump");

        // (d) Over-capacity fluid (> 16,000 mB) must lock
        CompoundTag overFluid = new CompoundTag();
        overFluid.putInt("schema", 1);
        CompoundTag overEntry = new CompoundTag();
        overEntry.putString("id", "minecraft:water");
        overEntry.putInt("amount", 99_999);
        ListTag overList = new ListTag();
        overList.add(overEntry);
        CompoundTag to = new CompoundTag();
        to.put("stacks", overList);
        overFluid.put("tank", to);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), overFluid));
        h.assertTrue(pump.locked(), "B2-01: Over-capacity tank fluid must lock Fluid Pump");

        // (e) B2-02: Duplicate slot index in Pump Items must lock & preserve RAW verbatim
        CompoundTag dupSlot = new CompoundTag();
        dupSlot.putInt("schema", 1);
        ListTag dupItems = new ListTag();
        CompoundTag u1 = new CompoundTag();
        u1.putByte("Slot", (byte) 0);
        u1.putString("id", "rematter:speed_upgrade");
        u1.putInt("count", 1);
        CompoundTag u2 = u1.copy();
        dupItems.add(u1);
        dupItems.add(u2);
        dupSlot.put("Items", dupItems);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), dupSlot));
        h.assertTrue(pump.locked() && pump.saveCustomOnly(level.registryAccess()).getListOrEmpty("Items").size() == 2,
                "B2-02: Duplicate slot in Pump Items must lock and preserve both entries verbatim");

        // (e2) B3-01: Out-of-range item counts (-1, 0, 100) must lock (NOT silently decode as 1 via ItemStack.CODEC.orElse(1)!),
        // while explicit valid count (4) and omitted count (default 1) load unlocked with exact counts!
        for (int badCount : new int[]{-1, 0, 100}) {
            CompoundTag badCntTag = new CompoundTag();
            badCntTag.putInt("schema", 1);
            ListTag badCntList = new ListTag();
            CompoundTag bcEntry = new CompoundTag();
            bcEntry.putByte("Slot", (byte) 0);
            bcEntry.putString("id", "rematter:speed_upgrade");
            bcEntry.putInt("count", badCount);
            badCntList.add(bcEntry);
            badCntTag.put("Items", badCntList);
            pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badCntTag));
            h.assertTrue(pump.locked()
                            && pump.saveCustomOnly(level.registryAccess()).getListOrEmpty("Items").getCompoundOrEmpty(0).getIntOr("count", -999) == badCount,
                    "B3-01: Invalid upgrade count=" + badCount + " must lock Pump and preserve raw count verbatim");
        }
        // Valid explicit count=4 + omitted count (implicit 1) in slots 0 and 1 must load unlocked with exact counts!
        CompoundTag goodCntTag = new CompoundTag();
        goodCntTag.putInt("schema", 1);
        ListTag goodCntList = new ListTag();
        CompoundTag gc0 = new CompoundTag();
        gc0.putByte("Slot", (byte) 0);
        gc0.putString("id", "rematter:speed_upgrade");
        gc0.putInt("count", 4);
        CompoundTag gc1 = new CompoundTag();
        gc1.putByte("Slot", (byte) 1);
        gc1.putString("id", "rematter:efficiency_upgrade"); // count omitted -> implicit 1
        goodCntList.add(gc0);
        goodCntList.add(gc1);
        goodCntTag.put("Items", goodCntList);
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), goodCntTag));
        h.assertTrue(!pump.locked() && pump.getItem(0).getCount() == 4 && pump.getItem(1).getCount() == 1,
                "B3-01: Valid count=4 and omitted count must load unlocked with counts 4 and 1, got "
                        + pump.getItem(0).getCount() + "/" + pump.getItem(1).getCount());
        CompoundTag resavedGood = pump.saveCustomOnly(level.registryAccess());
        pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), resavedGood));
        h.assertTrue(!pump.locked() && pump.getItem(0).getCount() == 4 && pump.getItem(1).getCount() == 1,
                "B3-01: Re-saving and reloading valid Pump counts must preserve exact counts 4 and 1");

        // (f) B2-02: Unknown mod item in Charging Pad must lock; already-FULL cell must load unlocked cleanly; clean ownerless PRIVATE (no extra keys) must lock!
        BlockPos padPos = new BlockPos(2, 2, 1);
        h.setBlock(padPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        CompoundTag unknownPadItem = new CompoundTag();
        unknownPadItem.putInt("schema", 1);
        ListTag unkList = new ListTag();
        CompoundTag unkEntry = new CompoundTag();
        unkEntry.putByte("Slot", (byte) 0);
        unkEntry.putString("id", "futuremod:plasma_cell");
        unkEntry.putInt("count", 1);
        unkList.add(unkEntry);
        unknownPadItem.put("Items", unkList);
        pad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), unknownPadItem));
        h.assertTrue(pad.locked() && pad.saveCustomOnly(level.registryAccess()).getListOrEmpty("Items").size() == 1,
                "B2-02: Unknown item in Charging Pad must lock and preserve raw NBT");

        CompoundTag cleanOwnerlessPriv = new CompoundTag();
        cleanOwnerlessPriv.putInt("schema", 1);
        cleanOwnerlessPriv.putString("security", "private");
        pad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), cleanOwnerlessPriv));
        h.assertTrue(pad.locked() && !pad.interact(bob),
                "B2-02/P0-04: Clean ownerless PRIVATE NBT (no extra keys) must lock");

        // Reload Pad with an ALREADY-FULL Portable Energy Cell -> must succeed UNLOCKED and keep cell!
        pad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), new CompoundTag()));
        pad.placedBy(alice, ItemStack.EMPTY);
        pad.setSecurityMode(alice, SecurityMode.PUBLIC);
        ItemStack almostFull = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
        int cellCap = PortableEnergyCellItem.capacity(almostFull);
        PortableEnergyCellItem.setEnergy(almostFull, cellCap - 1);
        pad.setItem(0, almostFull);

        // --- B2-05: Cell missing 1 FE reaches exact 100% FULL via serverTick() alone, then Hopper extracts it! ---
        BlockPos hopBelowPos = new BlockPos(2, 1, 1);
        h.setBlock(hopBelowPos, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN));
        var hopBelow = (HopperBlockEntity) level.getBlockEntity(h.absolutePos(hopBelowPos));
        try (var tx = Transaction.openRoot()) {
            pad.energyHandler(Direction.DOWN).insert(10_000, tx);
            tx.commit();
        }
        pad.serverTick();
        h.assertTrue(PortableEnergyCellItem.energy(pad.getItem(0)) == cellCap,
                "B2-05: Cell missing 1 FE must reach exact 100% (" + cellCap + ") via pad.serverTick(), got "
                        + PortableEnergyCellItem.energy(pad.getItem(0)));
        // Persist & reload this already-full cell in Charging Pad -> must stay unlocked & full (B2-02)
        CompoundTag savedFullPad = pad.saveCustomOnly(level.registryAccess());
        pad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), savedFullPad));
        h.assertTrue(!pad.locked() && PortableEnergyCellItem.energy(pad.getItem(0)) == cellCap,
                "B2-02: Reloading Charging Pad with already-full cell must succeed unlocked");
        // Now Hopper extracts the newly 100%-full cell cleanly!
        for (int t = 0; t < 16; t++) {
            HopperBlockEntity.pushItemsTick(level, h.absolutePos(hopBelowPos), level.getBlockState(h.absolutePos(hopBelowPos)), hopBelow);
        }
        h.assertTrue(pad.getItem(0).isEmpty() && !hopBelow.isEmpty(),
                "B2-05: Hopper must extract cell that reached 100% via pad.serverTick()");

        // --- B2-06: External FE handlers hide PRIVATE state & closed Pad port blocks held itemHandler reads ---
        var heldPadFe = pad.energyHandler(Direction.DOWN);
        var heldPadItem = pad.itemHandler(Direction.DOWN);
        h.assertTrue(heldPadFe != null && heldPadItem != null, "Initial PUBLIC Pad handlers must exist");
        ItemStack testCell = new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get());
        pad.setItem(0, testCell);
        pad.setSecurityMode(alice, SecurityMode.PRIVATE);
        h.assertTrue(heldPadFe.getAmountAsLong() == 0L && heldPadFe.getCapacityAsLong() == 0L,
                "B2-06: Held external FE handler must report 0 after Pad switches to PRIVATE");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(heldPadFe.insert(1_000, tx) == 0,
                    "B2-06: Held external FE handler must refuse insert after Pad switches to PRIVATE");
        }
        // Authorized Matter Cable handler MUST still power Alice's PRIVATE Pad!
        var cablePadFe = pad.energyHandlerForCable(Direction.DOWN, alice.getUUID(), SecurityMode.PRIVATE);
        h.assertTrue(cablePadFe != null && cablePadFe.getCapacityAsLong() == ChargingPadBlockEntity.ENERGY_CAPACITY,
                "B2-06: Authorized PRIVATE Matter Cable must still access Alice's PRIVATE Pad");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cablePadFe.insert(500, tx) == 500,
                    "B2-06: Authorized PRIVATE Matter Cable must insert FE into Alice's PRIVATE Pad");
            tx.commit();
        }
        // Switch back to PUBLIC, close BOTTOM item port (set to POWER only) -> held itemHandler must hide slot 0!
        pad.setSecurityMode(alice, SecurityMode.PUBLIC);
        pad.setPortMode(MachinePortMode.Side.BOTTOM, MachinePortMode.POWER);
        h.assertTrue(heldPadItem.getResource(0).isEmpty() && heldPadItem.getAmountAsLong(0) == 0L,
                "B2-06: Held Pad itemHandler must return EMPTY/0 once BOTTOM port disables items");

        // --- B2-03 & B2-09: Full/partial inventory Bin extraction loses 0 items; Adventure mode blocked on left-click ---
        BlockPos binPos = new BlockPos(4, 2, 1);
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        bin.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            bin.insertInternal(ItemResource.of(Items.COBBLESTONE), 100, tx);
            tx.commit();
        }
        // Fill all 36 main slots of Alice with stone -> full inventory must extract 0 and leave Bin at 100!
        for (int s = 0; s < 36; s++) alice.getInventory().setItem(s, new ItemStack(Items.STONE, 64));
        h.assertTrue(bin.extractToPlayer(alice, 64).isEmpty() && bin.storedCount() == 100,
                "B2-03: Full inventory must extract 0 items and keep Bin count=100, got " + bin.storedCount());
        // Partial room: 44 cobblestone in slot 0 -> room for exactly 20 -> extracts exactly 20, Bin keeps 80!
        alice.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 44));
        ItemStack partialTaken = bin.extractToPlayer(alice, 64);
        h.assertTrue(partialTaken.getCount() == 20 && alice.getInventory().getItem(0).getCount() == 64 && bin.storedCount() == 80,
                "B2-03: Partial room (20) must extract exact 20 and leave 80 in Bin, got taken=" + partialTaken.getCount() + " bin=" + bin.storedCount());
        alice.getInventory().clearContent();

        // B2-09: ADVENTURE mode player within reach must NOT trigger front left-click extraction!
        alice.setPos(Vec3.atCenterOf(h.absolutePos(binPos)).add(0.0, 0.0, -1.5));
        alice.setGameMode(GameType.ADVENTURE);
        var advEvent = new PlayerInteractEvent.LeftClickBlock(alice, h.absolutePos(binPos), Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(advEvent);
        h.assertFalse(advEvent.isCanceled(), "B2-09: ADVENTURE mode must NOT trigger Storage Bin front left-click extraction");
        h.assertTrue(bin.storedCount() == 80, "B2-09: ADVENTURE mode must leave Bin count untouched");
        alice.setGameMode(GameType.SURVIVAL);

        // --- B2-08: Synchronous sourceValid revocation mid-transfer aborts Auto-Eject cleanly ---
        BlockPos ejBinPos = new BlockPos(4, 2, 3);
        BlockPos ejChestPos = new BlockPos(5, 2, 3);
        h.setBlock(ejBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(ejChestPos, Blocks.CHEST.defaultBlockState());
        var ejBin = h.getBlockEntity(ejBinPos, StorageBinBlockEntity.class);
        ejBin.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            ejBin.insertInternal(ItemResource.of(Items.GOLD_INGOT), 32, tx);
            tx.commit();
        }
        int[] checkCount = {0};
        // Returns true on initial entry, then flips false after simulation (simulating mid-transfer PUBLIC->PRIVATE change!)
        int movedRevoked = PipeNetwork.pushItemAutoEject(level, h.absolutePos(ejBinPos), Direction.EAST,
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                new net.neoforged.neoforge.transfer.ResourceHandler<>() {
                    @Override public int size() { return 1; }
                    @Override public ItemResource getResource(int i) { return ejBin.storedItem(); }
                    @Override public long getAmountAsLong(int i) { return ejBin.storedCount(); }
                    @Override public long getCapacityAsLong(int i, ItemResource r) { return ejBin.capacity(); }
                    @Override public boolean isValid(int i, ItemResource r) { return true; }
                    @Override public int insert(int i, ItemResource r, int a, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) { return 0; }
                    @Override public int extract(int i, ItemResource r, int a, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
                        return ejBin.extractInternal(r, a, tx);
                    }
                }, 0, ItemResource.of(Items.GOLD_INGOT), 16, null, () -> (++checkCount[0]) == 1);
        var ejChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(ejChestPos));
        h.assertTrue(movedRevoked == 0 && ejBin.storedCount() == 32 && countChest(ejChest) == 0,
                "B2-08: Mid-transfer sourceValid revocation must abort commit with 0 moved!");

        // --- B2-07 & B3-06: Chunk-edge setChanged() / VanillaContainerWrapper commit / side setter next to full STONE conductor MUST NOT load chunk cx+1 ---
        int b07Cx = 7820, b07Cz = 6820;
        h.assertTrue(level.getChunkSource().getChunkNow(b07Cx, b07Cz) == null
                        && level.getChunkSource().getChunkNow(b07Cx + 1, b07Cz) == null,
                "B2-07: Isolated edge chunks must start unloaded");
        level.getChunk(b07Cx, b07Cz);
        BlockPos edgeBinPos = new BlockPos(b07Cx * 16 + 14, 64, b07Cz * 16 + 8);
        BlockPos edgeConductor1 = edgeBinPos.east(); // local x=15 full redstone conductor!
        BlockPos edgePadPos = new BlockPos(b07Cx * 16 + 14, 64, b07Cz * 16 + 10);
        BlockPos edgeConductor2 = edgePadPos.east(); // local x=15 full redstone conductor!
        int quietPlace = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
        level.setBlock(edgeConductor1, Blocks.STONE.defaultBlockState(), quietPlace);
        level.setBlock(edgeConductor2, Blocks.STONE.defaultBlockState(), quietPlace);
        level.setBlock(edgeBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH), quietPlace);
        level.setBlock(edgePadPos, ModContent.CHARGING_PAD.get().defaultBlockState(), quietPlace);
        h.assertTrue(level.getBlockState(edgeConductor1).isRedstoneConductor(level, edgeConductor1)
                        && level.getBlockState(edgeConductor2).isRedstoneConductor(level, edgeConductor2),
                "B3-06: Local x=15 neighbors must be true redstone conductors");
        h.assertTrue(level.getChunkSource().getChunkNow(b07Cx + 1, b07Cz) == null,
                "B2-07: Setup itself must leave chunk cx+1 unloaded before testing setChanged/commit");
        var edgeBin = (StorageBinBlockEntity) level.getBlockEntity(edgeBinPos);
        var edgePad = (ChargingPadBlockEntity) level.getBlockEntity(edgePadPos);
        h.assertTrue(edgeBin != null && edgePad != null, "B2-07: Edge BEs must exist");
        edgeBin.placedBy(alice, ItemStack.EMPTY);
        edgeBin.setSecurityMode(alice, SecurityMode.PUBLIC);
        try (var tx = Transaction.openRoot()) {
            edgeBin.insertInternal(ItemResource.of(Items.COAL), 64, tx);
            tx.commit();
        }
        edgeBin.setSideMode(MachinePortMode.Side.TOP, StorageBinSideMode.AUTO_EJECT);
        edgeBin.setChanged();
        edgePad.placedBy(alice, ItemStack.EMPTY);
        edgePad.setSecurityMode(alice, SecurityMode.PUBLIC);
        var edgePadWrapper = net.neoforged.neoforge.transfer.item.VanillaContainerWrapper.of(edgePad);
        try (var tx = Transaction.openRoot()) {
            int insertedCell = edgePadWrapper.insert(0, ItemResource.of(new ItemStack(ModContent.PORTABLE_ENERGY_CELL.get())), 1, tx);
            h.assertTrue(insertedCell == 1, "B3-06: VanillaContainerWrapper insert into edge Charging Pad must succeed");
            tx.commit(); // triggers VanillaContainerWrapper -> container.setChanged()!
        }
        h.assertTrue(level.getChunkSource().getChunkNow(b07Cx + 1, b07Cz) == null,
                "B2-07/B3-06: Chunk-edge setChanged()/side-change/VanillaContainerWrapper commit next to STONE conductor MUST NOT load chunk cx+1!");

        // --- B3-05 / B4-03 / A16: MachineBlockEntity Auto-Eject uses evaluateRedstoneSignal() (dedicated REDSTONE port vs foreign side, HIGH/LOW/PULSE & mid-transfer flip) ---
        BlockPos rsMachPos = new BlockPos(5, 4, 4);
        BlockPos rsChestPos = new BlockPos(6, 4, 4);
        BlockPos rsTopPowerPos = new BlockPos(5, 5, 4);
        BlockPos rsWestPowerPos = new BlockPos(4, 4, 4);
        h.setBlock(rsMachPos, ModContent.MACHINES.get(MachineKind.SYNTHESIZER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        h.setBlock(rsChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(rsTopPowerPos, Blocks.AIR.defaultBlockState());
        h.setBlock(rsWestPowerPos, Blocks.AIR.defaultBlockState());
        var rsMach = h.getBlockEntity(rsMachPos, MachineBlockEntity.class);
        var rsChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(rsChestPos));
        rsMach.placedBy(alice, ItemStack.EMPTY);
        rsMach.setSecurityMode(alice, SecurityMode.PUBLIC);
        if (!rsMach.automation()) rsMach.toggleAutomation();
        if (!rsMach.autoEject()) rsMach.toggleAutoEject();
        for (int tries = 0; tries < 16 && rsMach.portMode(MachinePortMode.Side.LEFT) != MachinePortMode.ITEM_OUTPUT; tries++) {
            rsMach.cyclePort(MachinePortMode.Side.LEFT); // EAST
        }
        h.assertTrue(rsMach.portMode(MachinePortMode.Side.LEFT) == MachinePortMode.ITEM_OUTPUT,
                "B3-05: Synthesizer LEFT port must switch to ITEM_OUTPUT");
        // (1) Without dedicated REDSTONE port: HIGH blocked without signal, ejects with TOP signal
        rsMach.setRedstoneMode(RedstoneMode.HIGH);
        rsMach.setItem(1, new ItemStack(Items.IRON_INGOT, 4));
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 0 && rsMach.getItem(1).getCount() == 4,
                "B3-05: Machine Auto-Eject in HIGH mode without redstone signal must stay blocked");
        h.setBlock(rsTopPowerPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 4 && rsMach.getItem(1).isEmpty(),
                "B3-05: Machine Auto-Eject in HIGH mode WITH redstone signal must eject all 4 ingots");
        rsChest.clearContent();
        // (2) Dedicated REDSTONE port on RIGHT (WEST): foreign signal ONLY on TOP must be IGNORED by HIGH and LOW!
        for (int tries = 0; tries < 16 && rsMach.portMode(MachinePortMode.Side.RIGHT) != MachinePortMode.REDSTONE; tries++) {
            rsMach.cyclePort(MachinePortMode.Side.RIGHT); // WEST
        }
        h.assertTrue(rsMach.portMode(MachinePortMode.Side.RIGHT) == MachinePortMode.REDSTONE,
                "B4-03/A16: Synthesizer RIGHT port must switch to REDSTONE");
        // TOP still has REDSTONE_BLOCK, dedicated WEST port has NO signal -> HIGH MUST stay blocked!
        rsMach.setRedstoneMode(RedstoneMode.HIGH);
        rsMach.setItem(1, new ItemStack(Items.IRON_INGOT, 3));
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 0 && rsMach.getItem(1).getCount() == 3,
                "B4-03/A16: Dedicated REDSTONE port on WEST must ignore foreign TOP signal in HIGH mode");
        // Same setup (TOP powered, dedicated WEST unpowered) in LOW mode -> MUST EJECT because dedicated port is LOW!
        rsMach.setRedstoneMode(RedstoneMode.LOW);
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 3 && rsMach.getItem(1).isEmpty(),
                "B4-03/A16: Dedicated REDSTONE port on WEST must ignore foreign TOP signal and eject in LOW mode");
        rsChest.clearContent();
        h.setBlock(rsTopPowerPos, Blocks.AIR.defaultBlockState());
        // Now power dedicated WEST port -> LOW MUST stay blocked, HIGH MUST eject!
        h.setBlock(rsWestPowerPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        rsMach.setRedstoneMode(RedstoneMode.LOW);
        rsMach.setItem(1, new ItemStack(Items.IRON_INGOT, 3));
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 0 && rsMach.getItem(1).getCount() == 3,
                "B4-03/A16: Dedicated REDSTONE port powered on WEST must block Auto-Eject in LOW mode");
        rsMach.setRedstoneMode(RedstoneMode.HIGH);
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 3 && rsMach.getItem(1).isEmpty(),
                "B4-03/A16: Dedicated REDSTONE port powered on WEST must permit Auto-Eject in HIGH mode");
        rsChest.clearContent();
        // (3) PULSE mode with completed output in slot 1 (no live signal / no pending pulse) -> completed batch output ejects cleanly!
        h.setBlock(rsWestPowerPos, Blocks.AIR.defaultBlockState());
        rsMach.setRedstoneMode(RedstoneMode.PULSE);
        rsMach.setItem(1, new ItemStack(Items.IRON_INGOT, 2));
        rsMach.serverTick();
        h.assertTrue(countChest(rsChest) == 2 && rsMach.getItem(1).isEmpty(),
                "B3-05: Machine Auto-Eject in PULSE mode must eject completed batch output cleanly");
        rsChest.clearContent();
        // (4) Mid-transfer signal drop on dedicated WEST REDSTONE port during HIGH -> evaluateRedstoneSignal() sees drop and aborts commit!
        h.setBlock(rsWestPowerPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        rsMach.setRedstoneMode(RedstoneMode.HIGH);
        rsMach.setItem(1, new ItemStack(Items.GOLD_INGOT, 5));
        int[] rsDropCheck = {0};
        int movedOnSignalDrop = PipeNetwork.pushItemAutoEject(level, h.absolutePos(rsMachPos), Direction.EAST,
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                net.neoforged.neoforge.transfer.item.VanillaContainerWrapper.of(rsMach), 1,
                ItemResource.of(Items.GOLD_INGOT), 5, null, () -> {
                    if (++rsDropCheck[0] == 2) {
                        h.setBlock(rsWestPowerPos, Blocks.AIR.defaultBlockState());
                    }
                    Boolean sig = rsMach.evaluateRedstoneSignal();
                    return sig != null && RedstoneMode.HIGH.permits(sig, false);
                });
        h.assertTrue(movedOnSignalDrop == 0 && countChest(rsChest) == 0 && rsMach.getItem(1).getCount() == 5,
                "B4-03/A16: Mid-transfer signal drop on dedicated WEST REDSTONE port must abort Auto-Eject cleanly with 0 moved");

        // --- B2-08 (second case): Switching PUBLIC->PRIVATE after first target transfer stops subsequent side cleanly ---
        BlockPos msBinPos = new BlockPos(5, 2, 2);
        BlockPos msEastChestPos = new BlockPos(6, 2, 2);
        BlockPos msWestChestPos = new BlockPos(4, 2, 2);
        h.setBlock(msBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        h.setBlock(msEastChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(msWestChestPos, Blocks.CHEST.defaultBlockState());
        var msBin = h.getBlockEntity(msBinPos, StorageBinBlockEntity.class);
        msBin.placedBy(alice, ItemStack.EMPTY);
        msBin.setSecurityMode(alice, SecurityMode.PUBLIC);
        msBin.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT);  // EAST
        msBin.setSideMode(MachinePortMode.Side.RIGHT, StorageBinSideMode.AUTO_EJECT); // WEST
        try (var tx = Transaction.openRoot()) {
            msBin.insertInternal(ItemResource.of(Items.EMERALD), 128, tx);
            tx.commit();
        }
        // Register a one-shot hook that switches msBin to PRIVATE as soon as EAST transfer invalidates/notifies, OR verify second side uses live context:
        // Test via live StorageBinBlockEntity.serverTick(): first side succeeds, synchronously switch to PRIVATE in test, second push sees PRIVATE & aborts!
        var msWestChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(msWestChestPos));
        boolean[] switchedAfterFirst = {false};
        int firstMoved = PipeNetwork.pushItemAutoEject(level, h.absolutePos(msBinPos), Direction.EAST,
                new PipeNetwork.AccessContext(alice.getUUID(), SecurityMode.PUBLIC),
                new net.neoforged.neoforge.transfer.ResourceHandler<>() {
                    @Override public int size() { return 1; }
                    @Override public ItemResource getResource(int i) { return msBin.storedItem(); }
                    @Override public long getAmountAsLong(int i) { return msBin.storedCount(); }
                    @Override public long getCapacityAsLong(int i, ItemResource r) { return msBin.capacity(); }
                    @Override public boolean isValid(int i, ItemResource r) { return true; }
                    @Override public int insert(int i, ItemResource r, int a, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) { return 0; }
                    @Override public int extract(int i, ItemResource r, int a, net.neoforged.neoforge.transfer.transaction.TransactionContext tx) {
                        return msBin.extractInternal(r, a, tx);
                    }
                }, 0, ItemResource.of(Items.EMERALD), 16, null, () -> msBin.securityMode() == SecurityMode.PUBLIC);
        h.assertTrue(firstMoved == 16, "B2-08: First PUBLIC Auto-Eject must succeed");
        msBin.setSecurityMode(alice, SecurityMode.PRIVATE);
        switchedAfterFirst[0] = true;
        msBin.serverTick(); // WEST side is still AUTO_EJECT, but msBin is now PRIVATE -> external chest MUST receive 0!
        h.assertTrue(switchedAfterFirst[0] && countChest(msWestChest) == 0 && msBin.storedCount() == 112,
                "B2-08: After switching to PRIVATE, subsequent AUTO_EJECT side must send 0 to external chest! west=" + countChest(msWestChest));

        // --- B2-10: 2x1 Multi-panel Monitor wall resets history when Target A switches to PRIVATE and wall falls back to Target B ---
        BlockPos binAPos = new BlockPos(3, 2, 5);
        BlockPos binBPos = new BlockPos(4, 2, 5);
        BlockPos monAPos = new BlockPos(3, 2, 4); // facing NORTH -> rear is SOUTH = binA/binB
        BlockPos monBPos = new BlockPos(4, 2, 4);
        h.setBlock(binAPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState().setValue(StorageBinBlock.FACING, Direction.SOUTH));
        h.setBlock(binBPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState().setValue(StorageBinBlock.FACING, Direction.SOUTH));
        h.setBlock(monAPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        h.setBlock(monBPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var binA = h.getBlockEntity(binAPos, StorageBinBlockEntity.class);
        var binB = h.getBlockEntity(binBPos, StorageBinBlockEntity.class);
        var monA = h.getBlockEntity(monAPos, MatterMonitorBlockEntity.class);
        var monB = h.getBlockEntity(monBPos, MatterMonitorBlockEntity.class);
        binA.placedBy(alice, ItemStack.EMPTY);
        binB.placedBy(alice, ItemStack.EMPTY);
        monA.placedBy(alice, ItemStack.EMPTY);
        monB.placedBy(alice, ItemStack.EMPTY);
        binA.setSecurityMode(alice, SecurityMode.PUBLIC);
        binB.setSecurityMode(alice, SecurityMode.PUBLIC);
        monA.setSecurityMode(alice, SecurityMode.PUBLIC);
        monB.setSecurityMode(alice, SecurityMode.PUBLIC);
        try (var tx = Transaction.openRoot()) {
            binA.insertInternal(ItemResource.of(Items.IRON_INGOT), 3_687, tx); // 90% of 4096
            binB.insertInternal(ItemResource.of(Items.GOLD_INGOT), 1_024, tx); // 25% of 4096
            tx.commit();
        }
        MatterMonitorWall.recomputeAround(level, h.absolutePos(monAPos), Direction.NORTH);
        var master = monA.isWallMaster() ? monA : monB;
        h.assertTrue(master.wallWidth() * master.wallHeight() >= 2, "B2-10: 2x1 Monitor wall must form");
        master.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 25, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.ITEMS, 0, List.of(),
                master.options().withShowGraph(true));
        master.refreshTelemetryNow();
        byte[] histA = master.getUpdateTag(level.registryAccess()).getByteArray("hist").orElse(new byte[0]);
        h.assertTrue(histA.length == 1 && (histA[0] == 90 || histA[0] == 25),
                "B2-10: Wall must record first sample for active Bin, got len=" + histA.length);
        // Switch whichever Bin was sampled first to PRIVATE -> wall switches to the other Bin and MUST reset history!
        StorageBinBlockEntity firstBin = histA[0] == 90 ? binA : binB;
        byte expectedOtherPct = histA[0] == 90 ? (byte) 25 : (byte) 90;
        firstBin.setSecurityMode(alice, SecurityMode.PRIVATE);
        byte[] histAfter = master.getUpdateTag(level.registryAccess()).getByteArray("hist").orElse(new byte[0]);
        h.assertTrue(histAfter.length == 1 && histAfter[0] == expectedOtherPct,
                "B2-10: Switching active Bin to PRIVATE must reset history instead of mixing A & B! got=" + java.util.Arrays.toString(histAfter));

        h.succeed();
    }

    /**
     * Live server GameTests for the Owner revision batch:
     * 1. Storage Bin front-screen Mekanism rules (front right-click inserts & never opens UI; double-click inserts all matching;
     *    non-front right-click opens UI; front left-click extracts 1 stack / sneak-left-click extracts 1 in BOTH Survival & Creative
     *    without breaking non-empty bin even with full inventory).
     * 2. Built-in Pipe Connector (Option A): Priority (+2 before 0), Distribution (Nearest/Farthest/Round-Robin), per-arm Redstone
     *    gating (HIGH/LOW), per-arm Whitelist/Blacklist on Extract & Insert arms, CONFIGURED visual mode on AUTO endpoints,
     *    strict NBT round-trip & malformed connectors lock, plus Fluid Pipe connector filtering.
     */
    private static void pipeConnectorsAndBinFrontUx(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "ConnectorAlice");

        // === 1. Storage Bin: Front-Screen Mekanism UX (Survival + Creative) vs Side UI ===
        BlockPos binPos = new BlockPos(1, 2, 1);
        BlockPos absBinPos = h.absolutePos(binPos);
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        bin.placedBy(alice, ItemStack.EMPTY);
        alice.setPos(Vec3.atCenterOf(absBinPos).add(0.0, 0.0, -1.5));
        alice.getInventory().clearContent();

        // Put 10 + 16 iron ingots in Alice's inventory, holding the 10 in slot 0 (selected)
        alice.getInventory().setSelectedSlot(0);
        alice.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 10));
        alice.getInventory().setItem(1, new ItemStack(Items.IRON_INGOT, 16));
        alice.getInventory().setItem(2, new ItemStack(Items.DIAMOND, 4));
        BlockState binState = level.getBlockState(absBinPos);

        // Front-screen right-click with Iron Ingots inserts 10 without opening UI
        InteractionResult r1 = binState.useItemOn(alice.getMainHandItem(), level, alice, InteractionHand.MAIN_HAND, hit(h, binPos, Direction.NORTH));
        h.assertTrue(r1.consumesAction() && bin.storedCount() == 10 && alice.containerMenu == alice.inventoryMenu,
                "Front right-click with matching item must insert 10 without opening UI! count=" + bin.storedCount());

        // Immediate empty-hand front right-click completes double-click deposit-all (takes remaining 16) without opening UI!
        InteractionResult r2 = binState.useWithoutItem(level, alice, hit(h, binPos, Direction.NORTH));
        h.assertTrue(r2.consumesAction() && bin.storedCount() == 26 && alice.getInventory().getItem(1).isEmpty()
                        && alice.containerMenu == alice.inventoryMenu,
                "Front empty-hand double-click must deposit remaining 16 iron ingots without opening UI! count=" + bin.storedCount());

        // Front right-click with non-matching Diamond MUST NOT open UI!
        alice.getInventory().setSelectedSlot(2);
        InteractionResult r3 = binState.useItemOn(alice.getMainHandItem(), level, alice, InteractionHand.MAIN_HAND, hit(h, binPos, Direction.NORTH));
        h.assertTrue(r3.consumesAction() && bin.storedCount() == 26 && alice.containerMenu == alice.inventoryMenu,
                "Front right-click with non-matching item must stay on screen and NEVER open UI!");

        // Non-front side (EAST) right-click MUST open StorageBinMenu!
        InteractionResult rSide = binState.useItemOn(alice.getMainHandItem(), level, alice, InteractionHand.MAIN_HAND, hit(h, binPos, Direction.EAST));
        h.assertTrue(rSide == InteractionResult.TRY_WITH_EMPTY_HAND, "Non-front side useItemOn should defer to useWithoutItem");
        InteractionResult rSideOpen = binState.useWithoutItem(level, alice, hit(h, binPos, Direction.EAST));
        h.assertTrue(rSideOpen.consumesAction() && alice.containerMenu instanceof StorageBinMenu,
                "Non-front side right-click must open StorageBinMenu!");
        alice.closeContainer();

        // Sneak + empty-hand front right-click opens StorageBinMenu (for flush wall-mounted bins)
        alice.getInventory().setSelectedSlot(0); // empty
        alice.setShiftKeyDown(true);
        InteractionResult rSneakFront = binState.useWithoutItem(level, alice, hit(h, binPos, Direction.NORTH));
        alice.setShiftKeyDown(false);
        h.assertTrue(rSneakFront.consumesAction() && alice.containerMenu instanceof StorageBinMenu,
                "Sneak + empty-hand front right-click must open StorageBinMenu!");
        alice.closeContainer();

        // Front left-click in CREATIVE mode: plain extracts 1, and full inventory STILL cancels break!
        alice.setGameMode(GameType.CREATIVE);
        alice.getInventory().clearContent();
        aimAt(alice, new Vec3(absBinPos.getX() + 0.5, absBinPos.getY() + 0.5, absBinPos.getZ()));
        var crPlainLeft = new PlayerInteractEvent.LeftClickBlock(alice, absBinPos, Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(crPlainLeft);
        h.assertTrue(crPlainLeft.isCanceled() && bin.storedCount() == 25,
                "Creative plain Left-Click on recessed display must extract 1 without breaking bin! count=" + bin.storedCount());

        // Fill inventory completely in Creative -> left-click on front screen extracts 0 AND still cancels break!
        for (int s = 0; s < 36; s++) alice.getInventory().setItem(s, new ItemStack(Items.STONE, 64));
        var crFullLeft = new PlayerInteractEvent.LeftClickBlock(alice, absBinPos, Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(crFullLeft);
        h.assertTrue(crFullLeft.isCanceled() && bin.storedCount() == 25,
                "Creative full-inventory front left-click must cancel break and keep bin intact!");

        // Left-click on NON-FRONT side (EAST) must NOT be canceled!
        var sideLeft = new PlayerInteractEvent.LeftClickBlock(alice, absBinPos, Direction.EAST,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(sideLeft);
        h.assertFalse(sideLeft.isCanceled(), "Non-front side left-click must NOT be canceled (normal block breaking)");
        alice.setGameMode(GameType.SURVIVAL);
        alice.getInventory().clearContent();

        // === 2. Built-in Pipe Connector (Option A): Priority, Distribution, Redstone, Whitelist/Blacklist, CONFIGURED flange & NBT ===
        // Row along +X at y=2, z=3:
        // SrcChest(1,2,3) -> Pipe1(2,2,3)[EXTRACT W] -> Pipe2(3,2,3)[near sink NORTH(3,2,2)] -> Pipe3(4,2,3)[far sink NORTH(4,2,2)]
        BlockPos srcPos = new BlockPos(1, 2, 3);
        BlockPos pipe1Pos = new BlockPos(2, 2, 3);
        BlockPos pipe2Pos = new BlockPos(3, 2, 3);
        BlockPos pipe3Pos = new BlockPos(4, 2, 3);
        BlockPos nearChestPos = new BlockPos(3, 2, 2);
        BlockPos farChestPos = new BlockPos(4, 2, 2);
        BlockPos rsPowerPos = new BlockPos(2, 3, 3); // directly above Pipe1

        h.setBlock(srcPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(pipe1Pos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(pipe2Pos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(pipe3Pos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(nearChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(farChestPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(rsPowerPos, Blocks.AIR.defaultBlockState());

        var p1 = h.getBlockEntity(pipe1Pos, TransportPipeBlockEntity.class);
        var p2 = h.getBlockEntity(pipe2Pos, TransportPipeBlockEntity.class);
        var p3 = h.getBlockEntity(pipe3Pos, TransportPipeBlockEntity.class);
        p1.placedBy(alice);
        p2.placedBy(alice);
        p3.placedBy(alice);
        var srcChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(srcPos));
        var nearChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(nearChestPos));
        var farChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(farChestPos));

        // Configure Pipe3 NORTH (far chest) with Priority +2 -> AUTO endpoint must render PipeConnectionMode.CONFIGURED!
        alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe3Pos)));
        boolean setFarPrio = p3.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.AUTO,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, false, List.of()));
        h.assertTrue(setFarPrio && p3.modeOn(Direction.NORTH) == PipeConnectionMode.CONFIGURED,
                "AUTO endpoint with non-default priority must display PipeConnectionMode.CONFIGURED, got " + p3.modeOn(Direction.NORTH));

        // Configure Pipe1 WEST as EXTRACT with Redstone HIGH + Blacklist [minecraft:dirt]
        alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe1Pos)));
        boolean setExt = p1.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT,
                new PipeConnectorConfig(PipeDistributionMode.NEAREST_FIRST, 0, RedstoneMode.HIGH, false,
                        List.of(Identifier.withDefaultNamespace("dirt"))));
        h.assertTrue(setExt && p1.modeOn(Direction.WEST) == PipeConnectionMode.EXTRACT,
                "EXTRACT endpoint must display PipeConnectionMode.EXTRACT");

        srcChest.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
        srcChest.setItem(1, new ItemStack(Items.DIRT, 8));

        // Without Redstone signal, HIGH gate blocks extraction completely!
        for (int t = 0; t < 5; t++) p1.serverTick();
        h.assertTrue(countChest(nearChest) == 0 && countChest(farChest) == 0 && countChest(srcChest) == 16,
                "Pipe Connector Redstone HIGH must block extraction without signal!");

        // Power Pipe1 from above -> wakes and extracts 4 iron ingots (Basic batch=4) into FAR chest first because Priority +2 > 0, leaving dirt blocked!
        h.setBlock(rsPowerPos, Blocks.REDSTONE_BLOCK.defaultBlockState());
        p1.serverTick();
        h.assertTrue(countChest(farChest) == 4 && countChest(nearChest) == 0
                        && srcChest.getItem(1).is(Items.DIRT) && srcChest.getItem(1).getCount() == 8,
                "Priority +2 sink must receive 4 iron before Priority 0, while Blacklist blocks dirt! far="
                        + countChest(farChest) + " near=" + countChest(nearChest));

        // Phase 2 (after real 21-tick BASIC Item Pipe window): Switch Pipe3 NORTH to Insert Whitelist [gold_ingot] -> remaining 4 iron route to NEAR chest!
        alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe3Pos)));
        p3.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.IGNORED, true,
                        List.of(Identifier.withDefaultNamespace("gold_ingot"))));

        // === 3. Fluid Pipe Connector Whitelist & Priority sanity ===
        BlockPos fSrcPos = new BlockPos(1, 2, 5);
        BlockPos fp1Pos = new BlockPos(2, 2, 5);
        BlockPos fp2Pos = new BlockPos(3, 2, 5);
        BlockPos fNearPos = new BlockPos(2, 2, 6);
        BlockPos fFarPos = new BlockPos(3, 2, 6);
        h.setBlock(fSrcPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState());
        h.setBlock(fp1Pos, ModContent.FLUID_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(fp2Pos, ModContent.FLUID_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(fNearPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        h.setBlock(fFarPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var fSrc = h.getBlockEntity(fSrcPos, ChemicalTankBlockEntity.class);
        var fp1 = h.getBlockEntity(fp1Pos, TransportPipeBlockEntity.class);
        var fp2 = h.getBlockEntity(fp2Pos, TransportPipeBlockEntity.class);
        var fNear = h.getBlockEntity(fNearPos, ChemicalTankBlockEntity.class);
        var fFar = h.getBlockEntity(fFarPos, ChemicalTankBlockEntity.class);
        fSrc.placedBy(alice, ItemStack.EMPTY);
        fp1.placedBy(alice);
        fp2.placedBy(alice);
        fNear.placedBy(alice, ItemStack.EMPTY);
        fFar.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            fSrc.fluidHandler(Direction.UP).insert(0, FluidResource.of(Fluids.WATER), 1_000, tx);
            tx.commit();
        }
        alice.setPos(Vec3.atCenterOf(h.absolutePos(fp2Pos)));
        fp2.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 3, RedstoneMode.IGNORED, true,
                        List.of(Identifier.withDefaultNamespace("water"))));
        alice.setPos(Vec3.atCenterOf(h.absolutePos(fp1Pos)));
        fp1.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        for (int t = 0; t < 3; t++) fp1.serverTick();
        h.assertTrue(fFar.storedAmount() == 1_000L && fNear.storedAmount() == 0L,
                "Fluid Pipe Connector priority +3 + water whitelist must route all 1,000 mB to far tank! far="
                        + fFar.storedAmount() + " near=" + fNear.storedAmount());

        // === 4. Gas Pipe Connector Whitelist & Priority sanity ===
        BlockPos gSrcPos = new BlockPos(1, 4, 5);
        BlockPos gp1Pos = new BlockPos(2, 4, 5);
        BlockPos gp2Pos = new BlockPos(3, 4, 5);
        BlockPos gNearPos = new BlockPos(2, 4, 6);
        BlockPos gFarPos = new BlockPos(3, 4, 6);
        h.setBlock(gSrcPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState());
        h.setBlock(gp1Pos, ModContent.GAS_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(gp2Pos, ModContent.GAS_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(gNearPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        h.setBlock(gFarPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var gSrc = h.getBlockEntity(gSrcPos, ChemicalTankBlockEntity.class);
        var gp1 = h.getBlockEntity(gp1Pos, TransportPipeBlockEntity.class);
        var gp2 = h.getBlockEntity(gp2Pos, TransportPipeBlockEntity.class);
        var gNear = h.getBlockEntity(gNearPos, ChemicalTankBlockEntity.class);
        var gFar = h.getBlockEntity(gFarPos, ChemicalTankBlockEntity.class);
        gSrc.placedBy(alice, ItemStack.EMPTY);
        gp1.placedBy(alice);
        gp2.placedBy(alice);
        gNear.placedBy(alice, ItemStack.EMPTY);
        gFar.placedBy(alice, ItemStack.EMPTY);
        var oxygenKey = new SubstanceKey(SubstanceId.parse("rematter:oxygen"), Phase.GAS);
        try (var tx = Transaction.openRoot()) {
            gSrc.insertSubstance(oxygenKey, 1_000L, tx);
            tx.commit();
        }
        alice.setPos(Vec3.atCenterOf(h.absolutePos(gp2Pos)));
        gp2.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, true,
                        List.of(Identifier.fromNamespaceAndPath("rematter", "oxygen"))));
        alice.setPos(Vec3.atCenterOf(h.absolutePos(gp1Pos)));
        gp1.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        for (int t = 0; t < 3; t++) gp1.serverTick();
        h.assertTrue(gFar.storedAmount() == 1_000L && gNear.storedAmount() == 0L,
                "Gas Pipe Connector priority +2 + oxygen whitelist must route all 1,000 u to far tank! far="
                        + gFar.storedAmount() + " near=" + gNear.storedAmount());

        h.runAfterDelay(22, () -> {
            h.assertTrue(countChest(farChest) == 4 && countChest(nearChest) == 4
                            && srcChest.getItem(1).is(Items.DIRT) && srcChest.getItem(1).getCount() == 8,
                    "Destination Insert Whitelist [gold_ingot] must divert remaining 4 iron to near chest! far="
                            + countChest(farChest) + " near=" + countChest(nearChest));

            // Phase 3: Equal priority (0) with FARTHEST_FIRST distribution on Pipe1 WEST -> next 4 gold go to FAR chest!
            farChest.clearContent();
            nearChest.clearContent();
            srcChest.clearContent();
            alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe3Pos)));
            p3.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.AUTO, PipeConnectorConfig.DEFAULT);
            alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe1Pos)));
            p1.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT,
                    new PipeConnectorConfig(PipeDistributionMode.FARTHEST_FIRST, 0, RedstoneMode.IGNORED, false, List.of()));
            srcChest.setItem(0, new ItemStack(Items.GOLD_INGOT, 4));
        });

        h.runAfterDelay(46, () -> {
            h.assertTrue(countChest(farChest) == 4 && countChest(nearChest) == 0,
                    "FARTHEST_FIRST must deliver 4 gold to far chest first! far=" + countChest(farChest) + " near=" + countChest(nearChest));

            // Phase 4: Switch to NEAREST_FIRST -> next 4 gold go to NEAR chest!
            srcChest.setItem(0, new ItemStack(Items.GOLD_INGOT, 4));
            alice.setPos(Vec3.atCenterOf(h.absolutePos(pipe1Pos)));
            p1.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT,
                    new PipeConnectorConfig(PipeDistributionMode.NEAREST_FIRST, 0, RedstoneMode.IGNORED, false, List.of()));
        });

        h.runAfterDelay(70, () -> {
            h.assertTrue(countChest(nearChest) == 4 && countChest(farChest) == 4,
                    "NEAREST_FIRST must deliver 4 gold to near chest first! near=" + countChest(nearChest) + " far=" + countChest(farChest));

            // Phase 5: Strict NBT persistence + malformed "connectors" lock!
            CompoundTag savedP1 = p1.saveCustomOnly(level.registryAccess());
            h.assertTrue(savedP1.contains("connectors"), "Non-default pipe connector config must persist in NBT");
            p1.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), savedP1));
            h.assertTrue(!p1.locked() && p1.connectorConfig(Direction.WEST).distribution() == PipeDistributionMode.NEAREST_FIRST,
                    "Valid pipe connector NBT must reload unlocked with exact distribution");

            CompoundTag badConnectors = new CompoundTag();
            badConnectors.putInt("schema", 1);
            CompoundTag badMap = new CompoundTag();
            CompoundTag badWest = new CompoundTag();
            badWest.putInt("priority", 99); // invalid out-of-range priority!
            badMap.put("west", badWest);
            badConnectors.put("connectors", badMap);
            p1.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badConnectors));
            h.assertTrue(p1.locked()
                            && p1.saveCustomOnly(level.registryAccess()).getCompoundOrEmpty("connectors").getCompoundOrEmpty("west").getIntOr("priority", 0) == 99,
                    "Malformed connectors priority=99 must lock pipe and preserve raw NBT verbatim");

            h.succeed();
        });
    }

    /** Rev-2 Audit A Regressions: A01..A09 end-to-end live server verification. */
    private static void rev2AuditARegressions(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var alicePackets = new java.util.ArrayList<net.minecraft.network.protocol.common.custom.CustomPacketPayload>();
        ServerPlayer alice = makeCapturingServerPlayer(level, UUID.randomUUID(), "Rev2AliceA", alicePackets);
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "Rev2BobA");

        // === A01 & A06: Chunk-edge comparator safety for Pipes, Vanilla Chests, Direct Auto-Eject, Fluid/Gas Tanks & Unloaded Redstone ===
        int edgeCx = 7830, edgeCz = 6830;
        h.assertTrue(level.getChunkSource().getChunkNow(edgeCx, edgeCz) == null
                        && level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Isolated edge chunks must start unloaded");
        level.getChunk(edgeCx, edgeCz);
        int quiet = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

        // Row z+4: SrcChest(12) -> ItemPipe(13)[EXT W] -> EdgeChest(14) | STONE(15) | UNLOADED(16)
        BlockPos srcChestA01 = new BlockPos(edgeCx * 16 + 12, 64, edgeCz * 16 + 4);
        BlockPos itemPipeA01 = new BlockPos(edgeCx * 16 + 13, 64, edgeCz * 16 + 4);
        BlockPos edgeChestA01 = new BlockPos(edgeCx * 16 + 14, 64, edgeCz * 16 + 4);
        BlockPos edgeStone1 = new BlockPos(edgeCx * 16 + 15, 64, edgeCz * 16 + 4);
        level.setBlock(srcChestA01, Blocks.CHEST.defaultBlockState(), quiet);
        level.setBlock(itemPipeA01, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState(), quiet);
        level.setBlock(edgeChestA01, Blocks.CHEST.defaultBlockState(), quiet);
        level.setBlock(edgeStone1, Blocks.STONE.defaultBlockState(), quiet);
        var pipeA01 = (TransportPipeBlockEntity) level.getBlockEntity(itemPipeA01);
        var srcChestBe1 = (ChestBlockEntity) level.getBlockEntity(srcChestA01);
        var edgeChestBe1 = (ChestBlockEntity) level.getBlockEntity(edgeChestA01);
        pipeA01.placedBy(alice);
        pipeA01.setSecurityMode(alice, SecurityMode.PUBLIC);
        alice.setPos(Vec3.atCenterOf(itemPipeA01));
        pipeA01.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        srcChestBe1.setItem(0, new ItemStack(Items.IRON_INGOT, 8));
        pipeA01.serverTick();
        h.assertTrue(countChest(edgeChestBe1) == 0 && level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Item Pipe must NOT commit into chunk-edge Vanilla Chest whose comparator region crosses unloaded cx+1!");

        // Pipe config mutation at local x=14 next to STONE x=15 MUST NOT load cx+1 AND A06 LOW reports region unloaded & blocks!
        BlockPos edgePipePos = new BlockPos(edgeCx * 16 + 14, 64, edgeCz * 16 + 6);
        BlockPos edgeStone2 = new BlockPos(edgeCx * 16 + 15, 64, edgeCz * 16 + 6);
        level.setBlock(edgePipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState(), quiet);
        level.setBlock(edgeStone2, Blocks.STONE.defaultBlockState(), quiet);
        var edgePipe = (TransportPipeBlockEntity) level.getBlockEntity(edgePipePos);
        edgePipe.placedBy(alice);
        alice.setPos(Vec3.atCenterOf(edgePipePos));
        edgePipe.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 1, RedstoneMode.LOW, false, List.of()));
        edgePipe.setChanged();
        h.assertFalse(edgePipe.isRedstoneRegionLoaded(level), "A06: Chunk-edge pipe must report redstone region unloaded");
        h.assertFalse(edgePipe.connectorRedstoneAllows(level, Direction.WEST),
                "A06: Redstone LOW must stay blocked when neighbor chunks are unloaded");
        var edgeMenu = new PipeConnectorMenu(91, alice.getInventory(), edgePipe, Direction.WEST);
        h.assertFalse(edgeMenu.redstoneRegionLoaded(), "A06: PipeConnectorMenu must report redstoneRegionLoaded=false at chunk edge");
        h.assertTrue(level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Pipe configuration change at local x=14 MUST NOT load chunk cx+1!");

        // Direct Storage Bin Auto-Eject -> EdgeChest(14) next to STONE(15) MUST stay blocked without loading cx+1!
        BlockPos edgeBinPos = new BlockPos(edgeCx * 16 + 13, 64, edgeCz * 16 + 8);
        BlockPos edgeChestA01b = new BlockPos(edgeCx * 16 + 14, 64, edgeCz * 16 + 8);
        BlockPos edgeStone3 = new BlockPos(edgeCx * 16 + 15, 64, edgeCz * 16 + 8);
        level.setBlock(edgeBinPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH), quiet);
        level.setBlock(edgeChestA01b, Blocks.CHEST.defaultBlockState(), quiet);
        level.setBlock(edgeStone3, Blocks.STONE.defaultBlockState(), quiet);
        var edgeBinBe = (StorageBinBlockEntity) level.getBlockEntity(edgeBinPos);
        var edgeChestBe2 = (ChestBlockEntity) level.getBlockEntity(edgeChestA01b);
        edgeBinBe.placedBy(alice, ItemStack.EMPTY);
        edgeBinBe.setSecurityMode(alice, SecurityMode.PUBLIC);
        try (var tx = Transaction.openRoot()) {
            edgeBinBe.insertInternal(ItemResource.of(Items.GOLD_INGOT), 16, tx);
            tx.commit();
        }
        edgeBinBe.setSideMode(MachinePortMode.Side.LEFT, StorageBinSideMode.AUTO_EJECT); // EAST
        edgeBinBe.serverTick();
        h.assertTrue(countChest(edgeChestBe2) == 0 && edgeBinBe.storedCount() == 16
                        && level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Direct Bin Auto-Eject into chunk-edge Vanilla Chest MUST NOT load cx+1!");

        // Fluid Pipe & Gas Pipe -> Pressurized Tank at local x=14 next to STONE(15): commits cleanly AND keeps cx+1 unloaded!
        BlockPos edgeFluidSrcPos = new BlockPos(edgeCx * 16 + 12, 64, edgeCz * 16 + 10);
        BlockPos edgeFluidPipePos = new BlockPos(edgeCx * 16 + 13, 64, edgeCz * 16 + 10);
        BlockPos edgeFluidDstPos = new BlockPos(edgeCx * 16 + 14, 64, edgeCz * 16 + 10);
        BlockPos edgeStone4 = new BlockPos(edgeCx * 16 + 15, 64, edgeCz * 16 + 10);
        level.setBlock(edgeFluidSrcPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState(), quiet);
        level.setBlock(edgeFluidPipePos, ModContent.FLUID_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState(), quiet);
        level.setBlock(edgeFluidDstPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH), quiet);
        level.setBlock(edgeStone4, Blocks.STONE.defaultBlockState(), quiet);
        var efSrc = (ChemicalTankBlockEntity) level.getBlockEntity(edgeFluidSrcPos);
        var efPipe = (TransportPipeBlockEntity) level.getBlockEntity(edgeFluidPipePos);
        var efDst = (ChemicalTankBlockEntity) level.getBlockEntity(edgeFluidDstPos);
        efSrc.placedBy(alice, ItemStack.EMPTY); efSrc.setSecurityMode(alice, SecurityMode.PUBLIC);
        efPipe.placedBy(alice); efPipe.setSecurityMode(alice, SecurityMode.PUBLIC);
        efDst.placedBy(alice, ItemStack.EMPTY); efDst.setSecurityMode(alice, SecurityMode.PUBLIC);
        try (var tx = Transaction.openRoot()) {
            efSrc.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 2_000, tx);
            efDst.internalFluidBridge().insert(0, FluidResource.of(Fluids.WATER), 1_000, tx);
            tx.commit();
        }
        alice.setPos(Vec3.atCenterOf(edgeFluidPipePos));
        efPipe.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        efPipe.serverTick();
        h.assertTrue(efDst.storedAmount() == 3_000L && level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Fluid Pipe commit into chunk-edge Pressurized Tank must succeed without loading cx+1! amt=" + efDst.storedAmount());

        BlockPos edgeGasSrcPos = new BlockPos(edgeCx * 16 + 12, 64, edgeCz * 16 + 12);
        BlockPos edgeGasPipePos = new BlockPos(edgeCx * 16 + 13, 64, edgeCz * 16 + 12);
        BlockPos edgeGasDstPos = new BlockPos(edgeCx * 16 + 14, 64, edgeCz * 16 + 12);
        BlockPos edgeStone5 = new BlockPos(edgeCx * 16 + 15, 64, edgeCz * 16 + 12);
        level.setBlock(edgeGasSrcPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState(), quiet);
        level.setBlock(edgeGasPipePos, ModContent.GAS_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState(), quiet);
        level.setBlock(edgeGasDstPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH), quiet);
        level.setBlock(edgeStone5, Blocks.STONE.defaultBlockState(), quiet);
        var egSrc = (ChemicalTankBlockEntity) level.getBlockEntity(edgeGasSrcPos);
        var egPipe = (TransportPipeBlockEntity) level.getBlockEntity(edgeGasPipePos);
        var egDst = (ChemicalTankBlockEntity) level.getBlockEntity(edgeGasDstPos);
        egSrc.placedBy(alice, ItemStack.EMPTY); egSrc.setSecurityMode(alice, SecurityMode.PUBLIC);
        egPipe.placedBy(alice); egPipe.setSecurityMode(alice, SecurityMode.PUBLIC);
        egDst.placedBy(alice, ItemStack.EMPTY); egDst.setSecurityMode(alice, SecurityMode.PUBLIC);
        var oxyKey = new SubstanceKey(SubstanceId.parse("rematter:oxygen"), Phase.GAS);
        try (var tx = Transaction.openRoot()) {
            egSrc.insertSubstance(oxyKey, 2_000L, tx);
            egDst.insertSubstance(oxyKey, 1_000L, tx);
            tx.commit();
        }
        alice.setPos(Vec3.atCenterOf(edgeGasPipePos));
        egPipe.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        egPipe.serverTick();
        h.assertTrue(egDst.storedAmount() == 3_000L && level.getChunkSource().getChunkNow(edgeCx + 1, edgeCz) == null,
                "A01: Gas Pipe commit into chunk-edge Pressurized Tank must succeed without loading cx+1! amt=" + egDst.storedAmount());

        // === A02: Independent per-side & per-priority Round-Robin cursors (alternating Iron/Gold + multi-tier single push + abort rollback) ===
        // Layout: EntryPipe(1,2,1) -> Spine(2,2,1) -> Spine(3,2,1)
        // Sinks on Spine(2,2,1): NORTH = IronA (+2, WL iron), SOUTH = IronB (+2, WL iron)
        // Sinks on Spine(3,2,1): NORTH = GoldA (0, WL gold), SOUTH = GoldB (0, WL gold)
        BlockPos rrEntryPos = new BlockPos(1, 2, 1);
        BlockPos rrSp1Pos = new BlockPos(2, 2, 1);
        BlockPos rrSp2Pos = new BlockPos(3, 2, 1);
        BlockPos ironAPos = new BlockPos(2, 2, 0);
        BlockPos ironBPos = new BlockPos(2, 2, 2);
        BlockPos goldAPos = new BlockPos(3, 2, 0);
        BlockPos goldBPos = new BlockPos(3, 2, 2);
        h.setBlock(rrEntryPos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(rrSp1Pos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(rrSp2Pos, ModContent.ITEM_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(ironAPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(ironBPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(goldAPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(goldBPos, Blocks.CHEST.defaultBlockState());
        var rrEntry = h.getBlockEntity(rrEntryPos, TransportPipeBlockEntity.class);
        var rrSp1 = h.getBlockEntity(rrSp1Pos, TransportPipeBlockEntity.class);
        var rrSp2 = h.getBlockEntity(rrSp2Pos, TransportPipeBlockEntity.class);
        rrEntry.placedBy(alice); rrEntry.setSecurityMode(alice, SecurityMode.PUBLIC);
        rrSp1.placedBy(alice); rrSp1.setSecurityMode(alice, SecurityMode.PUBLIC);
        rrSp2.placedBy(alice); rrSp2.setSecurityMode(alice, SecurityMode.PUBLIC);
        var ironA = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(ironAPos));
        var ironB = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(ironBPos));
        var goldA = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(goldAPos));
        var goldB = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(goldBPos));
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp1Pos)));
        var ironWl = new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, true,
                List.of(Identifier.withDefaultNamespace("iron_ingot")));
        rrSp1.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT, ironWl);
        rrSp1.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT, ironWl);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)));
        var goldWl = new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.IGNORED, true,
                List.of(Identifier.withDefaultNamespace("gold_ingot")));
        rrSp2.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT, goldWl);
        rrSp2.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT, goldWl);

        var pushCap = PipeNetwork.pipeItemPushHandler(rrEntry, Direction.WEST);
        // Alternating Iron, Gold, Iron, Gold -> MUST distribute 1:1 to BOTH IronA/IronB AND GoldA/GoldB!
        for (var item : List.of(Items.IRON_INGOT, Items.GOLD_INGOT, Items.IRON_INGOT, Items.GOLD_INGOT)) {
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(pushCap.insert(0, ItemResource.of(item), 1, tx) == 1, "A02: Alternating push must accept 1");
                tx.commit();
            }
        }
        h.assertTrue(countChest(ironA) == 1 && countChest(ironB) == 1 && countChest(goldA) == 1 && countChest(goldB) == 1,
                "A02: Alternating Iron/Gold across priority +2 and 0 must never starve any sink! counts="
                        + countChest(ironA) + "/" + countChest(ironB) + "/" + countChest(goldA) + "/" + countChest(goldB));

        // Single multi-tier passive push serving BOTH +2 and 0 tiers (all 4 accept Copper; fill IronA/IronB to leave 1 slot each, push 3 Copper!)
        ironA.clearContent(); ironB.clearContent(); goldA.clearContent(); goldB.clearContent();
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp1Pos)));
        rrSp1.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, false, List.of()));
        rrSp1.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, false, List.of()));
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)));
        rrSp2.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.IGNORED, false, List.of()));
        rrSp2.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.IGNORED, false, List.of()));
        // Leave exact space for 1 copper in IronA & IronB (fill 26 slots with stone, slot 26 with 63 copper)
        for (var c : List.of(ironA, ironB)) {
            for (int s = 0; s < 26; s++) c.setItem(s, new ItemStack(Items.STONE, 64));
            c.setItem(26, new ItemStack(Items.COPPER_INGOT, 63));
        }
        // First simulate & ABORT -> cursors and budget must NOT change!
        int cursorP2Before = rrEntry.peekRoundRobinIndex(Direction.WEST, 2, 2);
        int cursorP0Before = rrEntry.peekRoundRobinIndex(Direction.WEST, 0, 2);
        long budgetBefore = rrEntry.remainingBudget(level.getGameTime());
        try (var simTx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COPPER_INGOT), 3, simTx) == 3,
                    "A02: Multi-tier simulation must accept 3 across +2 and 0 tiers");
        } // aborted!
        h.assertTrue(rrEntry.peekRoundRobinIndex(Direction.WEST, 2, 2) == cursorP2Before
                        && rrEntry.peekRoundRobinIndex(Direction.WEST, 0, 2) == cursorP0Before
                        && rrEntry.remainingBudget(level.getGameTime()) == budgetBefore
                        && countChest(goldA) == 0 && countChest(goldB) == 0,
                "A02: Aborted multi-tier push must roll back BOTH cursors, budget, and chest contents!");
        // Now commit the 3-copper multi-tier push: fills IronA(+1) & IronB(+1) at prio +2 AND pushes 1 into GoldA at prio 0 -> advances BOTH cursors!
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COPPER_INGOT), 3, tx) == 3,
                    "A02: Multi-tier commit must move 3");
            tx.commit();
        }
        int firstGoldIdx = countChest(goldA) == 1 ? 0 : 1;
        // Next push of 1 copper (IronA/B full) must go to the OTHER Gold chest (proving prio 0 cursor advanced during the multi-tier push!)
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COPPER_INGOT), 1, tx) == 1,
                    "A02: Follow-up push must accept 1");
            tx.commit();
        }
        h.assertTrue(countChest(goldA) == 1 && countChest(goldB) == 1,
                "A02: Multi-tier push must advance prio 0 cursor so next push hits opposite Gold chest! first=" + firstGoldIdx
                        + " goldA=" + countChest(goldA) + " goldB=" + countChest(goldB));

        // === A03 & A09: PipeConnectorMenu normalization on Pipe & axial PipeValve neighbors + access/reach guards + Fluid/Gas/Item passive pushes ===
        BlockPos valveTestPos = new BlockPos(4, 2, 1);
        h.setBlock(valveTestPos, ModContent.PIPE_VALVE.get().defaultBlockState().setValue(PipeValveBlock.FACING, Direction.EAST));
        var valveTest = h.getBlockEntity(valveTestPos, PipeValveBlockEntity.class);
        valveTest.placedBy(alice, ItemStack.EMPTY);
        valveTest.setSecurityMode(alice, SecurityMode.PUBLIC);

        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)));
        var connMenu = new PipeConnectorMenu(77, alice.getInventory(), rrSp2, Direction.WEST);
        alice.containerMenu = connMenu;
        h.assertTrue(connMenu.isConduitSide(Direction.WEST) && connMenu.isConduitSide(Direction.EAST)
                        && !connMenu.isConduitSide(Direction.NORTH),
                "A03: PipeConnectorMenu must mark both Pipe (WEST) and PipeValve (EAST) as conduit sides, and Chest (NORTH) as device");
        // A09 packet boundary: wrong containerId MUST be rejected with 0 changes and 0 outgoing State packets!
        var illegalCfg = new PipeConnectorConfig(PipeDistributionMode.FARTHEST_FIRST, 3, RedstoneMode.HIGH, true,
                List.of(Identifier.withDefaultNamespace("diamond")));
        alicePackets.clear();
        h.assertFalse(PipeConnectorPayload.handleConfigureSide(alice,
                        new PipeConnectorPayload.ConfigureSide(999, 1, Direction.NORTH, PipeSideOverride.DISABLED, PipeConnectorConfig.DEFAULT)),
                "A09: Wrong containerId must be rejected by PipeConnectorPayload.handleConfigureSide");
        h.assertTrue(rrSp2.sideOverride(Direction.NORTH) == PipeSideOverride.INSERT && alicePackets.isEmpty(),
                "A09: Rejected wrong containerId must leave pipe untouched and emit 0 State packets");
        // Attempt EXTRACT + filter on already-AUTO Pipe neighbor (WEST) via shared handler -> MUST normalize AND emit real State confirmation packet!
        alicePackets.clear();
        h.assertTrue(PipeConnectorPayload.handleConfigureSide(alice,
                        new PipeConnectorPayload.ConfigureSide(77, 1, Direction.WEST, PipeSideOverride.EXTRACT, illegalCfg)),
                "A03/A09: Matching containerId packet must be processed by handler");
        var westEcho = alicePackets.stream().filter(PipeConnectorPayload.State.class::isInstance)
                .map(PipeConnectorPayload.State.class::cast).findFirst().orElse(null);
        h.assertTrue(westEcho != null && westEcho.appliedSeq() == 1
                        && westEcho.sides().get(Direction.WEST.ordinal()).override() == PipeSideOverride.AUTO
                        && westEcho.sides().get(Direction.WEST.ordinal()).config().isDefault()
                        && rrSp2.sideOverride(Direction.WEST) == PipeSideOverride.AUTO
                        && rrSp2.connectorConfig(Direction.WEST).isDefault(),
                "A03/A09: Unchanged conduit normalization must transmit a real PipeConnectorPayload.State confirmation with appliedSeq=1");
        // Attempt INSERT + filter on axial PipeValve neighbor (EAST) -> MUST normalize AND emit State confirmation!
        alicePackets.clear();
        h.assertTrue(PipeConnectorPayload.handleConfigureSide(alice,
                new PipeConnectorPayload.ConfigureSide(77, 2, Direction.EAST, PipeSideOverride.INSERT, illegalCfg)),
                "A03: Matching containerId for EAST valve neighbor must be accepted by handler");
        var eastEcho = alicePackets.stream().filter(PipeConnectorPayload.State.class::isInstance)
                .map(PipeConnectorPayload.State.class::cast).findFirst().orElse(null);
        h.assertTrue(eastEcho != null && eastEcho.appliedSeq() == 2
                        && eastEcho.sides().get(Direction.EAST.ordinal()).override() == PipeSideOverride.AUTO
                        && eastEcho.sides().get(Direction.EAST.ordinal()).config().isDefault()
                        && rrSp2.sideOverride(Direction.EAST) == PipeSideOverride.AUTO
                        && rrSp2.connectorConfig(Direction.EAST).isDefault(),
                "A03: PipeValve neighbor must normalize INSERT+filter to AUTO+DEFAULT and transmit State confirmation");
        // A03 end-to-end DraftState test with a fresh PipeConnectorMenu & delayed server echoes:
        // NORTH (device) edited INSERT -> EXTRACT (seq=1), switch to SOUTH -> back to NORTH -> bump priority +2 (seq=2), resize onInit -> both survive!
        var freshConnMenu = new PipeConnectorMenu(79, alice.getInventory(), rrSp2, Direction.NORTH);
        alice.containerMenu = freshConnMenu;
        var connDraft = new PipeConnectorMenu.DraftState();
        connDraft.onInit(freshConnMenu);
        var dPkt1 = connDraft.recordLocalEdit(79, Direction.NORTH, PipeSideOverride.EXTRACT, PipeConnectorConfig.DEFAULT);
        connDraft.syncFromMenu(freshConnMenu, Direction.SOUTH);
        connDraft.syncFromMenu(freshConnMenu, Direction.NORTH);
        h.assertTrue(connDraft.overrideOf(Direction.NORTH) == PipeSideOverride.EXTRACT,
                "A03: Switching sides before confirmation must keep pending EXTRACT override on NORTH");
        var prio2Cfg = new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 2, RedstoneMode.IGNORED, false, List.of());
        var dPkt2 = connDraft.recordLocalEdit(79, Direction.NORTH, connDraft.overrideOf(Direction.NORTH), prio2Cfg);
        connDraft.onInit(freshConnMenu); // window resize before ack!
        h.assertTrue(connDraft.overrideOf(Direction.NORTH) == PipeSideOverride.EXTRACT
                        && connDraft.configOf(Direction.NORTH).priority() == 2,
                "A03: Resize init() before confirmation must preserve both EXTRACT and priority +2");
        alicePackets.clear();
        PipeConnectorPayload.handleConfigureSide(alice, dPkt1);
        var ack1 = alicePackets.stream().filter(PipeConnectorPayload.State.class::isInstance)
                .map(PipeConnectorPayload.State.class::cast).findFirst().orElseThrow();
        alicePackets.clear();
        PipeConnectorPayload.handleConfigureSide(alice, dPkt2);
        var ack2 = alicePackets.stream().filter(PipeConnectorPayload.State.class::isInstance)
                .map(PipeConnectorPayload.State.class::cast).findFirst().orElseThrow();
        freshConnMenu.acceptState(ack1);
        connDraft.syncFromMenu(freshConnMenu, Direction.NORTH);
        h.assertTrue(connDraft.overrideOf(Direction.NORTH) == PipeSideOverride.EXTRACT
                        && connDraft.configOf(Direction.NORTH).priority() == 2,
                "A03: Delayed ack1 must not overwrite newer local priority +2 draft");
        freshConnMenu.acceptState(ack2);
        connDraft.syncFromMenu(freshConnMenu, Direction.NORTH);
        h.assertTrue(rrSp2.sideOverride(Direction.NORTH) == PipeSideOverride.EXTRACT
                        && rrSp2.connectorConfig(Direction.NORTH).priority() == 2
                        && connDraft.overrideOf(Direction.NORTH) == PipeSideOverride.EXTRACT
                        && connDraft.configOf(Direction.NORTH).priority() == 2,
                "A03: Final ack2 must confirm EXTRACT + priority +2 on both server and client draft");
        // Device side (NORTH -> Chest) MUST apply non-default config cleanly!
        alice.containerMenu = connMenu;
        PipeConnectorPayload.handleConfigureSide(alice,
                new PipeConnectorPayload.ConfigureSide(77, 3, Direction.NORTH, PipeSideOverride.INSERT, illegalCfg));
        h.assertTrue(rrSp2.sideOverride(Direction.NORTH) == PipeSideOverride.INSERT
                        && rrSp2.connectorConfig(Direction.NORTH).equals(illegalCfg),
                "A03: Real device sink side must apply configured override and filter");
        alice.containerMenu = alice.inventoryMenu;
        // Reach loss & security change revoke stillValid / configureFromClient!
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)).add(30.0, 0.0, 0.0));
        h.assertFalse(connMenu.stillValid(alice), "A09: Out-of-reach player must fail PipeConnectorMenu.stillValid");
        connMenu.configureFromClient(alice, new PipeConnectorPayload.ConfigureSide(77, 4, Direction.NORTH, PipeSideOverride.DISABLED, PipeConnectorConfig.DEFAULT));
        h.assertTrue(rrSp2.sideOverride(Direction.NORTH) == PipeSideOverride.INSERT,
                "A09: Out-of-reach configureFromClient must be rejected");
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)));
        bob.setPos(Vec3.atCenterOf(h.absolutePos(rrSp2Pos)));
        var bobMenu = new PipeConnectorMenu(78, bob.getInventory(), rrSp2, Direction.NORTH);
        h.assertTrue(bobMenu.stillValid(bob), "A09: Bob has access while pipe is PUBLIC");
        h.assertTrue(rrSp2.setSecurityMode(alice, SecurityMode.PRIVATE), "Alice switches pipe to PRIVATE");
        h.assertFalse(bobMenu.stillValid(bob), "A09: Security switch to PRIVATE must immediately revoke Bob's stillValid");
        h.assertFalse(rrSp2.setSecurityMode(bob, SecurityMode.PUBLIC), "A09: Unauthorized Bob cannot change security");

        // === A09: Configured Passive Push Matrix for Item, Fluid, AND Gas (entry & dest Redstone + Whitelist/Blacklist) ===
        // Restore ironA space after multi-tier fill test and test Item passive push with entry Redstone HIGH + entry Blacklist [dirt]
        ironA.clearContent();
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrEntryPos)));
        rrEntry.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.HIGH, false,
                        List.of(Identifier.withDefaultNamespace("dirt"))));
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COAL), 4, tx) == 0,
                    "A09: Item passive push must respect entry Redstone HIGH (unpowered -> 0)");
        }
        h.setBlock(rrEntryPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.DIRT), 4, tx) == 0,
                    "A09: Item passive push must respect entry Blacklist [dirt]");
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COAL), 4, tx) == 4,
                    "A09: Item passive push must deliver allowed resource when Redstone HIGH is powered");
            tx.commit();
        }
        h.setBlock(rrEntryPos.above(), Blocks.AIR.defaultBlockState());

        // Fluid passive push with configured entry (Redstone HIGH) and dest (Whitelist [water])
        BlockPos fpPushPos = new BlockPos(1, 2, 4);
        BlockPos ftPushDst = new BlockPos(2, 2, 4);
        h.setBlock(fpPushPos, ModContent.FLUID_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(ftPushDst, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var fpPush = h.getBlockEntity(fpPushPos, TransportPipeBlockEntity.class);
        var ftDst = h.getBlockEntity(ftPushDst, ChemicalTankBlockEntity.class);
        fpPush.placedBy(alice); fpPush.setSecurityMode(alice, SecurityMode.PUBLIC);
        ftDst.placedBy(alice, ItemStack.EMPTY); ftDst.setSecurityMode(alice, SecurityMode.PUBLIC);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(fpPushPos)));
        fpPush.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.HIGH, false, List.of()));
        fpPush.setConnectorConfig(alice, Direction.EAST, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 1, RedstoneMode.IGNORED, true,
                        List.of(Identifier.withDefaultNamespace("water"))));
        var fluidPushCap = PipeNetwork.pipeFluidPushHandler(fpPush, Direction.WEST);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(fluidPushCap.insert(0, FluidResource.of(Fluids.WATER), 500, tx) == 0,
                    "A09: Fluid passive push must respect entry Redstone HIGH");
        }
        h.setBlock(fpPushPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(fluidPushCap.insert(0, FluidResource.of(Fluids.LAVA), 500, tx) == 0,
                    "A09: Fluid passive push must respect destination Whitelist [water]");
            h.assertTrue(fluidPushCap.insert(0, FluidResource.of(Fluids.WATER), 500, tx) == 500,
                    "A09: Fluid passive push must deliver allowed Water when powered");
            tx.commit();
        }
        h.assertTrue(ftDst.storedAmount() == 500L, "A09: Fluid passive push destination must receive 500 mB");

        // Gas passive push with configured entry (Redstone LOW) and dest (Whitelist [rematter:oxygen])
        BlockPos gpPushPos = new BlockPos(1, 2, 6);
        BlockPos gtPushDst = new BlockPos(2, 2, 6);
        h.setBlock(gpPushPos, ModContent.GAS_PIPES.get(PipeTier.PRIMAL).get().defaultBlockState());
        h.setBlock(gtPushDst, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState()
                .setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var gpPush = h.getBlockEntity(gpPushPos, TransportPipeBlockEntity.class);
        var gtDst = h.getBlockEntity(gtPushDst, ChemicalTankBlockEntity.class);
        gpPush.placedBy(alice); gpPush.setSecurityMode(alice, SecurityMode.PUBLIC);
        gtDst.placedBy(alice, ItemStack.EMPTY); gtDst.setSecurityMode(alice, SecurityMode.PUBLIC);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(gpPushPos)));
        gpPush.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.LOW, false, List.of()));
        gpPush.setConnectorConfig(alice, Direction.EAST, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 1, RedstoneMode.IGNORED, true,
                        List.of(Identifier.fromNamespaceAndPath("rematter", "oxygen"))));
        var hydroKey = new SubstanceKey(SubstanceId.parse("rematter:hydrogen"), Phase.GAS);
        h.setBlock(gpPushPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(PipeNetwork.pushGasTransactional(level, h.absolutePos(gpPushPos), Direction.WEST,
                            PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, oxyKey, null, 500L, tx) == 0L,
                    "A09: Gas passive push must stay blocked in Redstone LOW when powered");
        }
        h.setBlock(gpPushPos.above(), Blocks.AIR.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(PipeNetwork.pushGasTransactional(level, h.absolutePos(gpPushPos), Direction.WEST,
                            PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, hydroKey, null, 500L, tx) == 0L,
                    "A09: Gas passive push must respect destination Whitelist [oxygen]");
            h.assertTrue(PipeNetwork.pushGasTransactional(level, h.absolutePos(gpPushPos), Direction.WEST,
                            PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, oxyKey, null, 500L, tx) == 500L,
                    "A09: Gas passive push must deliver allowed Oxygen in Redstone LOW when unpowered");
            tx.commit();
        }
        h.assertTrue(gtDst.storedAmount() == 500L, "A09: Gas passive push destination must receive 500 u");

        // === A09 (Destination-Only Redstone Isolation across ALL 3 media: open entry IGNORED, identical resource, ONLY destination arm toggles HIGH) ===
        // 1. Item destination-only Redstone HIGH (entry IGNORED on rrEntry, destination HIGH on rrSp1 NORTH/SOUTH)
        ironA.clearContent();
        ironB.clearContent();
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrEntryPos)));
        rrEntry.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO, PipeConnectorConfig.DEFAULT);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(rrSp1Pos)));
        rrSp1.setConnectorConfig(alice, Direction.NORTH, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.HIGH, false, List.of()));
        rrSp1.setConnectorConfig(alice, Direction.SOUTH, PipeSideOverride.DISABLED, PipeConnectorConfig.DEFAULT);
        h.setBlock(rrSp1Pos.above(), Blocks.AIR.defaultBlockState());
        long itemBudgetBeforeDest = rrEntry.remainingBudget(level.getGameTime());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COAL), 4, tx) == 0,
                    "A09: Item destination-only Redstone HIGH must block when unpowered (entry open)");
        }
        h.assertTrue(rrEntry.remainingBudget(level.getGameTime()) == itemBudgetBeforeDest && countChest(ironA) == 0,
                "A09: Blocked Item destination Redstone must spend 0 pipe budget");
        h.setBlock(rrSp1Pos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pushCap.insert(0, ItemResource.of(Items.COAL), 4, tx) == 4,
                    "A09: Item destination-only Redstone HIGH must deliver when powered");
            tx.commit();
        }
        h.assertTrue(countChest(ironA) == 4 && rrEntry.remainingBudget(level.getGameTime()) == itemBudgetBeforeDest - 4L,
                "A09: Powered Item destination Redstone must deliver 4 and spend exact 4 budget");
        h.setBlock(rrSp1Pos.above(), Blocks.AIR.defaultBlockState());

        // 2. Fluid destination-only Redstone HIGH (entry IGNORED on fpPush, ONLY dest arm EAST set to HIGH)
        h.setBlock(fpPushPos.above(), Blocks.AIR.defaultBlockState());
        alice.setPos(Vec3.atCenterOf(h.absolutePos(fpPushPos)));
        fpPush.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO, PipeConnectorConfig.DEFAULT);
        fpPush.setConnectorConfig(alice, Direction.EAST, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.HIGH, false, List.of()));
        long fluidBudgetBeforeDest = fpPush.remainingBudget(level.getGameTime());
        long ftBeforeDest = ftDst.storedAmount();
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(fluidPushCap.insert(0, FluidResource.of(Fluids.WATER), 500, tx) == 0,
                    "A09: Fluid destination-only Redstone HIGH must block when unpowered");
        }
        h.assertTrue(fpPush.remainingBudget(level.getGameTime()) == fluidBudgetBeforeDest && ftDst.storedAmount() == ftBeforeDest,
                "A09: Blocked Fluid destination Redstone must spend 0 budget");
        h.setBlock(fpPushPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(fluidPushCap.insert(0, FluidResource.of(Fluids.WATER), 500, tx) == 500,
                    "A09: Fluid destination-only Redstone HIGH must deliver when powered");
            tx.commit();
        }
        h.assertTrue(ftDst.storedAmount() == ftBeforeDest + 500L
                        && fpPush.remainingBudget(level.getGameTime()) == fluidBudgetBeforeDest - 500L,
                "A09: Powered Fluid destination Redstone must deliver 500 mB and spend exact 500 budget");
        h.setBlock(fpPushPos.above(), Blocks.AIR.defaultBlockState());

        // 3. Gas destination-only Redstone HIGH (entry IGNORED on gpPush, ONLY dest arm EAST set to HIGH)
        h.setBlock(gpPushPos.above(), Blocks.AIR.defaultBlockState());
        alice.setPos(Vec3.atCenterOf(h.absolutePos(gpPushPos)));
        gpPush.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.AUTO, PipeConnectorConfig.DEFAULT);
        gpPush.setConnectorConfig(alice, Direction.EAST, PipeSideOverride.INSERT,
                new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 0, RedstoneMode.HIGH, false, List.of()));
        long gasBudgetBeforeDest = gpPush.remainingBudget(level.getGameTime());
        long gtBeforeDest = gtDst.storedAmount();
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(PipeNetwork.pushGasTransactional(level, h.absolutePos(gpPushPos), Direction.WEST,
                            PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, oxyKey, null, 500L, tx) == 0L,
                    "A09: Gas destination-only Redstone HIGH must block when unpowered");
        }
        h.assertTrue(gpPush.remainingBudget(level.getGameTime()) == gasBudgetBeforeDest && gtDst.storedAmount() == gtBeforeDest,
                "A09: Blocked Gas destination Redstone must spend 0 budget");
        h.setBlock(gpPushPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(PipeNetwork.pushGasTransactional(level, h.absolutePos(gpPushPos), Direction.WEST,
                            PipeNetwork.AccessContext.ANONYMOUS_PUBLIC, oxyKey, null, 500L, tx) == 500L,
                    "A09: Gas destination-only Redstone HIGH must deliver when powered");
            tx.commit();
        }
        h.assertTrue(gtDst.storedAmount() == gtBeforeDest + 500L
                        && gpPush.remainingBudget(level.getGameTime()) == gasBudgetBeforeDest - 500L,
                "A09: Powered Gas destination Redstone must deliver 500 u and spend exact 500 budget");
        h.setBlock(gpPushPos.above(), Blocks.AIR.defaultBlockState());

        // === A07: Adapter Flange selection & collision VoxelShape covers 8x8 rim across ALL 6 directions ===
        BlockPos shapePipePos = new BlockPos(5, 3, 5);
        h.setBlock(shapePipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        for (Direction d : Direction.values()) {
            h.setBlock(shapePipePos.relative(d), Blocks.CHEST.defaultBlockState());
        }
        var shapePipe = h.getBlockEntity(shapePipePos, TransportPipeBlockEntity.class);
        shapePipe.placedBy(alice);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(shapePipePos));
        BlockState spState = level.getBlockState(h.absolutePos(shapePipePos));
        // Plain AUTO arms must NOT occupy outer flange rim (e.g. x=4.5/16, y=4.5/16, z=0.5/16 on NORTH)
        var baseShape = spState.getShape(level, h.absolutePos(shapePipePos));
        h.assertFalse(baseShape.toAabbs().stream().anyMatch(b -> b.contains(4.5 / 16.0, 4.5 / 16.0, 0.5 / 16.0)),
                "A07: Plain AUTO pipe arm must not extend to 8x8 flange rim");
        alice.setPos(Vec3.atCenterOf(h.absolutePos(shapePipePos)));
        for (Direction d : Direction.values()) {
            PipeSideOverride ov = d.ordinal() % 3 == 0 ? PipeSideOverride.EXTRACT
                    : (d.ordinal() % 3 == 1 ? PipeSideOverride.INSERT : PipeSideOverride.AUTO);
            PipeConnectorConfig cfg = ov == PipeSideOverride.AUTO
                    ? new PipeConnectorConfig(PipeDistributionMode.ROUND_ROBIN, 1, RedstoneMode.IGNORED, false, List.of())
                    : PipeConnectorConfig.DEFAULT;
            shapePipe.setConnectorConfig(alice, d, ov, cfg);
        }
        BlockState spState2 = level.getBlockState(h.absolutePos(shapePipePos));
        var flangeShape = spState2.getShape(level, h.absolutePos(shapePipePos));
        var flangeColl = spState2.getCollisionShape(level, h.absolutePos(shapePipePos));
        double[][] probePts = {
                {4.5 / 16.0, 0.5 / 16.0, 4.5 / 16.0},   // DOWN
                {4.5 / 16.0, 15.5 / 16.0, 4.5 / 16.0},  // UP
                {4.5 / 16.0, 4.5 / 16.0, 0.5 / 16.0},   // NORTH
                {4.5 / 16.0, 4.5 / 16.0, 15.5 / 16.0},  // SOUTH
                {0.5 / 16.0, 4.5 / 16.0, 4.5 / 16.0},   // WEST
                {15.5 / 16.0, 4.5 / 16.0, 4.5 / 16.0},  // EAST
        };
        for (int i = 0; i < 6; i++) {
            double px = probePts[i][0], py = probePts[i][1], pz = probePts[i][2];
            h.assertTrue(flangeShape.toAabbs().stream().anyMatch(b -> b.contains(px, py, pz))
                            && flangeColl.toAabbs().stream().anyMatch(b -> b.contains(px, py, pz)),
                    "A07: Adapter flange shape & collision must include outer 8x8 rim for direction " + Direction.values()[i]);
        }

        // === A04 (live BE): Mixed valid + malformed connector side locks pipe & preserves entire connectors NBT verbatim ===
        CompoundTag mixedConn = new CompoundTag();
        mixedConn.putInt("schema", 1);
        CompoundTag cmap = new CompoundTag();
        CompoundTag goodNorth = new CompoundTag();
        goodNorth.putInt("priority", 2);
        cmap.put("north", goodNorth);
        CompoundTag badSouth = new CompoundTag();
        ListTag overNorm = new ListTag();
        overNorm.add(net.minecraft.nbt.StringTag.valueOf("a".repeat(247)));
        badSouth.put("filters", overNorm);
        cmap.put("south", badSouth);
        mixedConn.put("connectors", cmap);
        shapePipe.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), mixedConn));
        CompoundTag resavedMixed = shapePipe.saveCustomOnly(level.registryAccess());
        h.assertTrue(shapePipe.locked()
                        && resavedMixed.getCompoundOrEmpty("connectors").equals(cmap),
                "A04: Mixed valid+247-char unprefixed filter side must lock Pipe and preserve full raw connectors tag verbatim!");

        h.succeed();
    }

    /** Rev-2 Audit B Regressions: B-01..B-13 end-to-end live server verification. */
    private static void rev2AuditBRegressions(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var alicePacketsB = new java.util.ArrayList<net.minecraft.network.protocol.common.custom.CustomPacketPayload>();
        ServerPlayer alice = makeCapturingServerPlayer(level, UUID.randomUUID(), "Rev2AliceB", alicePacketsB);
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "Rev2BobB");
        int quiet = Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

        // === B-01: Fluid Pump refuses Survival, Creative & Wrench removal while holding 1 / 1,000 / 16,000 mB; succeeds at 0 mB ===
        BlockPos b01Pos = new BlockPos(1, 2, 1);
        BlockPos absB01 = h.absolutePos(b01Pos);
        h.setBlock(b01Pos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var b01Pump = h.getBlockEntity(b01Pos, FluidPumpBlockEntity.class);
        b01Pump.placedBy(alice, ItemStack.EMPTY);
        b01Pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 2));
        b01Pump.setItem(FluidPumpBlockEntity.SLOT_EFFICIENCY, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 1));
        alice.setPos(Vec3.atCenterOf(absB01).add(0.0, 0.0, -1.5));
        ItemStack wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
        for (int tries = 0; tries < 6 && MatterWrenchItem.mode(wrench) != WrenchMode.DISMANTLE; tries++) {
            MatterWrenchItem.cycleMode(wrench, alice, level);
        }
        h.assertTrue(MatterWrenchItem.mode(wrench) == WrenchMode.DISMANTLE, "B-01: Wrench must be in DISMANTLE mode");
        for (int testAmt : new int[]{1, 1_000, 16_000}) {
            b01Pump.clearTank();
            CompoundTag fillTag = b01Pump.saveCustomOnly(level.registryAccess());
            ListTag tankStacks = new ListTag();
            CompoundTag fsEntry = new CompoundTag();
            fsEntry.putString("id", "minecraft:lava");
            fsEntry.putInt("amount", testAmt);
            tankStacks.add(fsEntry);
            CompoundTag tankTag = new CompoundTag();
            tankTag.put("stacks", tankStacks);
            fillTag.put("tank", tankTag);
            b01Pump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), fillTag));
            h.assertTrue(!b01Pump.locked() && b01Pump.storedFluidAmount() == testAmt,
                    "B-01 setup must hold exact " + testAmt + " mB");
            BlockState st = level.getBlockState(absB01);
            // Survival BreakBlockEvent + canBreak must block
            h.assertFalse(MachineProtection.canBreak(level, absB01, st, b01Pump, alice),
                    "B-01: Survival canBreak must reject non-empty pump (" + testAmt + " mB)");
            // Creative onDestroyedByPlayer must block
            alice.setGameMode(GameType.CREATIVE);
            h.assertFalse(st.getBlock().onDestroyedByPlayer(st, level, absB01, alice, ItemStack.EMPTY, false, Fluids.EMPTY.defaultFluidState()),
                    "B-01: Creative break must reject non-empty pump (" + testAmt + " mB)");
            // Wrench DISMANTLE must block and keep upgrades + fluid
            alice.setGameMode(GameType.SURVIVAL);
            alice.setShiftKeyDown(false);
            var wr = WrenchInteractions.interact(alice, level, absB01, wrench, hit(h, b01Pos, Direction.NORTH));
            h.assertTrue(wr == InteractionResult.FAIL && level.getBlockState(absB01).getBlock() instanceof FluidPumpBlock
                            && b01Pump.storedFluidAmount() == testAmt && b01Pump.speedUpgrades() == 2,
                    "B-01: Wrench dismantle must FAIL and preserve fluid (" + testAmt + " mB) & upgrades");
        }
        // After clearTank() (0 mB), Wrench dismantle succeeds cleanly and returns pump + both upgrades!
        h.assertTrue(b01Pump.clearTank() && b01Pump.storedFluidAmount() == 0L, "B-01: clearTank empties pump");
        alice.getInventory().clearContent();
        alice.setShiftKeyDown(false);
        var wrOk = WrenchInteractions.interact(alice, level, absB01, wrench, hit(h, b01Pos, Direction.NORTH));
        h.assertTrue(wrOk.consumesAction() && level.getBlockState(absB01).isAir(),
                "B-01: Empty pump (0 mB) must dismantle cleanly via Wrench");

        // === B-02: Deferred physics around EntityPlaceEvent & atomic booking (LilyPad stays intact on veto AND on booking failure!) ===
        BlockPos wAnchor = new BlockPos(3, 1, 1);
        BlockPos wOuter = new BlockPos(4, 1, 1);
        BlockPos lilyPos = new BlockPos(4, 2, 1);
        BlockPos wPumpPos = new BlockPos(3, 2, 1);
        h.setBlock(wAnchor, Blocks.WATER.defaultBlockState());
        h.setBlock(wOuter, Blocks.WATER.defaultBlockState());
        h.setBlock(lilyPos, Blocks.LILY_PAD.defaultBlockState());
        h.setBlock(wPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var wPump = h.getBlockEntity(wPumpPos, FluidPumpBlockEntity.class);
        wPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) {
            wPump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        wPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        BlockPos absWOuter = h.absolutePos(wOuter);
        BlockPos absLily = h.absolutePos(lilyPos);
        AABB lilyDropBox = new AABB(absLily).inflate(2.0);
        level.getEntitiesOfClass(ItemEntity.class, lilyDropBox).forEach(ItemEntity::discard);

        // (a) EntityPlaceEvent cancels ALL Cobblestone placements -> LilyPad stays intact, 0 drops, 0 FE spent, 0 mB booked!
        BlockPos absWAnchor = h.absolutePos(wAnchor);
        long feBeforeVeto = wPump.energyStored();
        int[] vetoHits = {0};
        Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> vetoPlace = evt -> {
            if (evt.getPlacedBlock().is(Blocks.COBBLESTONE)
                    && (evt.getPos().equals(absWOuter) || evt.getPos().equals(absWAnchor))) {
                vetoHits[0]++;
                evt.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent.class, vetoPlace);
        try {
            for (int t = 0; t < 4; t++) wPump.serverTick();
            h.assertTrue(vetoHits[0] >= 1
                            && level.getBlockState(absLily).is(Blocks.LILY_PAD)
                            && level.getEntitiesOfClass(ItemEntity.class, lilyDropBox).isEmpty()
                            && level.getFluidState(absWOuter).isSource()
                            && level.getFluidState(absWAnchor).isSource()
                            && wPump.storedFluidAmount() == 0L && wPump.energyStored() == feBeforeVeto,
                    "B-02a: Cancelled EntityPlaceEvent must leave LilyPad intact with 0 drops, 0 FE spent, 0 mB! hits="
                            + vetoHits[0] + " amt=" + wPump.storedFluidAmount() + " fe=" + wPump.energyStored());
        } finally {
            NeoForge.EVENT_BUS.unregister(vetoPlace);
        }

        // (b) Booking failure after EntityPlaceEvent (drain FE inside EntityPlaceEvent listener) -> silent rollback, LilyPad stays intact!
        Consumer<net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent> failBooking = evt -> {
            if (evt.getPos().equals(absWOuter)) {
                // Corrupt booking condition synchronously inside EntityPlaceEvent by draining pump energy via NBT reload
                CompoundTag emptyFe = wPump.saveCustomOnly(level.registryAccess());
                emptyFe.putInt("energy", 0);
                wPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), emptyFe));
            }
        };
        NeoForge.EVENT_BUS.addListener(net.neoforged.neoforge.event.level.BlockEvent.EntityPlaceEvent.class, failBooking);
        try {
            for (int t = 0; t < 4; t++) wPump.serverTick();
            h.assertTrue(level.getBlockState(absLily).is(Blocks.LILY_PAD)
                            && level.getEntitiesOfClass(ItemEntity.class, lilyDropBox).isEmpty()
                            && level.getFluidState(absWOuter).isSource()
                            && wPump.storedFluidAmount() == 0L,
                    "B-02b: Booking failure after EntityPlaceEvent must silently restore water and leave LilyPad intact with 0 drops!");
        } finally {
            NeoForge.EVENT_BUS.unregister(failBooking);
        }

        // (c) Without interference, draining wOuter places Cobblestone and breaks LilyPad cleanly ONCE!
        try (var tx = Transaction.openRoot()) {
            wPump.energyHandler(Direction.EAST).insert(16_000, tx);
            tx.commit();
        }
        for (int t = 0; t < 4; t++) wPump.serverTick();
        List<ItemEntity> lilyDrops = level.getEntitiesOfClass(ItemEntity.class, lilyDropBox);
        h.assertTrue(level.getBlockState(absWOuter).is(Blocks.COBBLESTONE)
                        && !level.getBlockState(absLily).is(Blocks.LILY_PAD)
                        && lilyDrops.size() == 1 && wPump.storedFluidAmount() == 1_000L,
                "B-02c: Committed drain must place Cobblestone, book 1,000 mB, and break LilyPad cleanly once! drops=" + lilyDrops.size());
        lilyDrops.forEach(ItemEntity::discard);

        // === B-04: Flowing lava horizontal bridge, vertical bore keep-open, and Lava-over-Water negative check ===
        // Horizontal bridge: (1,1,4)=LAVA, (2,1,4)=FLOWING_LAVA, (3,1,4)=LAVA; pump at (1,2,4) -> drains (3,1,4) FIRST!
        BlockPos h1 = new BlockPos(1, 1, 4), h2 = new BlockPos(2, 1, 4), h3 = new BlockPos(3, 1, 4);
        BlockPos hPumpPos = new BlockPos(1, 2, 4);
        h.setBlock(h1, Blocks.LAVA.defaultBlockState());
        level.setBlock(h.absolutePos(h2), Blocks.LAVA.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1), quiet);
        h.setBlock(h3, Blocks.LAVA.defaultBlockState());
        h.setBlock(hPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var hPump = h.getBlockEntity(hPumpPos, FluidPumpBlockEntity.class);
        hPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { hPump.energyHandler(Direction.EAST).insert(16_000, tx); tx.commit(); }
        hPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 4; t++) hPump.serverTick();
        h.assertTrue(level.getBlockState(h.absolutePos(h3)).is(Blocks.COBBLESTONE) && level.getFluidState(h.absolutePos(h1)).isSource(),
                "B-04: Horizontal flowing lava bridge must be traversed via isSame and drain far source h3 first!");

        // Vertical LAVA(5,3,4) -> FLOWING_LAVA(5,2,4) -> LAVA(5,1,4): draining (5,3,4) keeps bore AIR!
        BlockPos vTop = new BlockPos(5, 3, 4), vMid = new BlockPos(5, 2, 4), vBot = new BlockPos(5, 1, 4), vPumpPos = new BlockPos(5, 4, 4);
        level.setBlock(h.absolutePos(vBot), Blocks.LAVA.defaultBlockState(), quiet);
        level.setBlock(h.absolutePos(vMid), Blocks.LAVA.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 8), quiet);
        level.setBlock(h.absolutePos(vTop), Blocks.LAVA.defaultBlockState(), quiet);
        h.setBlock(vPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var vPump = h.getBlockEntity(vPumpPos, FluidPumpBlockEntity.class);
        vPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { vPump.energyHandler(Direction.EAST).insert(16_000, tx); tx.commit(); }
        vPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 4; t++) vPump.serverTick();
        h.assertTrue(level.getBlockState(h.absolutePos(vTop)).isAir() && vPump.storedFluidAmount() == 1_000L,
                "B-04: Vertical LAVA over FLOWING_LAVA must keep 1x1 bore open (AIR)!");

        // Counter-check: isolated LAVA(6,2,6) directly over WATER(6,1,6) -> NOT same fluid -> seals bore with COBBLESTONE!
        BlockPos lwTop = new BlockPos(6, 2, 6), lwBot = new BlockPos(6, 1, 6), lwPumpPos = new BlockPos(6, 3, 6);
        level.setBlock(h.absolutePos(lwBot), Blocks.WATER.defaultBlockState(), quiet);
        level.setBlock(h.absolutePos(lwTop), Blocks.LAVA.defaultBlockState(), quiet);
        h.setBlock(lwPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        var lwPump = h.getBlockEntity(lwPumpPos, FluidPumpBlockEntity.class);
        lwPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { lwPump.energyHandler(Direction.EAST).insert(16_000, tx); tx.commit(); }
        lwPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 4; t++) lwPump.serverTick();
        h.assertTrue(level.getBlockState(h.absolutePos(lwTop)).is(Blocks.COBBLESTONE),
                "B-04: Different fluid (WATER) below LAVA must NOT keep bore open (must seal with COBBLESTONE)!");

        // === B-05 (Pass 3): (1) 5-source ridge basin, (2) 45x45x9 (18,224-source) giant basin with stone under center, (3) 300-block vetoed per-tick budget ===
        int lakeCx = 7842, lakeCz = 6842;
        for (int ox = -2; ox <= 2; ox++) {
            for (int oz = -2; oz <= 2; oz++) {
                level.getChunk(lakeCx + ox, lakeCz + oz);
            }
        }
        int cx0 = lakeCx * 16 + 8, cz0 = lakeCz * 16 + 8;

        // (1) Exact 5-source ridge basin:
        //   top (y=72): L(x=0), L(x=1), L(x=2)   |   bottom (y=71): L(x=0), STONE(x=1), L(x=2)   |   floor (y=70): STONE
        for (int rx = -1; rx <= 3; rx++) {
            for (int rz = -1; rz <= 1; rz++) {
                level.setBlock(new BlockPos(cx0 + rx, 70, cz0 + rz), Blocks.STONE.defaultBlockState(), quiet);
                if (rx == -1 || rx == 3 || rz == -1 || rz == 1) {
                    level.setBlock(new BlockPos(cx0 + rx, 71, cz0 + rz), Blocks.STONE.defaultBlockState(), quiet);
                    level.setBlock(new BlockPos(cx0 + rx, 72, cz0 + rz), Blocks.STONE.defaultBlockState(), quiet);
                }
            }
        }
        level.setBlock(new BlockPos(cx0, 71, cz0), Blocks.LAVA.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(cx0 + 1, 71, cz0), Blocks.STONE.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(cx0 + 2, 71, cz0), Blocks.LAVA.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(cx0, 72, cz0), Blocks.LAVA.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(cx0 + 1, 72, cz0), Blocks.LAVA.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(cx0 + 2, 72, cz0), Blocks.LAVA.defaultBlockState(), quiet);
        BlockPos ridgePumpPos = new BlockPos(cx0, 73, cz0);
        level.setBlock(ridgePumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        var ridgePump = (FluidPumpBlockEntity) level.getBlockEntity(ridgePumpPos);
        ridgePump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { ridgePump.energyHandler(Direction.EAST).insert(32_000, tx); tx.commit(); }
        ridgePump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 30; t++) {
            ridgePump.serverTick();
            h.assertTrue(ridgePump.lastTickScanExpansions() <= FluidPumpBlockEntity.SCAN_BUDGET_PER_TICK,
                    "B-05: Ridge scan must stay within 512/tick");
        }
        int ridgeLavaLeft = 0;
        for (int rx = 0; rx <= 2; rx++) {
            for (int ry = 71; ry <= 72; ry++) {
                if (!level.getFluidState(new BlockPos(cx0 + rx, ry, cz0)).isEmpty()) ridgeLavaLeft++;
            }
        }
        h.assertTrue(ridgePump.storedFluidAmount() == 5_000L && ridgeLavaLeft == 0,
                "B-05: 5-source ridge basin must drain ALL 5,000 mB with 0 lava left! amt="
                        + ridgePump.storedFluidAmount() + " left=" + ridgeLavaLeft);

        // (1b) Pass 3 B-05 Case A: Source A (depth 1) over Flowing Lava (LEVEL=8, depth 2, x=0) + side Source B (depth 2, x=1) over Stone (depth 3)!
        // No follow-up vertical source exists -> MUST drain B then A from current anchor (2,000 mB, 0 sources left)!
        int bx0 = cx0 + 8, bz0 = cz0;
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(new BlockPos(bx0 + dx, 70, bz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                if (dx == -1 || dx == 2 || dz == -1 || dz == 1) {
                    level.setBlock(new BlockPos(bx0 + dx, 71, bz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                    level.setBlock(new BlockPos(bx0 + dx, 72, bz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                }
            }
        }
        level.setBlock(new BlockPos(bx0 + 1, 72, bz0), Blocks.STONE.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(bx0, 72, bz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 1: Source A
        level.setBlock(new BlockPos(bx0, 71, bz0), Blocks.LAVA.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 8), quiet); // depth 2: Flowing
        level.setBlock(new BlockPos(bx0 + 1, 71, bz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 2: Source B
        BlockPos flow2PumpPos = new BlockPos(bx0, 73, bz0);
        level.setBlock(flow2PumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        var flow2Pump = (FluidPumpBlockEntity) level.getBlockEntity(flow2PumpPos);
        flow2Pump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { flow2Pump.energyHandler(Direction.EAST).insert(32_000, tx); tx.commit(); }
        flow2Pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 20; t++) flow2Pump.serverTick();
        h.assertTrue(flow2Pump.storedFluidAmount() == 2_000L
                        && !level.getFluidState(new BlockPos(bx0, 72, bz0)).isSource()
                        && !level.getFluidState(new BlockPos(bx0 + 1, 71, bz0)).isSource(),
                "B-05 Pass3: Source A over flowing lava + side Source B over stone must drain BOTH (2,000 mB)! amt=" + flow2Pump.storedFluidAmount());

        // (1c) Pass 3 B-05 Case B: Depth 64/65 boundary — Air at depths 1..63, Source A at depth 64, Source B at depth 65 -> MUST drain BOTH (2,000 mB)!
        int d64x = cx0 + 14, d64z = cz0;
        int d64PumpY = 140;
        for (int y = d64PumpY - 63; y < d64PumpY; y++) {
            level.setBlock(new BlockPos(d64x, y, d64z), Blocks.AIR.defaultBlockState(), quiet);
        }
        level.setBlock(new BlockPos(d64x, d64PumpY - 66, d64z), Blocks.STONE.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(d64x, d64PumpY - 65, d64z), Blocks.LAVA.defaultBlockState(), quiet); // depth 65
        level.setBlock(new BlockPos(d64x, d64PumpY - 64, d64z), Blocks.LAVA.defaultBlockState(), quiet); // depth 64
        BlockPos d64PumpPos = new BlockPos(d64x, d64PumpY, d64z);
        level.setBlock(d64PumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        var d64Pump = (FluidPumpBlockEntity) level.getBlockEntity(d64PumpPos);
        d64Pump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { d64Pump.energyHandler(Direction.EAST).insert(32_000, tx); tx.commit(); }
        d64Pump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 20; t++) d64Pump.serverTick();
        h.assertTrue(d64Pump.storedFluidAmount() == 2_000L
                        && !level.getFluidState(new BlockPos(d64x, d64PumpY - 64, d64z)).isSource()
                        && !level.getFluidState(new BlockPos(d64x, d64PumpY - 65, d64z)).isSource(),
                "B-05 Pass3: Depth 64/65 stacked sources must BOTH drain cleanly (2,000 mB)! amt=" + d64Pump.storedFluidAmount());

        // (1d) Pass 3 B-05 Case C (Positive flowing-shaft continuation):
        //   depth 1: Source A(x=0)  |  depth 2: Flowing(x=0) + side Source E(x=1)  |  depth 3: Source C(x=0) + side Source D(x=1)  |  depth 4: Stone
        int px0 = cx0 - 8, pz0 = cz0;
        for (int dx = -1; dx <= 2; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(new BlockPos(px0 + dx, 69, pz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                if (dx == -1 || dx == 2 || dz == -1 || dz == 1) {
                    for (int y = 70; y <= 72; y++) level.setBlock(new BlockPos(px0 + dx, y, pz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                }
            }
        }
        level.setBlock(new BlockPos(px0 + 1, 72, pz0), Blocks.STONE.defaultBlockState(), quiet);
        level.setBlock(new BlockPos(px0, 72, pz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 1: Source A
        level.setBlock(new BlockPos(px0, 71, pz0), Blocks.LAVA.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 8), quiet); // depth 2: Flowing
        level.setBlock(new BlockPos(px0 + 1, 71, pz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 2: Source E
        level.setBlock(new BlockPos(px0, 70, pz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 3: Source C (true vertical anchor!)
        level.setBlock(new BlockPos(px0 + 1, 70, pz0), Blocks.LAVA.defaultBlockState(), quiet); // depth 3: Source D
        BlockPos posContPumpPos = new BlockPos(px0, 73, pz0);
        level.setBlock(posContPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        var posContPump = (FluidPumpBlockEntity) level.getBlockEntity(posContPumpPos);
        posContPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { posContPump.energyHandler(Direction.EAST).insert(32_000, tx); tx.commit(); }
        posContPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        for (int t = 0; t < 30; t++) posContPump.serverTick();
        int contSourcesLeft = 0;
        for (int dx = 0; dx <= 1; dx++) {
            for (int y = 70; y <= 72; y++) {
                if (level.getFluidState(new BlockPos(px0 + dx, y, pz0)).isSource()) contSourcesLeft++;
            }
        }
        h.assertTrue(posContPump.storedFluidAmount() == 4_000L && contSourcesLeft == 0,
                "B-05 Pass3: Flowing shaft above true vertical follow-up source must drain all 4 sources (4,000 mB)! amt="
                        + posContPump.storedFluidAmount() + " left=" + contSourcesLeft);

        // (2) Exact 45x45x9 (18,224-source) giant lava basin with STONE directly under center anchor (cx0,64,cz0)!
        // Surround with Stone box (y=55 floor, dx/dz=+-23 walls) and drain continuously via adjacent Matter Void above pump.
        for (int dx = -23; dx <= 23; dx++) {
            for (int dz = -23; dz <= 23; dz++) {
                level.setBlock(new BlockPos(cx0 + dx, 55, cz0 + dz), Blocks.STONE.defaultBlockState(), quiet);
                boolean wall = Math.abs(dx) == 23 || Math.abs(dz) == 23;
                for (int y = 56; y <= 64; y++) {
                    BlockPos p = new BlockPos(cx0 + dx, y, cz0 + dz);
                    if (wall || (dx == 0 && dz == 0 && y == 63)) {
                        level.setBlock(p, Blocks.STONE.defaultBlockState(), quiet);
                    } else {
                        level.setBlock(p, Blocks.LAVA.defaultBlockState(), quiet);
                    }
                }
            }
        }
        BlockPos bigPumpPos = new BlockPos(cx0, 65, cz0);
        BlockPos bigVoidPos = new BlockPos(cx0 + 1, 65, cz0);
        level.setBlock(bigPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        level.setBlock(bigVoidPos, ModContent.MATTER_VOID.get().defaultBlockState(), quiet);
        var bigPump = (FluidPumpBlockEntity) level.getBlockEntity(bigPumpPos);
        var bigVoid = (MatterVoidBlockEntity) level.getBlockEntity(bigVoidPos);
        bigPump.placedBy(alice, ItemStack.EMPTY);
        bigPump.setSecurityMode(alice, SecurityMode.PUBLIC);
        bigVoid.placedBy(alice, ItemStack.EMPTY);
        bigVoid.setSecurityMode(alice, SecurityMode.PUBLIC);
        bigVoid.setPaused(false);
        bigPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        bigPump.setItem(FluidPumpBlockEntity.SLOT_EFFICIENCY, new ItemStack(ModContent.EFFICIENCY_UPGRADE.get(), 4));

        int maxExpansionsSeen = 0;
        boolean finishedBig = false;
        for (int t = 0; t < 85_000; t++) {
            if (bigPump.energyStored() < 4_000L) {
                try (var tx = Transaction.openRoot()) {
                    bigPump.energyHandler(Direction.EAST).insert(64_000, tx);
                    tx.commit();
                }
            }
            bigPump.serverTick();
            if (bigPump.lastTickScanExpansions() > maxExpansionsSeen) {
                maxExpansionsSeen = bigPump.lastTickScanExpansions();
            }
            if (t == 42) {
                // After 36 scan ticks + 4 cycle ticks, farthest corner must drain before center anchor!
                h.assertTrue(level.getFluidState(new BlockPos(cx0, 64, cz0)).isSource(),
                        "B-05: Center anchor must remain intact while draining giant 45x45x9 basin");
            }
            if (bigPump.statusKey().equals("no_fluid") && bigPump.storedFluidAmount() == 0L) {
                finishedBig = true;
                break;
            }
        }
        int bigLavaLeft = 0;
        for (int dx = -22; dx <= 22; dx++) {
            for (int dz = -22; dz <= 22; dz++) {
                for (int y = 56; y <= 64; y++) {
                    if (!level.getFluidState(new BlockPos(cx0 + dx, y, cz0 + dz)).isEmpty()) bigLavaLeft++;
                }
            }
        }
        h.assertTrue(finishedBig && bigVoid.voidedCount() == 18_224_000L && bigLavaLeft == 0
                        && maxExpansionsSeen <= FluidPumpBlockEntity.SCAN_BUDGET_PER_TICK,
                "B-05: 45x45x9 (18,224-source) giant basin must drain EVERY SINGLE source with <=512 expansions/tick! finished="
                        + finishedBig + " voided=" + bigVoid.voidedCount() + " left=" + bigLavaLeft + " maxExp=" + maxExpansionsSeen);

        // (3) B-05 P2 per-tick scan budget: 1 source + 299 flowing lava blocks (300 total) + vetoed BreakBlockEvent MUST expand <= 512 (exact 300, NEVER 600!)
        BlockPos budgetAnchor = new BlockPos(cx0, 76, cz0);
        BlockPos budgetPumpPos = new BlockPos(cx0, 77, cz0);
        int placedFlow = 0;
        for (int dx = 0; dx < 20; dx++) {
            for (int dz = 0; dz < 15; dz++) {
                BlockPos bp = new BlockPos(cx0 + dx, 76, cz0 + dz);
                if (dx == 0 && dz == 0) {
                    level.setBlock(bp, Blocks.LAVA.defaultBlockState(), quiet);
                } else {
                    level.setBlock(bp, Blocks.LAVA.defaultBlockState().setValue(net.minecraft.world.level.block.LiquidBlock.LEVEL, 1), quiet);
                    placedFlow++;
                }
            }
        }
        h.assertTrue(placedFlow == 299, "B-05 P2 setup must have exact 1 source + 299 flowing = 300 fluid blocks");
        level.setBlock(budgetPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState(), quiet);
        var pkPump = (FluidPumpBlockEntity) level.getBlockEntity(budgetPumpPos);
        pkPump.placedBy(alice, ItemStack.EMPTY);
        try (var tx = Transaction.openRoot()) { pkPump.energyHandler(Direction.EAST).insert(32_000, tx); tx.commit(); }
        pkPump.setItem(FluidPumpBlockEntity.SLOT_SPEED, new ItemStack(ModContent.SPEED_UPGRADE.get(), 4));
        long feBeforeBudgetVeto = pkPump.energyStored();
        Consumer<BreakBlockEvent> vetoBudgetSrc = evt -> {
            if (evt.getPos().equals(budgetAnchor)) evt.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(BreakBlockEvent.class, vetoBudgetSrc);
        try {
            int maxTickExp = 0;
            for (int t = 0; t < 8; t++) {
                pkPump.serverTick();
                if (pkPump.lastTickScanExpansions() > maxTickExp) maxTickExp = pkPump.lastTickScanExpansions();
            }
            h.assertTrue(maxTickExp == 300 && maxTickExp <= FluidPumpBlockEntity.SCAN_BUDGET_PER_TICK
                            && pkPump.storedFluidAmount() == 0L && pkPump.energyStored() == feBeforeBudgetVeto,
                    "B-05 P2: Vetoed 300-block scan must NEVER rescan in the same tick (maxExp must be 300 <= 512)! got maxExp=" + maxTickExp);
        } finally {
            NeoForge.EVENT_BUS.unregister(vetoBudgetSrc);
        }

        // === B-06: FluidPumpBlockEntity strict binary boolean bytes (0b/1b ok; 2b/-1b/string lock & preserve raw verbatim) ===
        for (String field : List.of("automation", "replace_drained")) {
            // Missing -> unlocked default true
            CompoundTag miss = new CompoundTag(); miss.putInt("schema", 1);
            pkPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), miss));
            h.assertFalse(pkPump.locked(), "B-06: Missing " + field + " must load unlocked");
            // 0b and 1b -> unlocked
            for (byte validB : new byte[]{0, 1}) {
                CompoundTag ok = new CompoundTag(); ok.putInt("schema", 1); ok.putByte(field, validB);
                pkPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), ok));
                h.assertFalse(pkPump.locked(), "B-06: " + field + "=" + validB + "b must load unlocked");
            }
            // 2b, -1b, and String -> MUST lock & preserve raw value verbatim!
            for (byte badB : new byte[]{2, -1}) {
                CompoundTag bad = new CompoundTag(); bad.putInt("schema", 1); bad.putByte(field, badB);
                pkPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), bad));
                h.assertTrue(pkPump.locked() && pkPump.saveCustomOnly(level.registryAccess()).getByteOr(field, (byte) 0) == badB,
                        "B-06: " + field + "=" + badB + "b must lock and preserve raw byte verbatim");
            }
            CompoundTag badStr = new CompoundTag(); badStr.putInt("schema", 1); badStr.putString(field, "true");
            pkPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badStr));
            h.assertTrue(pkPump.locked() && pkPump.saveCustomOnly(level.registryAccess()).getStringOr(field, "").equals("true"),
                    "B-06: " + field + "='true' string must lock and preserve raw string verbatim");
        }

        // === B-10 & Rev-3: FluidPumpBlock full-block ReMatter chassis, standard port-plate ModelData & Pause/Start switch ===
        BlockPos shpPumpPos = new BlockPos(1, 4, 1);
        h.setBlock(shpPumpPos, ModContent.FLUID_PUMP.get().defaultBlockState().setValue(FluidPumpBlock.FACING, Direction.NORTH));
        var shpPump = h.getBlockEntity(shpPumpPos, FluidPumpBlockEntity.class);
        shpPump.placedBy(alice, ItemStack.EMPTY);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(shpPumpPos)));
        for (Direction f : new Direction[]{Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST}) {
            level.setBlock(h.absolutePos(shpPumpPos),
                    ModContent.FLUID_PUMP.get().defaultBlockState().setValue(FluidPumpBlock.FACING, f), quiet);
            BlockState st = level.getBlockState(h.absolutePos(shpPumpPos));
            var shape = st.getShape(level, h.absolutePos(shpPumpPos));
            var coll = st.getCollisionShape(level, h.absolutePos(shpPumpPos));
            h.assertTrue(shape.equals(net.minecraft.world.phys.shapes.Shapes.block())
                            && coll.equals(net.minecraft.world.phys.shapes.Shapes.block()),
                    "B-10: FluidPump full-block ReMatter chassis must present full-block shape & collision for facing=" + f);
        }
        level.setBlock(h.absolutePos(shpPumpPos),
                ModContent.FLUID_PUMP.get().defaultBlockState().setValue(FluidPumpBlock.FACING, Direction.NORTH), quiet);
        // Standard port-plate ModelData reflects per-side changes cleanly (TOP, FRONT, BOTTOM permanently closed!)
        Integer initPlates = shpPump.getModelData().get(PortSides.PLATES);
        h.assertTrue(initPlates != null && PortSides.appearance(initPlates, MachinePortMode.Side.LEFT) == PortAppearance.AUTOMATIC
                        && PortSides.appearance(initPlates, MachinePortMode.Side.RIGHT) == PortAppearance.AUTOMATIC
                        && PortSides.appearance(initPlates, MachinePortMode.Side.BACK) == PortAppearance.AUTOMATIC
                        && PortSides.appearance(initPlates, MachinePortMode.Side.TOP) == PortAppearance.DISABLED
                        && PortSides.appearance(initPlates, MachinePortMode.Side.FRONT) == PortAppearance.DISABLED
                        && PortSides.appearance(initPlates, MachinePortMode.Side.BOTTOM) == PortAppearance.DISABLED,
                "B-10: FluidPump ModelData must publish standard port_plates roles on L/R/B only (TOP/FRONT/BOTTOM disabled)");
        h.assertFalse(shpPump.setPortMode(MachinePortMode.Side.TOP, MachinePortMode.FLUID_OUTPUT),
                "FluidPump must reject enabling TOP port");
        h.assertTrue(shpPump.energyHandler(Direction.UP) == null && shpPump.fluidHandler(Direction.UP) == null,
                "FluidPump must expose no handlers on TOP");
        shpPump.setPortMode(MachinePortMode.Side.LEFT, MachinePortMode.DISABLED);
        Integer disPlates = shpPump.getModelData().get(PortSides.PLATES);
        h.assertTrue(disPlates != null && PortSides.appearance(disPlates, MachinePortMode.Side.LEFT) == PortAppearance.DISABLED,
                "B-10: Disabling LEFT port must switch FluidPump port_plates appearance to DISABLED");
        shpPump.setPortMode(MachinePortMode.Side.LEFT, MachinePortMode.FLUID_OUTPUT);

        // Start / Pause switch: halts draining & FE spend immediately, persists via NBT & ConfigurationCard, resumes on Start!
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                h.setBlock(shpPumpPos.below().offset(dx, 0, dz), Blocks.WATER.defaultBlockState());
            }
        }
        var shpEnergy = shpPump.energyHandler(Direction.SOUTH);
        h.assertTrue(shpEnergy != null, "FluidPump BACK (SOUTH) energy handler must be live");
        try (var tx = Transaction.openRoot()) {
            shpEnergy.insert(16_000, tx);
            tx.commit();
        }
        var pumpMenu = new FluidPumpMenu(109, alice.getInventory(), shpPump);
        h.assertFalse(shpPump.paused(), "FluidPump starts running by default");
        h.assertTrue(pumpMenu.clickMenuButton(alice, FluidPumpMenu.TOGGLE_PAUSED), "Pause button must toggle paused on");
        h.assertTrue(shpPump.paused(), "FluidPump must now be paused");
        long feBeforePausedTicks = shpPump.energyStored();
        for (int t = 0; t < 25; t++) shpPump.serverTick();
        h.assertTrue(shpPump.storedFluidAmount() == 0L && shpPump.energyStored() == feBeforePausedTicks
                        && "paused".equals(shpPump.statusKey())
                        && !level.getBlockState(h.absolutePos(shpPumpPos)).getValue(FluidPumpBlock.ACTIVE),
                "Paused FluidPump must not pump, spend FE, or stay active; status=" + shpPump.statusKey());
        // Persist paused state across NBT save/load + reject corrupt paused tag
        CompoundTag savedPaused = shpPump.saveCustomOnly(level.registryAccess());
        h.assertTrue(savedPaused.getBooleanOr("paused", false), "FluidPump NBT must persist paused=true");
        CompoundTag badPaused = savedPaused.copy();
        badPaused.putByte("paused", (byte) 2);
        shpPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badPaused));
        h.assertTrue(shpPump.locked(), "Corrupt paused=2b must lock FluidPump raw NBT");
        shpPump.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), savedPaused));
        h.assertTrue(!shpPump.locked() && shpPump.paused(), "Valid paused=true NBT must restore paused state cleanly");
        // ConfigurationCard copies & pastes paused state cleanly
        var pumpCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        alice.setShiftKeyDown(true);
        var pumpHit = new BlockHitResult(Vec3.atCenterOf(h.absolutePos(shpPumpPos)), Direction.NORTH, h.absolutePos(shpPumpPos), false);
        ConfigurationCardInteractions.interact(alice, level, h.absolutePos(shpPumpPos), pumpCard, pumpHit);
        var pumpSetup = pumpCard.get(ConfigurationCardData.TYPE.get()).fluidPumpSetup().orElseThrow();
        h.assertTrue(pumpSetup.paused(), "ConfigurationCard must capture FluidPump paused=true");
        // Resume via menu button and confirm pumping resumes immediately
        h.assertTrue(pumpMenu.clickMenuButton(alice, FluidPumpMenu.TOGGLE_PAUSED) && !shpPump.paused(),
                "Start button must resume FluidPump");
        for (int t = 0; t < 25; t++) shpPump.serverTick();
        h.assertTrue(shpPump.storedFluidAmount() >= 1_000L && shpPump.energyStored() < feBeforePausedTicks,
                "Resumed FluidPump must pump water and consume FE");
        // Paste paused=true card back onto running pump
        alice.setShiftKeyDown(false);
        ConfigurationCardInteractions.interact(alice, level, h.absolutePos(shpPumpPos), pumpCard, pumpHit);
        h.assertTrue(shpPump.paused(), "ConfigurationCard paste must apply paused=true under MASK_MODE");
        shpPump.clearTank();
        for (int dx = 0; dx <= 1; dx++) {
            for (int dz = 0; dz <= 1; dz++) {
                h.setBlock(shpPumpPos.below().offset(dx, 0, dz), Blocks.AIR.defaultBlockState());
            }
        }

        // === B-08, B-09 & B-11: MatterVoid concurrent viewers, Rename split, rapid pipelining, TrashSlot tab lock & Guest Rename guards ===
        BlockPos mvPos = new BlockPos(3, 4, 1);
        h.setBlock(mvPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mv = h.getBlockEntity(mvPos, MatterVoidBlockEntity.class);
        mv.placedBy(alice, ItemStack.EMPTY);
        mv.setSecurityMode(alice, SecurityMode.PUBLIC);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)));
        bob.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)));
        var mvAlice = new MatterVoidMenu(101, alice.getInventory(), mv);
        var mvBob = new MatterVoidMenu(102, bob.getInventory(), mv);

        // Alice saves Blacklist [diamond] (rev 0 -> 1)
        var diamondId = Identifier.withDefaultNamespace("diamond");
        var emeraldId = Identifier.withDefaultNamespace("emerald");
        var goldId = Identifier.withDefaultNamespace("gold_ingot");
        mvAlice.configureFromClient(alice, new MatterVoidPayload.Configure(101, 0, 1, false, List.of(diamondId)));
        h.assertTrue(mv.filterRevision() == 1 && mv.filterIds().equals(List.of(diamondId)),
                "B-08: Alice filter save must advance revision to 1");
        // Unauthorized guest Bob rename must NOT change customName AND must NOT touch Alice's Blacklist!
        mvBob.renameFromClient(bob, "HackedVoid");
        h.assertTrue(mv.customName().isEmpty() && mv.filterIds().equals(List.of(diamondId)),
                "B-08/B-09: Unauthorized guest rename must fail cleanly without touching filter");
        // Owner Alice rename via dedicated Rename packet changes name WITHOUT touching Blacklist!
        mvAlice.renameFromClient(alice, "CleanTrash");
        h.assertTrue(mv.customName().equals("CleanTrash") && mv.filterIds().equals(List.of(diamondId)),
                "B-08: Dedicated Rename must update customName without touching Blacklist");
        // Bob sends stale Configure(expectedRev=0) -> REJECTED! Alice's [diamond] stays protected!
        mvBob.configureFromClient(bob, new MatterVoidPayload.Configure(102, 0, 1, false, List.of()));
        h.assertTrue(mv.filterIds().equals(List.of(diamondId)) && mv.filterRevision() == 1,
                "B-08: Stale Configure(expectedRev=0) must NEVER clobber newer Blacklist!");
        // Alice rapid-pipelines TWO edits starting from base rev=1 -> BOTH succeed cleanly (rev 1 -> 2 -> 3)!
        mvAlice.configureFromClient(alice, new MatterVoidPayload.Configure(101, 1, 2, false, List.of(diamondId, goldId)));
        mvAlice.configureFromClient(alice, new MatterVoidPayload.Configure(101, 1, 3, false, List.of(diamondId, goldId, emeraldId)));
        h.assertTrue(mv.filterRevision() == 3 && mv.filterIds().equals(List.of(diamondId, goldId, emeraldId)),
                "B-08: Same-viewer rapid pipelined edits must succeed cleanly! rev=" + mv.filterRevision());
        // Now Bob updates at rev 3 -> rev 4 ([emerald]); Alice sends two stale pipelined edits from base rev=3 -> BOTH rejected!
        mvBob.configureFromClient(bob, new MatterVoidPayload.Configure(102, 3, 2, false, List.of(emeraldId)));
        h.assertTrue(mv.filterRevision() == 4 && mv.filterIds().equals(List.of(emeraldId)), "B-08: Bob edit at current rev=3 succeeds");
        mvAlice.configureFromClient(alice, new MatterVoidPayload.Configure(101, 3, 4, false, List.of()));
        mvAlice.configureFromClient(alice, new MatterVoidPayload.Configure(101, 3, 5, false, List.of(goldId)));
        h.assertTrue(mv.filterRevision() == 4 && mv.filterIds().equals(List.of(emeraldId)),
                "B-08: Rapid stale burst from Alice after Bob's edit must NEVER clobber Bob's Blacklist!");

        // B-08 (Pass 3): Client MatterVoidMenu.DraftState across window resize init() + delayed server acks + Blacklist/Whitelist toggle!
        BlockPos mvResizePos = new BlockPos(3, 4, 3);
        h.setBlock(mvResizePos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mvR = h.getBlockEntity(mvResizePos, MatterVoidBlockEntity.class);
        mvR.placedBy(alice, ItemStack.EMPTY);
        mvR.setSecurityMode(alice, SecurityMode.PUBLIC);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(mvResizePos)));
        var mvRMenu = new MatterVoidMenu(103, alice.getInventory(), mvR);
        var mvDraft = new MatterVoidMenu.DraftState();
        mvDraft.onInit(mvRMenu);
        // Step 1: Add diamond (pkt1: rev=0, seq=1)
        var mvPkt1 = mvDraft.recordLocalEdit(103, false, List.of(diamondId));
        // Step 2: Window resize triggers init() BEFORE reply 1 arrives!
        mvDraft.onInit(mvRMenu);
        h.assertTrue(mvDraft.filterIds().equals(List.of(diamondId)),
                "B-08: Resize init() before ack must preserve unconfirmed diamond entry");
        // Step 3: Add gold before reply 1 arrives -> pkt2 carries BOTH [diamond, gold]!
        var mvPkt2 = mvDraft.recordLocalEdit(103, false, List.of(diamondId, goldId));
        alicePacketsB.clear();
        mvRMenu.configureFromClient(alice, mvPkt1);
        var mvAck1 = alicePacketsB.stream().filter(MatterVoidPayload.State.class::isInstance)
                .map(MatterVoidPayload.State.class::cast).findFirst().orElseThrow();
        alicePacketsB.clear();
        mvRMenu.configureFromClient(alice, mvPkt2);
        var mvAck2 = alicePacketsB.stream().filter(MatterVoidPayload.State.class::isInstance)
                .map(MatterVoidPayload.State.class::cast).findFirst().orElseThrow();
        // Delayed ack1 arrives first -> client keeps [diamond, gold]; then ack2 confirms both!
        mvRMenu.acceptState(mvAck1);
        mvDraft.syncFromMenu(mvRMenu);
        h.assertTrue(mvDraft.filterIds().equals(List.of(diamondId, goldId)),
                "B-08: Delayed ack1 must not overwrite pending [diamond, gold]");
        mvRMenu.acceptState(mvAck2);
        mvDraft.syncFromMenu(mvRMenu);
        h.assertTrue(mvDraft.filterIds().equals(List.of(diamondId, goldId))
                        && mvR.filterIds().equals(List.of(diamondId, goldId))
                        && mvDraft.baseRevision() == 2,
                "B-08: Both diamond & gold must survive resize + delayed acks on both client and server!");
        // Step 4: Toggle Blacklist -> Whitelist across resize + delayed ack!
        var mvPktMode = mvDraft.recordLocalEdit(103, true, mvDraft.filterIds());
        mvDraft.onInit(mvRMenu); // resize before mode ack!
        h.assertTrue(mvDraft.whitelist(), "B-08: Resize before ack must preserve Whitelist toggle");
        alicePacketsB.clear();
        mvRMenu.configureFromClient(alice, mvPktMode);
        var mvAckMode = alicePacketsB.stream().filter(MatterVoidPayload.State.class::isInstance)
                .map(MatterVoidPayload.State.class::cast).findFirst().orElseThrow();
        mvRMenu.acceptState(mvAckMode);
        mvDraft.syncFromMenu(mvRMenu);
        h.assertTrue(mvDraft.whitelist() && mvR.filterWhitelist() && mvR.filterIds().equals(List.of(diamondId, goldId)),
                "B-08: Whitelist toggle must survive resize & confirm cleanly on both client and server!");

        // B-11: MatterVoidMenu TrashSlot server-side tab lock
        var trashSlot = mvAlice.getSlot(0);
        h.assertTrue(mvAlice.clickMenuButton(alice, MatterVoidMenu.SELECT_TAB_FILTER), "B-11: Switch to FILTER tab on server");
        h.assertFalse(trashSlot.mayPlace(new ItemStack(Items.COBBLESTONE, 4)),
                "B-11: TrashSlot.mayPlace must return false when server activeTab != TAB_VOID");
        long voidedBefore = mv.voidedCount();
        trashSlot.set(new ItemStack(Items.COBBLESTONE, 4));
        h.assertTrue(mv.voidedCount() == voidedBefore,
                "B-11: TrashSlot.set must NOT void items while server activeTab == TAB_FILTER");
        h.assertTrue(mvAlice.clickMenuButton(alice, MatterVoidMenu.SELECT_TAB_VOID), "B-11: Switch back to VOID tab");
        h.assertTrue(trashSlot.mayPlace(new ItemStack(Items.COBBLESTONE, 4)),
                "B-11: TrashSlot.mayPlace must allow non-blacklisted item on TAB_VOID");
        trashSlot.set(new ItemStack(Items.COBBLESTONE, 4));
        h.assertTrue(mv.voidedCount() == voidedBefore + 4L, "B-11: TrashSlot must void items on TAB_VOID");

        // B-09: Guest rename rejected on FluidPumpMenu, StorageBinMenu, and ChargingPadMenu too!
        BlockPos padPos = new BlockPos(4, 4, 1);
        BlockPos binB07Pos = new BlockPos(5, 4, 1);
        h.setBlock(padPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        h.setBlock(binB07Pos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState()
                .setValue(StorageBinBlock.FACING, Direction.NORTH));
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        var binB07 = h.getBlockEntity(binB07Pos, StorageBinBlockEntity.class);
        pad.placedBy(alice, ItemStack.EMPTY); pad.setSecurityMode(alice, SecurityMode.PUBLIC);
        binB07.placedBy(alice, ItemStack.EMPTY); binB07.setSecurityMode(alice, SecurityMode.PUBLIC);
        shpPump.setSecurityMode(alice, SecurityMode.PUBLIC);
        shpPump.setCustomName("OwnerPump");
        pad.setCustomName("OwnerPad");
        binB07.setCustomName("OwnerBin");
        bob.setPos(Vec3.atCenterOf(h.absolutePos(shpPumpPos)));
        new FluidPumpMenu(110, bob.getInventory(), shpPump).renameFromClient(bob, "GuestPump");
        bob.setPos(Vec3.atCenterOf(h.absolutePos(padPos)));
        new ChargingPadMenu(111, bob.getInventory(), pad).renameFromClient(bob, "GuestPad");
        bob.setPos(Vec3.atCenterOf(h.absolutePos(binB07Pos)));
        new StorageBinMenu(112, bob.getInventory(), binB07).renameFromClient(bob, "GuestBin");
        h.assertTrue(shpPump.customName().equals("OwnerPump")
                        && pad.customName().equals("OwnerPad")
                        && binB07.customName().equals("OwnerBin"),
                "B-09: Unauthorized guest renames must be rejected across Pump, Pad, and Bin menus!");

        // === B-13: Unloaded-chunk stillValid returns false WITHOUT loading the chunk ===
        int unlCx = 7850, unlCz = 6850;
        h.assertTrue(level.getChunkSource().getChunkNow(unlCx, unlCz) == null, "B-13: Target chunk must start unloaded");
        BlockPos unlPos = new BlockPos(unlCx * 16 + 4, 64, unlCz * 16 + 4);
        alice.setPos(Vec3.atCenterOf(unlPos));
        var unlPump = new FluidPumpBlockEntity(unlPos, ModContent.FLUID_PUMP.get().defaultBlockState());
        unlPump.setLevel(level);
        var unlBin = new StorageBinBlockEntity(unlPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        unlBin.setLevel(level);
        var unlPad = new ChargingPadBlockEntity(unlPos, ModContent.CHARGING_PAD.get().defaultBlockState());
        unlPad.setLevel(level);
        var unlVoid = new MatterVoidBlockEntity(unlPos, ModContent.MATTER_VOID.get().defaultBlockState());
        unlVoid.setLevel(level);
        h.assertFalse(unlPump.stillValid(alice) || unlBin.stillValid(alice) || unlPad.stillValid(alice) || unlVoid.stillValid(alice),
                "B-13: Unloaded-chunk stillValid must return false for all four new device BEs");
        h.assertTrue(level.getChunkSource().getChunkNow(unlCx, unlCz) == null,
                "B-13: stillValid on unloaded chunk MUST NOT synchronously load the chunk!");

        // === B-07: Storage Bin double-click window bound to exact first ItemResource, player-scoped & expires after 10 ticks ===
        alice.setPos(Vec3.atCenterOf(h.absolutePos(binB07Pos)).add(0.0, 0.0, -1.5));
        bob.setPos(Vec3.atCenterOf(h.absolutePos(binB07Pos)).add(0.0, 0.0, -1.5));
        alice.getInventory().clearContent();
        alice.getInventory().setSelectedSlot(0);
        alice.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 4));
        alice.getInventory().setItem(1, new ItemStack(Items.GOLD_INGOT, 16));
        alice.getInventory().setItem(2, new ItemStack(Items.GOLD_INGOT, 16));
        h.assertTrue(binB07.insertFromPlayerHand(alice, InteractionHand.MAIN_HAND) && binB07.storedCount() == 4,
                "B-07: Initial Iron deposit succeeds and opens double-click window for Iron");
        h.assertFalse(binB07.hasActiveDoubleClickWindow(bob), "B-07: Stranger Bob must not inherit Alice's double-click window");
        // Automation empties Iron and replaces Bin with Gold within 10 ticks!
        try (var tx = Transaction.openRoot()) {
            binB07.extractInternal(ItemResource.of(Items.IRON_INGOT), 4, tx);
            binB07.insertInternal(ItemResource.of(Items.GOLD_INGOT), 2, tx);
            tx.commit();
        }
        // Empty-hand second click by Alice MUST NOT trigger depositAllMatching for Gold!
        h.assertFalse(binB07.tryDoubleClickDeposit(alice),
                "B-07: Swapping Bin content from Iron to Gold must invalidate Alice's double-click window!");
        h.assertTrue(binB07.storedCount() == 2 && alice.getInventory().getItem(1).getCount() == 16
                        && alice.getInventory().getItem(2).getCount() == 16,
                "B-07: Alice's Gold stacks must remain untouched after resource swap");
        // Clicking with slot 1 (Gold) deposits ONLY slot 1 (16), NOT slot 2 (not a double-click for Gold!)
        alice.getInventory().setSelectedSlot(1);
        h.assertTrue(binB07.insertFromPlayerHand(alice, InteractionHand.MAIN_HAND), "B-07: Single Gold deposit succeeds");
        h.assertTrue(binB07.storedCount() == 18 && alice.getInventory().getItem(2).getCount() == 16,
                "B-07: First Gold click after Iron swap must deposit ONLY hand slot (16), leaving slot 2 untouched!");
        h.assertTrue(binB07.hasActiveDoubleClickWindow(alice), "B-07: Gold click opens fresh 10-tick window for Gold");

        // After 11 real game ticks, the 10-tick window must expire cleanly!
        h.runAfterDelay(11, () -> {
            h.assertFalse(binB07.hasActiveDoubleClickWindow(alice),
                    "B-07: Double-click window must expire strictly after 10 game ticks");
            h.succeed();
        });
    }

    /**
     * Rev-5 regressions:
     * 1. Transport Pipe Option 1: bare-hand right-click opens PipeConnectorMenu ONLY on device connector arms (EXTRACT/INSERT/CONFIGURED),
     *    returning PASS on plain pipe hubs and pipe-to-pipe arms; Sneak+Right-click still cycles sides everywhere.
     * 2. Bare-hand Sneak+Right-click port cycling works consistently on FluidPump, MatterVoid, ChargingPad, and StorageBin,
     *    while permanently closed sides (Pump FRONT/TOP/BOTTOM, Void FRONT, Pad non-BOTTOM) stay untouched.
     * 3. Storage Bin recessed display window hitbox: outer front rim opens GUI on right-click and breaks normally on left-click;
     *    display window extracts 1 on plain left-click, debounces within 4 ticks, and extracts 1 stack on Sneak+Left-click.
     * 4. Item Pipe real direction-aware hop flow sync: 3-pipe L-run records exact (fromDir, toDir, hopIndex) per pipe & syncs in getUpdateTag.
     */
    private static void rev5PipeFlowBinBoundsAndSneakPorts(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "Rev5Alice");

        // === 1. Item Pipe Option 1 UI open + 3-pipe L-shaped real flow-vector sync ===
        // SrcChest(1,2,2) -> Pipe0(2,2,2)[W->E, hop 0] -> Pipe1(3,2,2)[W->S, hop 1] -> Pipe2(3,2,3)[N->S, hop 2] -> SinkChest(3,2,4)
        BlockPos srcPos = new BlockPos(1, 2, 2);
        BlockPos p0Pos = new BlockPos(2, 2, 2);
        BlockPos p1Pos = new BlockPos(3, 2, 2);
        BlockPos p2Pos = new BlockPos(3, 2, 3);
        BlockPos sinkPos = new BlockPos(3, 2, 4);
        h.setBlock(srcPos, Blocks.CHEST.defaultBlockState());
        h.setBlock(p0Pos, ModContent.ITEM_PIPES.get(PipeTier.RESONANT).get().defaultBlockState());
        h.setBlock(p1Pos, ModContent.ITEM_PIPES.get(PipeTier.RESONANT).get().defaultBlockState());
        h.setBlock(p2Pos, ModContent.ITEM_PIPES.get(PipeTier.RESONANT).get().defaultBlockState());
        h.setBlock(sinkPos, Blocks.CHEST.defaultBlockState());
        var p0 = h.getBlockEntity(p0Pos, TransportPipeBlockEntity.class);
        var p1 = h.getBlockEntity(p1Pos, TransportPipeBlockEntity.class);
        var p2 = h.getBlockEntity(p2Pos, TransportPipeBlockEntity.class);
        p0.placedBy(alice); p1.placedBy(alice); p2.placedBy(alice);
        p0.setSideOverride(Direction.WEST, PipeSideOverride.EXTRACT);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(p0Pos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(p1Pos));
        TransportPipeBlock.refreshPipe(level, h.absolutePos(p2Pos));

        // Bare-hand normal right-click on Pipe1 (corner pipe-to-pipe hub, no device connectors) MUST return PASS and NOT open GUI!
        BlockPos absP1 = h.absolutePos(p1Pos);
        alice.setPos(Vec3.atCenterOf(absP1).add(0.0, 0.0, -1.5));
        alice.getInventory().clearContent();
        InteractionResult midClick = level.getBlockState(absP1).useWithoutItem(level, alice,
                new BlockHitResult(Vec3.atCenterOf(absP1), Direction.NORTH, absP1, false));
        h.assertTrue(midClick == InteractionResult.PASS && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Plain pipe hub bare-hand click must return PASS and NOT open PipeConnectorMenu!");
        // Pipe-to-pipe arm click on Pipe0 EAST (mode PIPE) MUST also return PASS!
        BlockPos absP0 = h.absolutePos(p0Pos);
        InteractionResult pipeArmClick = level.getBlockState(absP0).useWithoutItem(level, alice,
                new BlockHitResult(Vec3.atCenterOf(absP0).add(0.35, 0.0, 0.0), Direction.EAST, absP0, false));
        h.assertTrue(pipeArmClick == InteractionResult.PASS && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Pipe-to-pipe arm click must return PASS and NOT open PipeConnectorMenu!");
        // Device connector arm click on Pipe0 WEST (mode EXTRACT) MUST open PipeConnectorMenu!
        InteractionResult connClick = level.getBlockState(absP0).useWithoutItem(level, alice,
                new BlockHitResult(Vec3.atCenterOf(absP0).add(-0.38, 0.0, 0.0), Direction.WEST, absP0, false));
        h.assertTrue(connClick.consumesAction() && alice.containerMenu instanceof PipeConnectorMenu,
                "Rev5: Connected EXTRACT flange click must open PipeConnectorMenu!");
        alice.closeContainer();
        // Sneak+Right-click on plain pipe hub (Pipe1 NORTH) STILL toggles side override cleanly!
        alice.setShiftKeyDown(true);
        InteractionResult sneakPipe = level.getBlockState(absP1).useWithoutItem(level, alice,
                new BlockHitResult(Vec3.atCenterOf(absP1), Direction.NORTH, absP1, false));
        alice.setShiftKeyDown(false);
        h.assertTrue(sneakPipe.consumesAction() && p1.sideOverride(Direction.NORTH) != PipeSideOverride.AUTO,
                "Rev5: Bare-hand Sneak+Right-click must still toggle side mode on plain pipe hubs!");
        p1.setSideOverride(Direction.NORTH, PipeSideOverride.AUTO);

        // Extract items through the 3-pipe L-run and verify real direction-aware hop vectors!
        var srcChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(srcPos));
        var sinkChest = (ChestBlockEntity) level.getBlockEntity(h.absolutePos(sinkPos));
        srcChest.setItem(0, new ItemStack(Items.COPPER_INGOT, 16));
        h.assertTrue(PipeNetwork.tickItemExtract(level, p0), "Rev5: L-run extraction must succeed");
        h.assertTrue(countChest(sinkChest) == 16, "Rev5: Sink chest must receive 16 copper ingots");
        h.assertTrue(p0.displayFlowFrom() == Direction.WEST && p0.displayFlowTo() == Direction.EAST && p0.displayFlowHop() == 0,
                "Rev5: Pipe0 flow must be WEST->EAST hop 0, got " + p0.displayFlowFrom() + "->" + p0.displayFlowTo() + " #" + p0.displayFlowHop());
        h.assertTrue(p1.displayFlowFrom() == Direction.WEST && p1.displayFlowTo() == Direction.SOUTH && p1.displayFlowHop() == 1,
                "Rev5: Pipe1 corner flow must be WEST->SOUTH hop 1, got " + p1.displayFlowFrom() + "->" + p1.displayFlowTo() + " #" + p1.displayFlowHop());
        h.assertTrue(p2.displayFlowFrom() == Direction.NORTH && p2.displayFlowTo() == Direction.SOUTH && p2.displayFlowHop() == 2,
                "Rev5: Pipe2 flow must be NORTH->SOUTH hop 2, got " + p2.displayFlowFrom() + "->" + p2.displayFlowTo() + " #" + p2.displayFlowHop());
        CompoundTag p1Tag = p1.getUpdateTag(level.registryAccess());
        h.assertTrue(p1Tag.contains("display_flow") && p1Tag.getIntOr("display_flow", -1)
                        == TransportPipeBlockEntity.packFlow(Direction.WEST, Direction.SOUTH, 1),
                "Rev5: PUBLIC pipe update tag must serialize exact display_flow");
        p1.setSecurityMode(alice, SecurityMode.PRIVATE);
        h.assertFalse(p1.getUpdateTag(level.registryAccess()).contains("display_flow"),
                "Rev5: PRIVATE pipe update tag must never expose display_flow");

        // === 2. Bare-hand Sneak+Right-Click port cycling on Pump, Void, ChargingPad, StorageBin ===
        BlockPos pumpPos = new BlockPos(1, 2, 5);
        BlockPos voidPos = new BlockPos(3, 2, 5);
        BlockPos padPos = new BlockPos(5, 2, 5);
        BlockPos binPos = new BlockPos(5, 2, 2);
        h.setBlock(pumpPos, ModContent.FLUID_PUMP.get().defaultBlockState().setValue(FluidPumpBlock.FACING, Direction.NORTH));
        h.setBlock(voidPos, ModContent.MATTER_VOID.get().defaultBlockState().setValue(MatterVoidBlock.FACING, Direction.NORTH));
        h.setBlock(padPos, ModContent.CHARGING_PAD.get().defaultBlockState().setValue(ChargingPadBlock.FACING, Direction.NORTH));
        h.setBlock(binPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState().setValue(StorageBinBlock.FACING, Direction.NORTH));
        var pump = h.getBlockEntity(pumpPos, FluidPumpBlockEntity.class);
        var mv = h.getBlockEntity(voidPos, MatterVoidBlockEntity.class);
        var pad = h.getBlockEntity(padPos, ChargingPadBlockEntity.class);
        var bin = h.getBlockEntity(binPos, StorageBinBlockEntity.class);
        pump.placedBy(alice, ItemStack.EMPTY);
        mv.placedBy(alice, ItemStack.EMPTY);
        pad.placedBy(alice, ItemStack.EMPTY);
        bin.placedBy(alice, ItemStack.EMPTY);

        alice.setShiftKeyDown(true);
        // Pump EAST (=LEFT) cycles; TOP stays DISABLED
        alice.setPos(Vec3.atCenterOf(h.absolutePos(pumpPos)).add(0.0, 0.0, -1.5));
        var pumpLeftBefore = pump.portMode(MachinePortMode.Side.LEFT);
        level.getBlockState(h.absolutePos(pumpPos)).useWithoutItem(level, alice, hit(h, pumpPos, Direction.EAST));
        h.assertTrue(pump.portMode(MachinePortMode.Side.LEFT) != pumpLeftBefore && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Bare-hand Sneak+Right-click on FluidPump LEFT must cycle port without opening GUI!");
        level.getBlockState(h.absolutePos(pumpPos)).useWithoutItem(level, alice, hit(h, pumpPos, Direction.UP));
        h.assertTrue(pump.portMode(MachinePortMode.Side.TOP) == MachinePortMode.DISABLED && alice.containerMenu == alice.inventoryMenu,
                "Rev5: FluidPump TOP must stay permanently DISABLED on Sneak+Right-click!");

        // MatterVoid EAST (=LEFT) cycles; FRONT stays DISABLED
        alice.setPos(Vec3.atCenterOf(h.absolutePos(voidPos)).add(0.0, 0.0, -1.5));
        var voidLeftBefore = mv.portMode(MachinePortMode.Side.LEFT);
        level.getBlockState(h.absolutePos(voidPos)).useWithoutItem(level, alice, hit(h, voidPos, Direction.EAST));
        h.assertTrue(mv.portMode(MachinePortMode.Side.LEFT) != voidLeftBefore && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Bare-hand Sneak+Right-click on MatterVoid LEFT must cycle port without opening GUI!");
        level.getBlockState(h.absolutePos(voidPos)).useWithoutItem(level, alice, hit(h, voidPos, Direction.NORTH));
        h.assertTrue(mv.portMode(MachinePortMode.Side.FRONT) == MachinePortMode.DISABLED && alice.containerMenu == alice.inventoryMenu,
                "Rev5: MatterVoid FRONT must stay DISABLED on Sneak+Right-click!");

        // ChargingPad BOTTOM cycles; TOP stays DISABLED
        alice.setPos(Vec3.atCenterOf(h.absolutePos(padPos)).add(0.0, 0.0, -1.5));
        var padBottomBefore = pad.portMode(MachinePortMode.Side.BOTTOM);
        level.getBlockState(h.absolutePos(padPos)).useWithoutItem(level, alice, hit(h, padPos, Direction.DOWN));
        h.assertTrue(pad.portMode(MachinePortMode.Side.BOTTOM) != padBottomBefore && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Bare-hand Sneak+Right-click on ChargingPad BOTTOM must cycle port without opening GUI!");
        level.getBlockState(h.absolutePos(padPos)).useWithoutItem(level, alice, hit(h, padPos, Direction.UP));
        h.assertTrue(pad.portMode(MachinePortMode.Side.TOP) == MachinePortMode.DISABLED && alice.containerMenu == alice.inventoryMenu,
                "Rev5: ChargingPad TOP must stay DISABLED on Sneak+Right-click!");

        // StorageBin EAST (=LEFT) cycles port mode on Sneak+Right-click!
        BlockPos absBin = h.absolutePos(binPos);
        alice.setPos(Vec3.atCenterOf(absBin).add(0.0, 0.0, -1.5));
        var binLeftBefore = bin.sideMode(MachinePortMode.Side.LEFT);
        level.getBlockState(absBin).useWithoutItem(level, alice, hit(h, binPos, Direction.EAST));
        h.assertTrue(bin.sideMode(MachinePortMode.Side.LEFT) != binLeftBefore && alice.containerMenu == alice.inventoryMenu,
                "Rev5: Bare-hand Sneak+Right-click on StorageBin LEFT must cycle port without opening GUI!");
        alice.setShiftKeyDown(false);

        // === 3. Storage Bin display-only Mekanism bounds + flipped 1 / Shift-64 + 4-tick debounce ===
        for (Direction f : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST}) {
            h.assertTrue(StorageBinBlock.isInsideDisplayWindow(absBin, f, Vec3.atCenterOf(absBin)),
                    "Rev5: Display center must be inside display window for " + f);
            h.assertFalse(StorageBinBlock.isInsideDisplayWindow(absBin, f,
                    new Vec3(absBin.getX() + 0.5, absBin.getY() + 14.5 / 16.0, absBin.getZ() + 0.5)),
                    "Rev5: Top bezel must be outside display window for " + f);
            h.assertFalse(StorageBinBlock.isInsideDisplayWindow(absBin, f,
                    new Vec3(absBin.getX() + 0.5, absBin.getY() + 1.5 / 16.0, absBin.getZ() + 0.5)),
                    "Rev5: Bottom bezel must be outside display window for " + f);
        }
        try (var tx = Transaction.openRoot()) {
            bin.insertInternal(ItemResource.of(Items.IRON_INGOT), 100, tx);
            tx.commit();
        }
        alice.getInventory().clearContent();
        alice.getInventory().setSelectedSlot(0);
        alice.getInventory().setItem(0, new ItemStack(Items.IRON_INGOT, 8));
        BlockState binState = level.getBlockState(absBin);

        // Clicking front OUTER RIM (x=0.05, y=0.08 on NORTH face) with matching iron must NOT deposit -> defers to GUI!
        BlockHitResult rimHit = new BlockHitResult(new Vec3(absBin.getX() + 0.05, absBin.getY() + 0.08, absBin.getZ()),
                Direction.NORTH, absBin, false);
        InteractionResult rimItem = binState.useItemOn(alice.getMainHandItem(), level, alice, InteractionHand.MAIN_HAND, rimHit);
        h.assertTrue(rimItem == InteractionResult.TRY_WITH_EMPTY_HAND && bin.storedCount() == 100,
                "Rev5: Front outer rim right-click must NOT deposit; count=" + bin.storedCount());
        InteractionResult rimOpen = binState.useWithoutItem(level, alice, rimHit);
        h.assertTrue(rimOpen.consumesAction() && alice.containerMenu instanceof StorageBinMenu,
                "Rev5: Front outer rim right-click must open StorageBinMenu!");
        alice.closeContainer();

        // Left-clicking front OUTER RIM must NOT cancel break and must NOT extract!
        alice.getInventory().clearContent();
        aimAt(alice, new Vec3(absBin.getX() + 0.05, absBin.getY() + 0.08, absBin.getZ()));
        var rimLeft = new PlayerInteractEvent.LeftClickBlock(alice, absBin, Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(rimLeft);
        h.assertFalse(rimLeft.isCanceled(), "Rev5: Left-clicking front outer rim must NOT cancel break!");
        h.assertTrue(bin.storedCount() == 100, "Rev5: Left-clicking front outer rim must NOT extract!");

        // Plain left-click inside DISPLAY WINDOW extracts EXACTLY 1 item!
        aimAt(alice, new Vec3(absBin.getX() + 0.5, absBin.getY() + 0.5, absBin.getZ()));
        var dispLeft1 = new PlayerInteractEvent.LeftClickBlock(alice, absBin, Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(dispLeft1);
        h.assertTrue(dispLeft1.isCanceled() && bin.storedCount() == 99,
                "Rev5: Plain left-click on display window must extract 1 item, left=" + bin.storedCount());

        // Immediate repeat left-click within same tick MUST be debounced (extracts 0) while STILL canceling break!
        var dispLeftBurst = new PlayerInteractEvent.LeftClickBlock(alice, absBin, Direction.NORTH,
                PlayerInteractEvent.LeftClickBlock.Action.START);
        StorageBinBlock.onLeftClickBlock(dispLeftBurst);
        h.assertTrue(dispLeftBurst.isCanceled() && bin.storedCount() == 99,
                "Rev5: Immediate repeat left-click within 4-tick cooldown must cancel break and extract 0, left=" + bin.storedCount());

        // After 5 real game ticks, Sneak+Left-Click on display window extracts 1 full stack (64 -> 35 left)!
        h.runAfterDelay(5, () -> {
            alice.setShiftKeyDown(true);
            aimAt(alice, new Vec3(absBin.getX() + 0.5, absBin.getY() + 0.5, absBin.getZ()));
            var dispSneakLeft = new PlayerInteractEvent.LeftClickBlock(alice, absBin, Direction.NORTH,
                    PlayerInteractEvent.LeftClickBlock.Action.START);
            StorageBinBlock.onLeftClickBlock(dispSneakLeft);
            alice.setShiftKeyDown(false);
            h.assertTrue(dispSneakLeft.isCanceled() && bin.storedCount() == 35,
                    "Rev5: Sneak+Left-Click on display window after cooldown must extract 1 stack (64), left=" + bin.storedCount());
            h.succeed();
        });
    }

    /**
     * Rev-6 live server GameTest:
     * 1. Matter Void safe Start/Pause default (paused=true blocks automated item/fluid/gas while keeping pipes connected & manual GUI trash working),
     * 2. Configuration Card pipe_connector copy/paste (matching medium, partial mask, conduit-arm rejection, owner-only security),
     * 3. ConfigurationCardMenu direct editor for all 5 new 0.58.0 card kinds (including closed-side STEP_SIDE guards).
     */
    private static void rev6VoidPausePipeCardAndEditor(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        ServerPlayer alice = makeServerPlayer(level, UUID.randomUUID(), "Rev6Alice");
        ServerPlayer bob = makeServerPlayer(level, UUID.randomUUID(), "Rev6Bob");

        // === 1. Matter Void safe default paused=true, pipes stay connected, manual trash works, toggle & Config Card ===
        BlockPos mvPos = new BlockPos(2, 2, 2);
        BlockPos mvPipePos = new BlockPos(3, 2, 2);
        h.setBlock(mvPos, ModContent.MATTER_VOID.get().defaultBlockState().setValue(MatterVoidBlock.FACING, Direction.NORTH));
        h.setBlock(mvPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        var mv = h.getBlockEntity(mvPos, MatterVoidBlockEntity.class);
        var mvPipe = h.getBlockEntity(mvPipePos, TransportPipeBlockEntity.class);
        mv.placedBy(alice, ItemStack.EMPTY);
        mv.setSecurityMode(alice, SecurityMode.PUBLIC);
        mvPipe.placedBy(alice);
        mvPipe.setSecurityMode(alice, SecurityMode.PUBLIC);
        TransportPipeBlock.refreshPipe(level, h.absolutePos(mvPipePos));

        h.assertTrue(mv.paused(), "Rev6: Newly placed Matter Void must default to paused=true for safety!");
        h.assertTrue(mvPipe.modeOn(Direction.WEST) == PipeConnectionMode.NORMAL,
                "Rev6: Item Pipe must remain connected (NORMAL) to paused Matter Void so players can wire before starting!");
        // Verify MatterVoidPayload.State codec carries paused boolean cleanly
        var mvStateBuf = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), level.registryAccess(), net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        var mvStateOut = new MatterVoidPayload.State(9, 2, 4, true, List.of(Identifier.withDefaultNamespace("dirt")),
                PortSides.sanitizeMatterVoidPorts(0), RedstoneMode.HIGH.ordinal(), true, true, 123L, "SafeVoid");
        MatterVoidPayload.State.CODEC.encode(mvStateBuf, mvStateOut);
        var mvStateIn = MatterVoidPayload.State.CODEC.decode(mvStateBuf);
        h.assertTrue(mvStateIn.paused() && mvStateOut.equals(mvStateIn),
                "Rev6: MatterVoidPayload.State codec must round-trip paused=true accurately!");
        // Hold item & fluid handler references BEFORE unpause and verify capacity, isValid, and insert flip cleanly on unpause (P2-03)!
        var heldItemH = mv.itemHandler(Direction.EAST);
        var heldFluidH = mv.fluidHandler(Direction.EAST);
        h.assertTrue(heldItemH != null && heldFluidH != null, "Rev6: Handlers must exist while paused");
        h.assertTrue(heldItemH.getCapacityAsLong(0, ItemResource.of(Items.DIRT)) == 0L
                        && !heldItemH.isValid(0, ItemResource.of(Items.DIRT))
                        && heldFluidH.getCapacityAsLong(0, FluidResource.of(Fluids.WATER)) == 0L
                        && !heldFluidH.isValid(0, FluidResource.of(Fluids.WATER)),
                "Rev6/P2-03: Held handlers must report capacity=0 and isValid=false while paused!");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(heldItemH.insert(0, ItemResource.of(Items.DIRT), 8, tx) == 0,
                    "Rev6: Paused Matter Void must reject automated item insertion!");
            h.assertTrue(heldFluidH.insert(0, FluidResource.of(Fluids.WATER), 1000, tx) == 0,
                    "Rev6: Paused Matter Void must reject automated fluid insertion!");
            h.assertTrue(mv.voidGasTransactional(Direction.EAST,
                    Identifier.fromNamespaceAndPath("rematter", "hydrogen"), null, 500L, tx) == 0L,
                    "Rev6: Paused Matter Void must reject automated gas disposal!");
            tx.commit();
        }
        // Manual GUI TrashSlot (Slot 0) remains intentionally usable while paused (still honoring Whitelist/Blacklist, P2-03)!
        mv.configureFilter(true, List.of(Identifier.withDefaultNamespace("dirt")), "");
        alice.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)));
        var mvMenu = new MatterVoidMenu(61, alice.getInventory(), mv);
        alice.containerMenu = mvMenu;
        var trashSlot = mvMenu.slots.getFirst();
        h.assertFalse(trashSlot.mayPlace(new ItemStack(Items.DIAMOND, 2)),
                "Rev6/P2-03: TrashSlot must reject non-whitelisted diamond while paused!");
        h.assertTrue(trashSlot.mayPlace(new ItemStack(Items.DIRT, 3)),
                "Rev6/P2-03: TrashSlot must allow whitelisted dirt while paused!");
        trashSlot.setByPlayer(new ItemStack(Items.DIRT, 3));
        h.assertTrue(mv.voidedCount() == 3L && trashSlot.getItem().isEmpty(),
                "Rev6/P2-03: TrashSlot.setByPlayer must dispose matching item while paused! voided=" + mv.voidedCount());

        // Negative TOGGLE_PAUSED checks (P2-03): Spectator, out-of-range, and unauthorized guest on PRIVATE!
        alice.setGameMode(GameType.SPECTATOR);
        h.assertFalse(mvMenu.clickMenuButton(alice, MatterVoidMenu.TOGGLE_PAUSED) || !mv.paused(),
                "Rev6/P2-03: Spectator must not toggle Matter Void pause!");
        alice.setGameMode(GameType.SURVIVAL);
        alice.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)).add(30.0, 0.0, 0.0));
        h.assertFalse(mvMenu.clickMenuButton(alice, MatterVoidMenu.TOGGLE_PAUSED) || !mv.paused(),
                "Rev6/P2-03: Out-of-reach player must not toggle Matter Void pause!");
        alice.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)));
        mv.setSecurityMode(alice, SecurityMode.PRIVATE);
        bob.setPos(Vec3.atCenterOf(h.absolutePos(mvPos)));
        var bobMvMenu = new MatterVoidMenu(610, bob.getInventory(), mv);
        h.assertFalse(bobMvMenu.clickMenuButton(bob, MatterVoidMenu.TOGGLE_PAUSED) || !mv.paused(),
                "Rev6/P2-03: Unauthorized guest Bob must not toggle Alice's PRIVATE Matter Void pause!");
        mv.setSecurityMode(alice, SecurityMode.PUBLIC);

        // Toggle via MatterVoidMenu button -> active -> held handlers immediately report capacity/isValid/insert!
        h.assertTrue(mvMenu.clickMenuButton(alice, MatterVoidMenu.TOGGLE_PAUSED) && !mv.paused(),
                "Rev6: MatterVoidMenu TOGGLE_PAUSED must unpause Matter Void!");
        h.assertTrue(heldItemH.getCapacityAsLong(0, ItemResource.of(Items.DIRT)) == 64L
                        && heldItemH.isValid(0, ItemResource.of(Items.DIRT))
                        && !heldItemH.isValid(0, ItemResource.of(Items.DIAMOND))
                        && heldFluidH.getCapacityAsLong(0, FluidResource.EMPTY) == 1_000_000L
                        && !heldFluidH.isValid(0, FluidResource.of(Fluids.WATER)),
                "Rev6/P2-03: Held item/fluid handlers must flip capacity (64 / 1_000_000) and isValid cleanly after unpause!");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(heldItemH.insert(0, ItemResource.of(Items.DIRT), 5, tx) == 5,
                    "Rev6: Unpaused Matter Void held handler must accept matching automated items!");
            tx.commit();
        }
        h.assertTrue(mv.voidedCount() == 8L, "Rev6: Expected 8 total voided after unpause, got " + mv.voidedCount());

        // P1-01: Strict ByteTag (0/1) on automation/filter_whitelist/paused & canonical filter length 246 vs 247 + empty path + dup IDs!
        CompoundTag savedActive = mv.saveCustomOnly(level.registryAccess());
        h.assertTrue(savedActive.contains("paused") && !savedActive.getBooleanOr("paused", true),
                "Rev6: Saved active Matter Void must persist paused=false!");
        BlockPos mvBadPos = new BlockPos(2, 2, 4);
        h.setBlock(mvBadPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mvBad = h.getBlockEntity(mvBadPos, MatterVoidBlockEntity.class);
        for (String boolKey : List.of("paused", "automation", "filter_whitelist")) {
            for (byte badByte : new byte[]{(byte) 2, (byte) -1}) {
                CompoundTag badTag = savedActive.copy();
                badTag.putByte(boolKey, badByte);
                mvBad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badTag));
                h.assertTrue(mvBad.locked(), "P1-01: Out-of-range ByteTag " + badByte + " on '" + boolKey + "' must lock BE!");
            }
        }
        // Unqualified 246-char path -> "minecraft:" + 246 = 256 -> loads cleanly & writeMenuInit succeeds!
        CompoundTag ok246 = savedActive.copy();
        ok246.putInt("filter_count", 1);
        ok246.putString("filter_0", "a".repeat(246));
        mvBad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), ok246));
        h.assertFalse(mvBad.locked(), "P1-01: 246-char unqualified path (256 canonical) must load cleanly!");
        var initBuf246 = new net.minecraft.network.RegistryFriendlyByteBuf(
                io.netty.buffer.Unpooled.buffer(), level.registryAccess(), net.neoforged.neoforge.network.connection.ConnectionType.NEOFORGE);
        mvBad.writeMenuInit(initBuf246);
        // Unqualified 247-char path -> "minecraft:" + 247 = 257 > 256 -> MUST stay locked!
        CompoundTag bad247 = savedActive.copy();
        bad247.putInt("filter_count", 1);
        bad247.putString("filter_0", "a".repeat(247));
        mvBad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), bad247));
        h.assertTrue(mvBad.locked(), "P1-01: 247-char unqualified path (257 canonical) must stay locked!");
        // Empty path ("minecraft:") and duplicate canonical ("stone" + "minecraft:stone") MUST stay locked!
        CompoundTag badEmptyPath = savedActive.copy();
        badEmptyPath.putInt("filter_count", 1);
        badEmptyPath.putString("filter_0", "minecraft:");
        mvBad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badEmptyPath));
        h.assertTrue(mvBad.locked(), "P1-01: Empty path 'minecraft:' must stay locked!");
        CompoundTag badDupCanon = savedActive.copy();
        badDupCanon.putInt("filter_count", 2);
        badDupCanon.putString("filter_0", "stone");
        badDupCanon.putString("filter_1", "minecraft:stone");
        mvBad.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badDupCanon));
        h.assertTrue(mvBad.locked(), "P1-01: Duplicate canonical IDs 'stone'/'minecraft:stone' must stay locked!");

        // P0-01: Corrupt Matter Void Config Card (MODE|FILTER with paused=false + empty-path OR dup canonical IDs, AND FILTER-only)
        // MUST fail WITHOUT claiming unowned destination, WITHOUT unpausing, and WITHOUT changing filter/counter/card!
        BlockPos mvUnownedPos = new BlockPos(2, 2, 7);
        h.setBlock(mvUnownedPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mvUnowned = h.getBlockEntity(mvUnownedPos, MatterVoidBlockEntity.class);
        BlockPos absMvUnowned = h.absolutePos(mvUnownedPos);
        alice.setPos(Vec3.atCenterOf(absMvUnowned));
        alice.setShiftKeyDown(false);
        CompoundTag baseActiveVoidCardTag = ConfigurationCardData.fromMatterVoid(
                new ConfigurationCardData.MatterVoidSetup(true, List.of(), PortSides.sanitizeMatterVoidPorts(0),
                        RedstoneMode.IGNORED, true, false, SecurityMode.PUBLIC)).copyTag();
        for (List<String> badIds : List.of(List.of("minecraft:"), List.of("stone", "minecraft:stone"))) {
            for (int testMask : new int[]{ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_FILTER, ConfigurationCardData.MASK_FILTER}) {
                CompoundTag badCardTag = baseActiveVoidCardTag.copy();
                var badList = new ListTag();
                for (String s : badIds) badList.add(net.minecraft.nbt.StringTag.valueOf(s));
                badCardTag.put("filters", badList);
                badCardTag.putInt("apply_mask", testMask);
                ItemStack badVoidCardStack = new ItemStack(ModContent.CONFIGURATION_CARD.get());
                badVoidCardStack.set(ConfigurationCardData.TYPE.get(), new ConfigurationCardData(badCardTag));
                var snapshotBefore = badVoidCardStack.get(ConfigurationCardData.TYPE.get());
                InteractionResult badRes = ConfigurationCardInteractions.interact(alice, level, absMvUnowned, badVoidCardStack,
                        new BlockHitResult(Vec3.atCenterOf(absMvUnowned), Direction.UP, absMvUnowned, false));
                h.assertTrue(badRes == InteractionResult.FAIL
                                && mvUnowned.owner() == null && mvUnowned.paused()
                                && mvUnowned.filterIds().isEmpty() && mvUnowned.voidedCount() == 0L
                                && snapshotBefore.equals(badVoidCardStack.get(ConfigurationCardData.TYPE.get())),
                        "P0-01: Corrupt MatterVoid card (" + badIds + ", mask=" + testMask
                                + ") MUST fail leaving unowned Void unclaimed, paused=true, filter/counter/card untouched!");
            }
        }

        // Configuration Card copies & pastes Matter Void paused state + partial FILTER-only paste keeps paused=true (P2-03)!
        BlockPos mvDestPos = new BlockPos(2, 2, 6);
        h.setBlock(mvDestPos, ModContent.MATTER_VOID.get().defaultBlockState());
        var mvDest = h.getBlockEntity(mvDestPos, MatterVoidBlockEntity.class);
        mvDest.placedBy(alice, ItemStack.EMPTY);
        h.assertTrue(mvDest.paused(), "Rev6: Destination Matter Void starts paused");
        ItemStack card = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        alice.setShiftKeyDown(true);
        BlockPos absMv = h.absolutePos(mvPos);
        BlockPos absMvDest = h.absolutePos(mvDestPos);
        alice.setPos(Vec3.atCenterOf(absMv));
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absMv, card,
                        new BlockHitResult(Vec3.atCenterOf(absMv), Direction.UP, absMv, false)) == InteractionResult.SUCCESS,
                "Rev6: Copy active Matter Void onto Config Card");
        alice.setShiftKeyDown(false);
        alice.setPos(Vec3.atCenterOf(absMvDest));
        // Partial FILTER-only paste stamps dirt whitelist WITHOUT unpausing destination!
        ItemStack filterOnlyMvCard = card.copy();
        filterOnlyMvCard.set(ConfigurationCardData.TYPE.get(),
                card.get(ConfigurationCardData.TYPE.get()).withApplyMask(ConfigurationCardData.MASK_FILTER));
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absMvDest, filterOnlyMvCard,
                        new BlockHitResult(Vec3.atCenterOf(absMvDest), Direction.UP, absMvDest, false)) == InteractionResult.SUCCESS
                        && mvDest.filterWhitelist() && mvDest.filterIds().equals(List.of(Identifier.withDefaultNamespace("dirt")))
                        && mvDest.paused(),
                "Rev6/P2-03: Partial FILTER-only MatterVoid paste must copy filter while keeping paused=true!");
        // Full paste unpauses destination!
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absMvDest, card,
                        new BlockHitResult(Vec3.atCenterOf(absMvDest), Direction.UP, absMvDest, false)) == InteractionResult.SUCCESS,
                "Rev6: Paste full Matter Void Config Card");
        h.assertTrue(!mvDest.paused(), "Rev6: Pasting active Matter Void Config Card must unpause destination!");

        // === 2. Configuration Card pipe_connector copy/paste, conduit-arm rejection & medium mismatch ===
        BlockPos srcChestPos = new BlockPos(5, 2, 2);
        BlockPos srcPipePos = new BlockPos(6, 2, 2);
        BlockPos midPipePos = new BlockPos(7, 2, 2);
        BlockPos dstPipePos = new BlockPos(8, 2, 2);
        BlockPos dstChestPos = new BlockPos(9, 2, 2);
        BlockPos fluidPipePos = new BlockPos(6, 2, 5);
        BlockPos fluidTankPos = new BlockPos(7, 2, 5);
        h.setBlock(srcChestPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        h.setBlock(srcPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(midPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(dstPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(dstChestPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        h.setBlock(fluidPipePos, ModContent.FLUID_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(fluidTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState());
        var srcBin = h.getBlockEntity(srcChestPos, StorageBinBlockEntity.class);
        var dstBin = h.getBlockEntity(dstChestPos, StorageBinBlockEntity.class);
        var srcPipe = h.getBlockEntity(srcPipePos, TransportPipeBlockEntity.class);
        var midPipe = h.getBlockEntity(midPipePos, TransportPipeBlockEntity.class);
        var dstPipe = h.getBlockEntity(dstPipePos, TransportPipeBlockEntity.class);
        var fluidPipe = h.getBlockEntity(fluidPipePos, TransportPipeBlockEntity.class);
        var fluidTank = h.getBlockEntity(fluidTankPos, ChemicalTankBlockEntity.class);
        srcBin.placedBy(alice, ItemStack.EMPTY);
        srcBin.setSecurityMode(alice, SecurityMode.TRUSTED);
        dstBin.placedBy(alice, ItemStack.EMPTY);
        dstBin.setSecurityMode(alice, SecurityMode.PUBLIC);
        srcPipe.placedBy(alice);
        srcPipe.setSecurityMode(alice, SecurityMode.TRUSTED);
        dstPipe.placedBy(alice);
        dstPipe.setSecurityMode(alice, SecurityMode.PUBLIC);
        fluidPipe.placedBy(alice);
        fluidTank.placedBy(alice, ItemStack.EMPTY);
        // Leave midPipe unowned to verify rejected conduit-arm interaction never claims ownership!
        BlockPos absSrcPipe = h.absolutePos(srcPipePos);
        BlockPos absMidPipe = h.absolutePos(midPipePos);
        BlockPos absDstPipe = h.absolutePos(dstPipePos);
        BlockPos absFluidPipe = h.absolutePos(fluidPipePos);
        for (BlockPos p : List.of(absSrcPipe, absMidPipe, absDstPipe, absFluidPipe)) {
            TransportPipeBlock.refreshPipe(level, p);
        }
        Identifier ironId = Identifier.withDefaultNamespace("iron_ingot");
        alice.setPos(Vec3.atCenterOf(absSrcPipe));
        h.assertTrue(srcPipe.setConnectorConfig(alice, Direction.WEST, PipeSideOverride.EXTRACT,
                        new PipeConnectorConfig(PipeDistributionMode.NEAREST_FIRST, 3, RedstoneMode.HIGH, true, List.of(ironId))),
                "Rev6: Configure source Item Pipe connector");

        // Conduit-to-conduit arm on midPipe (EAST arm -> dstPipe) MUST fail without claiming unowned midPipe!
        ItemStack pipeCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        alice.setShiftKeyDown(true);
        alice.setPos(Vec3.atCenterOf(absMidPipe));
        var midEastHit = new BlockHitResult(new Vec3(absMidPipe.getX() + 0.90, absMidPipe.getY() + 0.5, absMidPipe.getZ() + 0.5),
                Direction.EAST, absMidPipe, false);
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absMidPipe, pipeCard, midEastHit) == InteractionResult.FAIL
                        && midPipe.owner() == null && !pipeCard.has(ConfigurationCardData.TYPE.get()),
                "Rev6: Copying from conduit-to-conduit arm must FAIL without claiming unowned pipe!");

        // Copy from srcPipe WEST device connector flange
        alice.setPos(Vec3.atCenterOf(absSrcPipe));
        var srcWestHit = new BlockHitResult(new Vec3(absSrcPipe.getX() + 0.10, absSrcPipe.getY() + 0.5, absSrcPipe.getZ() + 0.5),
                Direction.WEST, absSrcPipe, false);
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absSrcPipe, pipeCard, srcWestHit) == InteractionResult.SUCCESS,
                "Rev6: Copy from Item Pipe WEST connector flange must succeed!");
        var copiedConn = pipeCard.get(ConfigurationCardData.TYPE.get()).pipeConnectorSetup().orElseThrow();
        h.assertTrue(copiedConn.medium() == PipeMedium.ITEM && copiedConn.sideOverride() == PipeSideOverride.EXTRACT
                        && copiedConn.distribution() == PipeDistributionMode.NEAREST_FIRST && copiedConn.priority() == 3
                        && copiedConn.redstoneMode() == RedstoneMode.HIGH && copiedConn.filterWhitelist()
                        && copiedConn.filterIds().equals(List.of(ironId)) && copiedConn.securityMode() == SecurityMode.TRUSTED,
                "Rev6: Copied PipeConnectorSetup fields must match source connector exactly!");

        // Paste onto Fluid Pipe EAST flange MUST fail (medium mismatch!)
        alice.setShiftKeyDown(false);
        alice.setPos(Vec3.atCenterOf(absFluidPipe));
        var fluidEastHit = new BlockHitResult(new Vec3(absFluidPipe.getX() + 0.90, absFluidPipe.getY() + 0.5, absFluidPipe.getZ() + 0.5),
                Direction.EAST, absFluidPipe, false);
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absFluidPipe, pipeCard, fluidEastHit) == InteractionResult.FAIL,
                "Rev6: Pasting ITEM connector card onto FLUID pipe must fail!");

        // Non-owner Bob pasting MASK_SECURITY-only onto Alice's PUBLIC dstPipe MUST fail!
        ItemStack secOnlyPipeCard = pipeCard.copy();
        secOnlyPipeCard.set(ConfigurationCardData.TYPE.get(),
                pipeCard.get(ConfigurationCardData.TYPE.get()).withApplyMask(ConfigurationCardData.MASK_SECURITY));
        bob.setPos(Vec3.atCenterOf(absDstPipe));
        var dstEastHit = new BlockHitResult(new Vec3(absDstPipe.getX() + 0.90, absDstPipe.getY() + 0.5, absDstPipe.getZ() + 0.5),
                Direction.EAST, absDstPipe, false);
        h.assertTrue(ConfigurationCardInteractions.interact(bob, level, absDstPipe, secOnlyPipeCard, dstEastHit) == InteractionResult.FAIL
                        && dstPipe.securityMode() == SecurityMode.PUBLIC,
                "Rev6: Non-owner must not change Pipe security via Config Card!");

        // Owner Alice pastes partial MASK_THRESHOLDS-only card onto dstPipe EAST flange FIRST (P2-03):
        // changes ONLY priority (-3) while preserving AUTO/ROUND_ROBIN/IGNORED/Blacklist/PUBLIC!
        alice.setPos(Vec3.atCenterOf(absDstPipe));
        ItemStack partialPrioCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        partialPrioCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPipeConnector(
                new ConfigurationCardData.PipeConnectorSetup(PipeMedium.ITEM, PipeSideOverride.EXTRACT,
                        PipeDistributionMode.FARTHEST_FIRST, -3, RedstoneMode.HIGH, true, List.of(ironId), SecurityMode.PRIVATE),
                ConfigurationCardData.MASK_THRESHOLDS));
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absDstPipe, partialPrioCard, dstEastHit) == InteractionResult.SUCCESS,
                "Rev6/P2-03: Partial MASK_THRESHOLDS-only paste on dstPipe EAST must succeed!");
        var partialDstCfg = dstPipe.connectorConfig(Direction.EAST);
        h.assertTrue(dstPipe.sideOverride(Direction.EAST) == PipeSideOverride.AUTO
                        && partialDstCfg.distribution() == PipeDistributionMode.ROUND_ROBIN
                        && partialDstCfg.priority() == -3
                        && partialDstCfg.redstoneMode() == RedstoneMode.IGNORED
                        && !partialDstCfg.filterWhitelist() && partialDstCfg.filterIds().isEmpty()
                        && dstPipe.securityMode() == SecurityMode.PUBLIC,
                "Rev6/P2-03: Partial MASK_THRESHOLDS paste must update ONLY priority (-3) without altering other fields!");

        // Owner Alice pastes full card onto dstPipe EAST flange (including re-enabling a locally DISABLED real device endpoint, P1-03!)
        dstPipe.setSideOverride(Direction.EAST, PipeSideOverride.DISABLED);
        TransportPipeBlock.refreshPipe(level, absDstPipe);
        h.assertTrue(dstPipe.isLiveDeviceEndpoint(level, Direction.EAST, true)
                        && !dstPipe.isLiveDeviceEndpoint(level, Direction.EAST, false),
                "P1-03/P1-04: Locally DISABLED real device must stay re-enableable (true) while inactive for live transfer/Jade (false)!");
        h.assertTrue(ConfigurationCardInteractions.interact(alice, level, absDstPipe, pipeCard, dstEastHit) == InteractionResult.SUCCESS,
                "Rev6/P1-03: Owner pasting matching ITEM connector card onto locally DISABLED real device side must succeed!");
        var dstCfg = dstPipe.connectorConfig(Direction.EAST);
        h.assertTrue(dstPipe.sideOverride(Direction.EAST) == PipeSideOverride.EXTRACT
                        && dstCfg.distribution() == PipeDistributionMode.NEAREST_FIRST
                        && dstCfg.priority() == 3 && dstCfg.redstoneMode() == RedstoneMode.HIGH
                        && dstCfg.filterWhitelist() && dstCfg.filterIds().equals(List.of(ironId))
                        && dstPipe.securityMode() == SecurityMode.TRUSTED,
                "Rev6: Pasted dstPipe EAST connector must match copied setup!");

        // === 4. P1-03 strict live neighbor validation (Stone/wrong-medium Pipe when DISABLED, Air, Emitter, Unloaded chunk) ===
        BlockPos unownedPipePos = new BlockPos(5, 2, 7);
        BlockPos stonePos = new BlockPos(4, 2, 7);      // WEST: plain Stone
        BlockPos wrongPipePos = new BlockPos(6, 2, 7);  // EAST: Fluid Pipe (different medium!)
        BlockPos emitterPos = new BlockPos(5, 2, 6);    // NORTH: Matter Level Emitter facing SOUTH into pipe
        h.setBlock(stonePos, Blocks.STONE.defaultBlockState());
        h.setBlock(wrongPipePos, ModContent.FLUID_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        h.setBlock(emitterPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState()
                .setValue(MatterLevelEmitterBlock.FACING, Direction.SOUTH));
        h.setBlock(unownedPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        var unownedPipe = h.getBlockEntity(unownedPipePos, TransportPipeBlockEntity.class);
        // Disable WEST (stone) & EAST (wrong-medium pipe) to reproduce the P1-03 DISABLED false-positive trap!
        unownedPipe.setSideOverride(Direction.WEST, PipeSideOverride.DISABLED);
        unownedPipe.setSideOverride(Direction.EAST, PipeSideOverride.DISABLED);
        BlockPos absUnowned = h.absolutePos(unownedPipePos);
        TransportPipeBlock.refreshPipe(level, absUnowned);
        alice.setPos(Vec3.atCenterOf(absUnowned));
        for (Direction badDir : List.of(Direction.WEST, Direction.EAST, Direction.NORTH, Direction.UP)) {
            Vec3 hitPos = Vec3.atCenterOf(absUnowned).add(badDir.getStepX() * 0.40, badDir.getStepY() * 0.40, badDir.getStepZ() * 0.40);
            var badHit = new BlockHitResult(hitPos, badDir, absUnowned, false);
            alice.setShiftKeyDown(false);
            InteractionResult pasteBad = ConfigurationCardInteractions.interact(alice, level, absUnowned, pipeCard, badHit);
            alice.setShiftKeyDown(true);
            ItemStack emptyCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            InteractionResult copyBad = ConfigurationCardInteractions.interact(alice, level, absUnowned, emptyCard, badHit);
            h.assertTrue(pasteBad == InteractionResult.FAIL && copyBad == InteractionResult.FAIL
                            && unownedPipe.owner() == null && !emptyCard.has(ConfigurationCardData.TYPE.get()),
                    "P1-03: Pipe card must reject " + badDir + " (Stone/wrong-medium/Emitter/Air) without claiming unowned pipe!");
        }
        alice.setShiftKeyDown(false);

        // P1-03 unloaded chunk boundary: stale EXTRACT mode facing unloaded chunk MUST fail without claiming or loading chunk!
        int uCx = 7870, uCz = 6870;
        h.assertTrue(level.getChunkSource().getChunkNow(uCx, uCz) == null
                        && level.getChunkSource().getChunkNow(uCx + 1, uCz) == null,
                "P1-03: Isolated unloaded boundary chunks must start unloaded");
        level.getChunk(uCx, uCz);
        BlockPos edgePipePos = new BlockPos(uCx * 16 + 15, 64, uCz * 16 + 8);
        level.setBlock(edgePipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState(),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        var edgePipeBe = (TransportPipeBlockEntity) level.getBlockEntity(edgePipePos);
        edgePipeBe.setSideOverride(Direction.EAST, PipeSideOverride.EXTRACT);
        var staleModes = new java.util.EnumMap<Direction, PipeConnectionMode>(Direction.class);
        for (Direction d : Direction.values()) staleModes.put(d, PipeConnectionMode.NONE);
        staleModes.put(Direction.EAST, PipeConnectionMode.EXTRACT);
        edgePipeBe.updateComputedModes(staleModes);
        h.assertTrue(edgePipeBe.modeOn(Direction.EAST) == PipeConnectionMode.EXTRACT
                        && edgePipeBe.sideOverride(Direction.EAST) == PipeSideOverride.EXTRACT
                        && level.getChunkSource().getChunkNow(uCx + 1, uCz) == null,
                "P1-03/P2-05: Precondition requires stale cached modeOn(EAST)=EXTRACT, sideOverride(EAST)=EXTRACT, and unloaded neighbor chunk!");
        alice.setPos(Vec3.atCenterOf(edgePipePos));
        var edgeEastHit = new BlockHitResult(Vec3.atCenterOf(edgePipePos).add(0.40, 0.0, 0.0), Direction.EAST, edgePipePos, false);
        CompoundTag jadeUnloaded = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(edgePipeBe, level, Direction.EAST, true);
        h.assertTrue(!edgePipeBe.isLiveDeviceEndpoint(level, Direction.EAST, true)
                        && ConfigurationCardInteractions.interact(alice, level, edgePipePos, pipeCard, edgeEastHit) == InteractionResult.FAIL
                        && edgePipeBe.owner() == null
                        && !jadeUnloaded.contains("side") && !jadeUnloaded.contains("sideMode")
                        && !jadeUnloaded.getBooleanOr("connector", false)
                        && level.getChunkSource().getChunkNow(uCx + 1, uCz) == null,
                "P1-03/P1-04: Unloaded neighbor with stale EXTRACT mode MUST fail card & omit Jade side/connector without claiming or synchronously loading neighbor chunk! view=" + jadeUnloaded);

        // === 5. P1-02 & P1-04: Authoritative deviceEndpointMask transitions (2->1, Emitter excluded, DISABLED kept, 1->Conduit, 1->0) & Jade Device->Pipe->Device ===
        BlockPos epPipePos = new BlockPos(8, 2, 7);
        BlockPos epWestPos = new BlockPos(7, 2, 7);
        BlockPos epEastPos = new BlockPos(9, 2, 7);
        BlockPos epNorthEmitPos = new BlockPos(8, 2, 6);
        h.setBlock(epWestPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        h.setBlock(epEastPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        h.setBlock(epNorthEmitPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState()
                .setValue(MatterLevelEmitterBlock.FACING, Direction.SOUTH));
        h.setBlock(epPipePos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        var epWestBin = h.getBlockEntity(epWestPos, StorageBinBlockEntity.class);
        var epEastBin = h.getBlockEntity(epEastPos, StorageBinBlockEntity.class);
        var epPipe = h.getBlockEntity(epPipePos, TransportPipeBlockEntity.class);
        epWestBin.placedBy(alice, ItemStack.EMPTY);
        epEastBin.placedBy(alice, ItemStack.EMPTY);
        epPipe.placedBy(alice);
        BlockPos absEpPipe = h.absolutePos(epPipePos);
        TransportPipeBlock.refreshPipe(level, absEpPipe);
        int expectedTwo = (1 << Direction.WEST.ordinal()) | (1 << Direction.EAST.ordinal());
        h.assertTrue(epPipe.deviceEndpointMask(level) == expectedTwo,
                "P1-02: deviceEndpointMask must include ONLY real devices WEST & EAST (excluding MatterLevelEmitter NORTH), got " + epPipe.deviceEndpointMask(level));
        // Configure EAST with non-default rule (EXTRACT + priority +2 + filter)
        alice.setPos(Vec3.atCenterOf(absEpPipe));
        var epCfg = new PipeConnectorConfig(PipeDistributionMode.NEAREST_FIRST, 2, RedstoneMode.HIGH, true, List.of(ironId));
        h.assertTrue(epPipe.setConnectorConfig(alice, Direction.EAST, PipeSideOverride.EXTRACT, epCfg),
                "P1-02/P1-04: Configure EAST endpoint");
        var epMenu = new PipeConnectorMenu(68, alice.getInventory(), epPipe, Direction.WEST);
        alice.containerMenu = epMenu;
        // 2 -> 1: Remove WEST device; menu mask drops WEST and rejects stale client edits targeting removed WEST!
        h.setBlock(epWestPos, Blocks.AIR.defaultBlockState());
        TransportPipeBlock.refreshPipe(level, absEpPipe);
        epMenu.broadcastChanges();
        h.assertTrue(epMenu.endpointMask() == (1 << Direction.EAST.ordinal())
                        && !epMenu.isDeviceEndpointSide(Direction.WEST)
                        && epMenu.isDeviceEndpointSide(Direction.EAST),
                "P1-02: Removing device A (2->1) must immediately drop WEST from authoritative endpointMask!");
        epMenu.configureFromClient(alice, new PipeConnectorPayload.ConfigureSide(68, 1, Direction.WEST, PipeSideOverride.EXTRACT, epCfg));
        h.assertTrue(epPipe.sideOverride(Direction.WEST) == PipeSideOverride.AUTO && epPipe.connectorConfig(Direction.WEST).isDefault(),
                "P1-02: Stale configureFromClient targeting removed WEST must NOT mutate pipe!");
        // Disabling remaining EAST device keeps EAST in endpointMask so it stays re-enableable!
        epMenu.configureFromClient(alice, new PipeConnectorPayload.ConfigureSide(68, 2, Direction.EAST, PipeSideOverride.DISABLED, epCfg));
        h.assertTrue(epPipe.sideOverride(Direction.EAST) == PipeSideOverride.DISABLED
                        && epMenu.isDeviceEndpointSide(Direction.EAST),
                "P1-02: Disabling remaining real device EAST must keep EAST selectable/re-enableable in endpointMask!");
        // Re-enable EAST -> verify P1-04 Device -> Pipe -> Device preservation & exact Jade server view (including side/sideMode line)!
        epMenu.configureFromClient(alice, new PipeConnectorPayload.ConfigureSide(68, 3, Direction.EAST, PipeSideOverride.EXTRACT, epCfg));
        CompoundTag jadeActiveDevice = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(epPipe, level, Direction.EAST, true);
        h.assertTrue(epPipe.isLiveDeviceEndpoint(level, Direction.EAST, false)
                        && "east".equals(jadeActiveDevice.getStringOr("side", ""))
                        && "extract".equals(jadeActiveDevice.getStringOr("sideMode", ""))
                        && jadeActiveDevice.getBooleanOr("connector", false)
                        && jadeActiveDevice.getIntOr("priority", 0) == 2
                        && jadeActiveDevice.getIntOr("filterCount", 0) == 1,
                "P1-04: Active configured EAST device must emit side/sideMode=extract and connector rules in Jade view! view=" + jadeActiveDevice);
        // Swap EAST StorageBin -> same-medium Item Pipe (1 -> Conduit): config & override preserved, but Jade omits BOTH dormant sideMode AND connector!
        h.setBlock(epEastPos, ModContent.ITEM_PIPES.get(PipeTier.BASIC).get().defaultBlockState());
        TransportPipeBlock.refreshPipe(level, absEpPipe);
        epMenu.broadcastChanges();
        CompoundTag jadeTransitPipe = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(epPipe, level, Direction.EAST, true);
        h.assertTrue(epMenu.endpointMask() == 0
                        && !epPipe.isLiveDeviceEndpoint(level, Direction.EAST, false)
                        && epPipe.sideOverride(Direction.EAST) == PipeSideOverride.EXTRACT
                        && epPipe.connectorConfig(Direction.EAST).equals(epCfg)
                        && !jadeTransitPipe.contains("side") && !jadeTransitPipe.contains("sideMode")
                        && !jadeTransitPipe.getBooleanOr("connector", false),
                "P1-02/P1-04: Device->Pipe swap must clear endpointMask & omit dormant sideMode=extract and connector from Jade view while preserving BE state! view=" + jadeTransitPipe);
        epMenu.configureFromClient(alice, new PipeConnectorPayload.ConfigureSide(68, 4, Direction.EAST, PipeSideOverride.DISABLED, PipeConnectorConfig.DEFAULT));
        h.assertTrue(epPipe.sideOverride(Direction.EAST) == PipeSideOverride.EXTRACT
                        && epPipe.connectorConfig(Direction.EAST).equals(epCfg),
                "P1-02: configureFromClient on conduit side must NOT overwrite pipe or drop preserved config!");
        // Active DISABLED lock on a transit pipe stays visible in Jade (sideMode=disabled, connector=false)!
        epPipe.setSideOverride(Direction.EAST, PipeSideOverride.DISABLED);
        CompoundTag jadeDisabledConduit = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(epPipe, level, Direction.EAST, true);
        h.assertTrue("east".equals(jadeDisabledConduit.getStringOr("side", ""))
                        && "disabled".equals(jadeDisabledConduit.getStringOr("sideMode", ""))
                        && !jadeDisabledConduit.getBooleanOr("connector", false),
                "P1-04: Effective DISABLED side lock on transit pipe must remain visible in Jade without connector rules! view=" + jadeDisabledConduit);
        // Restore EXTRACT override (still conduit -> still suppressed) and swap back to StorageBin (Pipe -> Device): preserved sideMode & rules reappear!
        epPipe.setSideOverride(Direction.EAST, PipeSideOverride.EXTRACT);
        h.setBlock(epEastPos, ModContent.STORAGE_BINS.get(StorageBinTier.BASIC).get().defaultBlockState());
        h.getBlockEntity(epEastPos, StorageBinBlockEntity.class).placedBy(alice, ItemStack.EMPTY);
        TransportPipeBlock.refreshPipe(level, absEpPipe);
        epMenu.broadcastChanges();
        CompoundTag jadeRestoredDevice = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(epPipe, level, Direction.EAST, true);
        h.assertTrue(epMenu.endpointMask() == (1 << Direction.EAST.ordinal())
                        && epPipe.isLiveDeviceEndpoint(level, Direction.EAST, false)
                        && epPipe.connectorConfig(Direction.EAST).equals(epCfg)
                        && "east".equals(jadeRestoredDevice.getStringOr("side", ""))
                        && "extract".equals(jadeRestoredDevice.getStringOr("sideMode", ""))
                        && jadeRestoredDevice.getBooleanOr("connector", false)
                        && jadeRestoredDevice.getIntOr("priority", 0) == 2
                        && jadeRestoredDevice.getIntOr("filterCount", 0) == 1,
                "P1-04: Pipe->Device restoration must immediately restore sideMode=extract and connector rules in Jade! view=" + jadeRestoredDevice);
        // 1 -> 0 (Air): endpointMask becomes 0 and Jade omits dormant sideMode & connector!
        h.setBlock(epEastPos, Blocks.AIR.defaultBlockState());
        TransportPipeBlock.refreshPipe(level, absEpPipe);
        epMenu.broadcastChanges();
        CompoundTag jadeAir = dev.latrox.rematter.compat.jade.JadeViews
                .transportPipe(epPipe, level, Direction.EAST, true);
        h.assertTrue(epMenu.endpointMask() == 0 && !epPipe.isLiveDeviceEndpoint(level, Direction.EAST, false)
                        && !jadeAir.contains("side") && !jadeAir.contains("sideMode")
                        && !jadeAir.getBooleanOr("connector", false),
                "P1-02/P1-04: Removing final device (1->0) must leave endpointMask=0 and omit dormant sideMode/connector from Jade! view=" + jadeAir);
        alice.containerMenu = alice.inventoryMenu;

        // === 3. ConfigurationCardMenu direct editor for all 5 new 0.58.0 card kinds ===
        alice.setItemInHand(InteractionHand.MAIN_HAND, pipeCard);
        var cardMenu = new ConfigurationCardMenu(62, alice.getInventory(), InteractionHand.MAIN_HAND, pipeCard);
        alice.containerMenu = cardMenu;
        h.assertTrue(cardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.CYCLE_MODE, 1),
                "Rev6: Card editor CYCLE_MODE on pipe_connector must step sideOverride");
        h.assertTrue(cardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.TOGGLE_QUATERNARY, 1),
                "Rev6: Card editor TOGGLE_QUATERNARY on pipe_connector must step priority (+3 -> +4)");
        h.assertTrue(cardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.CYCLE_REDSTONE, 1),
                "Rev6: Card editor CYCLE_REDSTONE on pipe_connector must step simple redstone (HIGH -> LOW)");
        var editedConn = pipeCard.get(ConfigurationCardData.TYPE.get()).pipeConnectorSetup().orElseThrow();
        h.assertTrue(editedConn.sideOverride() == PipeSideOverride.INSERT
                        && editedConn.priority() == 4
                        && editedConn.redstoneMode() == RedstoneMode.LOW,
                "Rev6: Edited pipe_connector card state mismatch: " + editedConn);

        // Matter Void card editor: FRONT side rejected, LEFT side steps, TOGGLE_TERTIARY toggles paused
        ItemStack mvCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        mvCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterVoid(
                new ConfigurationCardData.MatterVoidSetup(false, List.of(), PortSides.sanitizeMatterVoidPorts(0),
                        RedstoneMode.IGNORED, true, true, SecurityMode.PUBLIC)));
        alice.setItemInHand(InteractionHand.MAIN_HAND, mvCard);
        var mvCardMenu = new ConfigurationCardMenu(63, alice.getInventory(), InteractionHand.MAIN_HAND, mvCard);
        alice.containerMenu = mvCardMenu;
        h.assertFalse(mvCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.FRONT.ordinal()),
                "Rev6: MatterVoid card editor must reject stepping closed FRONT face!");
        h.assertTrue(mvCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.LEFT.ordinal()),
                "Rev6: MatterVoid card editor must allow stepping LEFT face!");
        h.assertTrue(mvCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.TOGGLE_TERTIARY, 1),
                "Rev6: MatterVoid card editor TOGGLE_TERTIARY must toggle paused!");
        h.assertFalse(mvCard.get(ConfigurationCardData.TYPE.get()).matterVoidSetup().orElseThrow().paused(),
                "Rev6: MatterVoid card paused must now be false!");

        // Fluid Pump card editor: TOP/FRONT/BOTTOM rejected, BACK steps, TOGGLE_SECONDARY flips fill mode
        ItemStack pumpCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        pumpCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromFluidPump(
                new ConfigurationCardData.FluidPumpSetup(PortSides.sanitizeFluidPumpPorts(0),
                        RedstoneMode.IGNORED, true, true, false, SecurityMode.PUBLIC)));
        alice.setItemInHand(InteractionHand.MAIN_HAND, pumpCard);
        var pumpCardMenu = new ConfigurationCardMenu(64, alice.getInventory(), InteractionHand.MAIN_HAND, pumpCard);
        alice.containerMenu = pumpCardMenu;
        h.assertFalse(pumpCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.TOP.ordinal()),
                "Rev6: FluidPump card editor must reject closed TOP face!");
        h.assertTrue(pumpCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.BACK.ordinal()),
                "Rev6: FluidPump card editor must allow stepping BACK face!");
        h.assertTrue(pumpCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.TOGGLE_SECONDARY, 1),
                "Rev6: FluidPump card editor TOGGLE_SECONDARY must flip replaceDrainedWithCobble!");
        h.assertFalse(pumpCard.get(ConfigurationCardData.TYPE.get()).fluidPumpSetup().orElseThrow().replaceDrainedWithCobble(),
                "Rev6: FluidPump card replaceDrainedWithCobble must now be false!");

        // Charging Pad card editor: TOP rejected, BOTTOM steps; Storage Bin card editor: FRONT rejected, BACK steps
        ItemStack padCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        padCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromChargingPad(
                new ConfigurationCardData.ChargingPadSetup(PortSides.sanitizeChargingPadPorts(0),
                        RedstoneMode.IGNORED, true, SecurityMode.PUBLIC)));
        alice.setItemInHand(InteractionHand.MAIN_HAND, padCard);
        var padCardMenu = new ConfigurationCardMenu(65, alice.getInventory(), InteractionHand.MAIN_HAND, padCard);
        alice.containerMenu = padCardMenu;
        h.assertFalse(padCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.TOP.ordinal()),
                "Rev6: ChargingPad card editor must reject closed TOP face!");
        h.assertTrue(padCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.BOTTOM.ordinal()),
                "Rev6: ChargingPad card editor must allow stepping BOTTOM face!");

        ItemStack binCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        binCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromStorageBin(
                new ConfigurationCardData.StorageBinSetup(StorageBinTier.BASIC, false, StorageBinSideMode.defaultPacked(),
                        RedstoneMode.IGNORED, true, SecurityMode.PUBLIC)));
        alice.setItemInHand(InteractionHand.MAIN_HAND, binCard);
        var binCardMenu = new ConfigurationCardMenu(66, alice.getInventory(), InteractionHand.MAIN_HAND, binCard);
        alice.containerMenu = binCardMenu;
        h.assertFalse(binCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.STEP_SIDE,
                        MachinePortMode.Side.FRONT.ordinal()),
                "Rev6: StorageBin card editor must reject closed FRONT face!");
        h.assertTrue(binCardMenu.handleAction(alice, dev.latrox.rematter.network.ConfigurationCardPayload.Action.TOGGLE_SECONDARY, 1)
                        && binCard.get(ConfigurationCardData.TYPE.get()).storageBinSetup().orElseThrow().voidOverflow(),
                "Rev6: StorageBin card editor TOGGLE_SECONDARY must enable voidOverflow!");

        h.succeed();
    }
}
