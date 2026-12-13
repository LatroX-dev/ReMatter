package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.energy.EnergyMatrixCellTier;
import dev.latrox.rematter.energy.EnergyMatrixProviderTier;
import dev.latrox.rematter.network.ConfigurationCardPayload;
import dev.latrox.rematter.primal.PrimalContent;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import net.minecraft.nbt.ByteTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.network.connection.ConnectionType;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/**
 * Targeted live server GameTest regressions closing ALL 24 Codex Astra 6.3 Ultra findings from the Rev-5 review
 * (P0-01..P0-06, P1-01..P1-11, P2-01..P2-07).
 */
@EventBusSubscriber(modid = "rematter")
public final class Rev5RegressionsGameTests {
    private static final Map<BlockPos, EnergyHandler> TEST_ENERGY_HOOKS = new ConcurrentHashMap<>();

    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("rev5_reg_p0_01_matrix_recipes_no_content_loss", Rev5RegressionsGameTests::p001MatrixRecipesNoContentLoss),
            Map.entry("rev5_reg_p0_02_03_monitor_privacy_matrix_port_and_private", Rev5RegressionsGameTests::p00203MonitorPrivacy),
            Map.entry("rev5_reg_p0_04_p1_01_energy_budget_rollback_and_reentrancy", Rev5RegressionsGameTests::p004P101EnergyBudgetAndReentrancy),
            Map.entry("rev5_reg_p0_05_p1_10_11_p2_01_portable_tank_codecs_and_malformed", Rev5RegressionsGameTests::p005TankCodecsAndMalformed),
            Map.entry("rev5_reg_p0_06_p2_06_sculk_vein_placement_and_base_break_hook", Rev5RegressionsGameTests::p006P206SculkAndBaseBreakHook),
            Map.entry("rev5_reg_p1_02_03_04_p2_02_03_monitor_walls_66_menu_chunk_reset", Rev5RegressionsGameTests::p102MonitorWallsMenuChunkReset),
            Map.entry("rev5_reg_p1_05_06_07_08_09_config_card_identity_emitter_atomicity_security", Rev5RegressionsGameTests::p105ConfigCardRegressions),
            Map.entry("rev5_reg_p2_07_primal_cable_1024_vs_1025_node_limit", Rev5RegressionsGameTests::p207PrimalCableNodeLimit));

    @SubscribeEvent
    public static void registerTestEnergyHook(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Energy.BLOCK,
                (level, pos, state, be, side) -> TEST_ENERGY_HOOKS.get(pos),
                Blocks.STRUCTURE_VOID);
    }

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("rev5_regressions_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 160, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static ServerPlayer makeOperator(ServerLevel level, UUID uuid, String name) {
        var profile = new GameProfile(uuid, name);
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var op = new ServerPlayer(level.getServer(), level, profile, cookie.clientInformation()) {
            @Override public PermissionSet permissions() { return PermissionSet.ALL_PERMISSIONS; }
        };
        var conn = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(conn);
        new ServerGamePacketListenerImpl(level.getServer(), conn, op, cookie) {
            @Override public void send(net.minecraft.network.protocol.Packet<?> packet) {}
        };
        return op;
    }

    private static ItemStack minedCubeWithState(GameTestHelper h, EnergyCubeTier tier, Player owner,
                                                long energy, boolean chargeSlotItem, boolean dischargeSlotItem, boolean unknownSchema) {
        if (unknownSchema) {
            ItemStack st = new ItemStack(ModContent.ENERGY_CUBES.get(tier).get());
            CompoundTag raw = new CompoundTag();
            raw.putInt("schema", 99);
            st.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.ENERGY_CUBE_ENTITY.get(), raw));
            return st;
        }
        var pos = new BlockPos(2, 2, 2);
        h.setBlock(pos, ModContent.ENERGY_CUBES.get(tier).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
        cube.placedBy(owner, ItemStack.EMPTY);
        if (energy > 0L) {
            cube.applyCopiedSides(owner, 0);
            var cap = h.getLevel().getCapability(net.neoforged.neoforge.capabilities.Capabilities.Energy.BLOCK, h.absolutePos(pos), Direction.UP);
            try (var tx = Transaction.openRoot()) {
                cap.insert((int) energy, tx);
                tx.commit();
            }
        }
        if (chargeSlotItem) {
            cube.setItem(0, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get()));
        }
        if (dischargeSlotItem) {
            cube.setItem(tier.chargingSlots(), new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get()));
        }
        ItemStack drop = ((EnergyCubeBlock) cube.getBlockState().getBlock()).storedDrop(cube, h.getLevel().registryAccess());
        h.setBlock(pos, Blocks.AIR.defaultBlockState());
        return drop;
    }

    private static void assertMatrixRecipe(GameTestHelper h, ServerLevel level, Player owner,
                                           String label, EnergyCubeTier cubeTier, Item expectedResult,
                                           java.util.function.Function<ItemStack, CraftingInput> gridBuilder) {
        ItemStack fresh = new ItemStack(ModContent.ENERGY_CUBES.get(cubeTier).get());
        ItemStack minedEmpty = minedCubeWithState(h, cubeTier, owner, 0L, false, false, false);
        ItemStack withFeOnly = minedCubeWithState(h, cubeTier, owner, 1_000L, false, false, false);
        ItemStack withChargeSlot = minedCubeWithState(h, cubeTier, owner, 0L, true, false, false);
        ItemStack withDischargeSlot = minedCubeWithState(h, cubeTier, owner, 0L, false, true, false);
        ItemStack unknownSchema = minedCubeWithState(h, cubeTier, owner, 0L, false, false, true);

        for (var valid : List.of(fresh, minedEmpty)) {
            var g = gridBuilder.apply(valid.copy());
            var match = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, g, level);
            h.assertTrue(match.isPresent(), label + ": expected match for empty cube");
            ItemStack out = match.get().value().assemble(g);
            h.assertTrue(out.is(expectedResult), label + ": wrong assembled output " + out);
        }
        // Capture real recipe instance so we also verify assemble() directly rejects non-empty cubes!
        var validRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, gridBuilder.apply(fresh.copy()), level).orElseThrow().value();
        for (var invalid : List.of(withFeOnly, withChargeSlot, withDischargeSlot, unknownSchema)) {
            var g = gridBuilder.apply(invalid.copy());
            h.assertTrue(level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, g, level).isEmpty(),
                    label + ": MUST reject non-empty or unknown-schema Energy Cube in matches()");
            h.assertTrue(validRecipe.assemble(g).isEmpty(),
                    label + ": MUST return ItemStack.EMPTY for non-empty or unknown-schema Energy Cube in assemble()");
        }
    }

    private static ItemStack crystal(String family) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.fromNamespaceAndPath("rematter", family + "_matrix_crystal")));
    }

    /** P0-01: All 5 Energy Matrix recipes must reject Energy Cubes holding FE, charge/discharge slot items, or unknown schema. */
    private static void p001MatrixRecipesNoContentLoss(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        assertMatrixRecipe(h, level, owner, "energy_matrix_controller", EnergyCubeTier.RESONANT,
                ModContent.MACHINES.get(MachineKind.ENERGY_MATRIX).get().asItem(),
                cube -> CraftingInput.of(3, 3, List.of(
                        crystal("ember"), cube, crystal("ember"),
                        new ItemStack(ModContent.ENERGY_CORE.get()), new ItemStack(ModContent.MACHINE_FRAME.get()), new ItemStack(ModContent.ENERGY_CORE.get()),
                        crystal("blue"), new ItemStack(ModContent.RESONANT_CIRCUIT.get()), crystal("blue"))));

        assertMatrixRecipe(h, level, owner, "energy_matrix_cell", EnergyCubeTier.BASIC,
                ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.BASIC).get().asItem(),
                cube -> CraftingInput.of(3, 3, List.of(
                        new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.MATTER_CABLE.get()), new ItemStack(ModContent.RHEVON_INGOT.get()),
                        crystal("ember"), cube, crystal("ember"),
                        new ItemStack(ModContent.RHEVON_INGOT.get()), new ItemStack(ModContent.ENERGY_CORE.get()), new ItemStack(ModContent.RHEVON_INGOT.get()))));

        assertMatrixRecipe(h, level, owner, "reinforced_energy_matrix_cell", EnergyCubeTier.REINFORCED,
                ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.REINFORCED).get().asItem(),
                cube -> CraftingInput.of(3, 3, List.of(
                        new ItemStack(ModContent.LUMIVEX_INGOT.get()), new ItemStack(ModContent.REINFORCED_MATTER_CABLE.get()), new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                        crystal("ember"), cube, crystal("ember"),
                        new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(ModContent.ENERGY_CORE.get()), new ItemStack(ModContent.OPTICAL_CIRCUIT.get()))));

        assertMatrixRecipe(h, level, owner, "resonant_energy_matrix_cell", EnergyCubeTier.RESONANT,
                ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.RESONANT).get().asItem(),
                cube -> CraftingInput.of(3, 3, List.of(
                        new ItemStack(ModContent.NETHERITE_SHEATH.get()), new ItemStack(ModContent.RESONANT_MATTER_CABLE.get()), new ItemStack(ModContent.NETHERITE_SHEATH.get()),
                        crystal("ember"), cube, crystal("ember"),
                        new ItemStack(ModContent.RESONANT_CIRCUIT.get()), new ItemStack(ModContent.ENERGY_CORE.get()), new ItemStack(ModContent.RESONANT_CIRCUIT.get()))));

        assertMatrixRecipe(h, level, owner, "primal_energy_matrix_cell", EnergyCubeTier.PRIMAL,
                ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.PRIMAL).get().asItem(),
                cube -> CraftingInput.of(3, 3, List.of(
                        new ItemStack(ModContent.RESONANT_CIRCUIT.get()), new ItemStack(ModContent.PRIMAL_MATTER_CABLE.get()), new ItemStack(ModContent.RESONANT_CIRCUIT.get()),
                        crystal("ember"), cube, crystal("ember"),
                        crystal("violet"), new ItemStack(PrimalContent.PRIMAL_MATRIX_CORE.get()), crystal("violet"))));
        h.succeed();
    }

    /** P0-02 & P0-03: B's PUBLIC monitor behind A's PRIVATE Energy Matrix port AND B's PRIVATE monitor behind A's PRIVATE compact machine must leak 0 FE (world, menu, and Jade). */
    private static void p00203MonitorPrivacy(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var alice = h.makeMockPlayer(GameType.SURVIVAL);
        var bob = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. P0-02: Build Alice's formed PRIVATE 4x3x3 Energy Matrix with a WEST MachinePort at (4,3,3) and 500,000 FE.
        BlockPos ctrlRel = new BlockPos(5, 3, 2);
        var casing = ModContent.ENERGY_MATRIX_CASING.get();
        var glass = ModContent.ENERGY_MATRIX_GLASS.get();
        var port = ModContent.ENERGY_MATRIX_PORT.get();
        for (int x = 4; x <= 7; x++) {
            for (int y = 2; y <= 4; y++) {
                for (int z = 2; z <= 4; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (p.equals(ctrlRel)) continue;
                    if (x >= 5 && x <= 6 && y == 3 && z == 3) continue;
                    boolean sideWall = y == 3 && ((x == 4 || x == 7) && z == 3 || (z == 2 || z == 4) && x >= 5 && x <= 6);
                    if (y == 3 && (x == 4 || x == 7) && z == 3) {
                        h.setBlock(p, port.defaultBlockState().setValue(MachinePortBlock.FACING, x == 4 ? Direction.WEST : Direction.EAST));
                    } else if (sideWall) {
                        h.setBlock(p, glass);
                    } else {
                        h.setBlock(p, casing);
                    }
                }
            }
        }
        h.setBlock(new BlockPos(5, 3, 3), ModContent.ENERGY_MATRIX_CELLS.get(EnergyMatrixCellTier.BASIC).get());
        h.setBlock(new BlockPos(6, 3, 3), ModContent.ENERGY_MATRIX_PROVIDERS.get(EnergyMatrixProviderTier.BASIC).get());
        h.setBlock(ctrlRel, ModContent.MACHINES.get(MachineKind.ENERGY_MATRIX).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var matrix = h.getBlockEntity(ctrlRel, MachineBlockEntity.class);
        matrix.placedBy(alice, ItemStack.EMPTY);
        matrix.setSecurityMode(alice, SecurityMode.PRIVATE);
        matrix.serverTick();
        h.assertTrue(IndustrialStructure.inspect(matrix).formed(), "Alice's Energy Matrix failed to form");
        BlockPos aliceEastPort = new BlockPos(7, 3, 3);
        BlockPos aliceWestPort = new BlockPos(4, 3, 3);
        h.getBlockEntity(aliceEastPort, MachinePortBlockEntity.class).refreshNow();
        h.getBlockEntity(aliceWestPort, MachinePortBlockEntity.class).refreshNow();
        var matrixCap = level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.Energy.BLOCK, h.absolutePos(aliceEastPort), Direction.EAST);
        h.assertTrue(matrixCap != null, "Alice's Energy Matrix EAST port capability missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(matrixCap.insert(50_000, tx) == 50_000, "Failed to insert 50,000 FE into Alice's Energy Matrix");
            tx.commit();
        }
        h.assertTrue(matrix.extensions().matrixEnergy() == 50_000L, "Matrix energy mismatch: " + matrix.extensions().matrixEnergy());

        // Bob places a PUBLIC Matter Monitor facing WEST directly in front of Alice's WEST MachinePort at (3,3,3) (rearDir = EAST -> (4,3,3)!)
        BlockPos bobMonPortPos = new BlockPos(3, 3, 3);
        h.setBlock(bobMonPortPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.WEST));
        var bobMonPort = h.getBlockEntity(bobMonPortPos, MatterMonitorBlockEntity.class);
        bobMonPort.placedBy(bob, ItemStack.EMPTY);
        bobMonPort.setSecurityMode(bob, SecurityMode.PUBLIC);
        bobMonPort.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        bobMonPort.refreshTelemetryNow();
        h.assertTrue(bobMonPort.primaryValue() == 0L && !bobMonPort.networkReady(),
                "P0-02: Bob's PUBLIC monitor leaked Alice's PRIVATE Energy Matrix via MachinePort: " + bobMonPort.primaryValue());
        var bobPortJade = bobMonPort.jadeReading(bob);
        h.assertTrue(bobPortJade.primary() == 0L && !bobPortJade.ready(),
                "P0-02: Jade leaked Alice's PRIVATE Energy Matrix via MachinePort to Bob: " + bobPortJade.primary());

        // 2. P0-03: Alice's PRIVATE Crystal Generator with 123,456 FE; Bob places a PRIVATE Monitor behind it -> BOTH menu & Jade MUST read 0!
        BlockPos aliceGenPos = new BlockPos(5, 2, 7);
        h.setBlock(aliceGenPos, ModContent.MACHINES.get(MachineKind.CRYSTAL_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var aliceGen = h.getBlockEntity(aliceGenPos, MachineBlockEntity.class);
        aliceGen.placedBy(alice, ItemStack.EMPTY);
        aliceGen.setSecurityMode(alice, SecurityMode.PRIVATE);
        aliceGen.energy().set(123_456);

        BlockPos bobPrivMonPos = new BlockPos(5, 2, 6);
        h.setBlock(bobPrivMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var bobPrivMon = h.getBlockEntity(bobPrivMonPos, MatterMonitorBlockEntity.class);
        bobPrivMon.placedBy(bob, ItemStack.EMPTY);
        bobPrivMon.setSecurityMode(bob, SecurityMode.PRIVATE);
        bobPrivMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        bobPrivMon.refreshTelemetryNow();
        h.assertTrue(bobPrivMon.primaryValue() == 0L && !bobPrivMon.networkReady(),
                "P0-03: Bob's PRIVATE monitor leaked Alice's PRIVATE machine: " + bobPrivMon.primaryValue());
        var bobPrivJade = bobPrivMon.jadeReading(bob);
        h.assertTrue(bobPrivJade.primary() == 0L && !bobPrivJade.ready(),
                "P0-03: Jade on Bob's PRIVATE monitor leaked Alice's PRIVATE machine: " + bobPrivJade.primary());
        try (var cap = MenuPacketCapture.connect(level)) {
            // Re-assign monitor to cap.player() so cap.player() can legally open the PRIVATE monitor menu!
            var bobReal = cap.player();
            bobReal.setPos(Vec3.atCenterOf(h.absolutePos(bobPrivMonPos)));
            BlockPos bobPrivMon2Pos = new BlockPos(5, 2, 8);
            h.setBlock(bobPrivMon2Pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.SOUTH));
            var bobPrivMon2 = h.getBlockEntity(bobPrivMon2Pos, MatterMonitorBlockEntity.class);
            bobPrivMon2.placedBy(bobReal, ItemStack.EMPTY);
            bobPrivMon2.setSecurityMode(bobReal, SecurityMode.PRIVATE);
            bobPrivMon2.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
            var menu = new MatterMonitorMenu(1, bobReal.getInventory(), bobPrivMon2, h.absolutePos(bobPrivMon2Pos));
            bobReal.containerMenu = menu;
            menu.broadcastChanges();
            var syncs = cap.ofType(dev.latrox.rematter.network.MatterMonitorPayload.State.class);
            h.assertTrue(!syncs.isEmpty() && syncs.getLast().primaryValue() == 0L && !syncs.getLast().networkReady(),
                    "P0-03: MatterMonitorMenu leaked Alice's PRIVATE machine FE to Bob: " + syncs);
        }

        // Positive sanity check: Alice's OWN PRIVATE monitor behind Alice's PRIVATE Energy Matrix port DOES read 500,000 FE for Alice!
        BlockPos aliceMonPortPos = new BlockPos(8, 3, 3);
        h.setBlock(aliceMonPortPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.EAST));
        var aliceMonPort = h.getBlockEntity(aliceMonPortPos, MatterMonitorBlockEntity.class);
        aliceMonPort.placedBy(alice, ItemStack.EMPTY);
        aliceMonPort.setSecurityMode(alice, SecurityMode.PRIVATE);
        aliceMonPort.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        var aliceJade = aliceMonPort.jadeReading(alice);
        h.assertTrue(aliceJade.ready() && aliceJade.primary() == 50_000L,
                "Owner's own PRIVATE monitor behind own PRIVATE Energy Matrix port should read 50,000 FE, got " + aliceJade.primary());
        h.succeed();
    }

    /** P0-04 & P1-01: ControllerEnergyBudget nested release, silent rollback with zero setChanged() during simulation, and serverTick re-entrancy guard. */
    private static void p004P101EnergyBudgetAndReentrancy(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1a. P0-04: ControllerEnergyBudget nested ABORT + partial outer release must not double-subtract or throw!
        var budget = new ControllerEnergyBudget(1_000);
        try (var outer = Transaction.openRoot()) {
            int outerMoved = budget.insert(1L, 600, 0, outer, allowed -> {
                try (var inner = Transaction.open(outer)) {
                    int innerMoved = budget.insert(1L, 300, 0, inner, innerAllowed -> 200);
                    h.assertTrue(innerMoved == 200, "Inner nested insert should report 200");
                    // Abort inner without committing!
                }
                // After inner aborts, inner's 200 must be reverted; outer now moves 350 of its 600 allowance -> unused = 250!
                return 350;
            });
            h.assertTrue(outerMoved == 350, "Outer insert moved mismatch: " + outerMoved);
            h.assertTrue(budget.remaining(1L, 0) == 650, "Budget remaining after nested abort + partial outer move must be 650, got " + budget.remaining(1L, 0));
            outer.commit();
        }
        h.assertTrue(budget.remaining(1L, 0) == 650, "Committed budget remaining mismatch: " + budget.remaining(1L, 0));

        // 1b. P0-04: ControllerEnergyBudget nested COMMIT + partial outer release must preserve BOTH inner & outer spend!
        var commitBudget = new ControllerEnergyBudget(1_000);
        try (var outer = Transaction.openRoot()) {
            int outerMoved = commitBudget.insert(2L, 600, 0, outer, allowed -> {
                try (var inner = Transaction.open(outer)) {
                    int innerMoved = commitBudget.insert(2L, 300, 0, inner, innerAllowed -> 200);
                    h.assertTrue(innerMoved == 200, "Inner nested commit insert should report 200");
                    inner.commit();
                }
                // Inner committed 200; outer moves 350 of its 600 allowance (unused=250) -> total spent = 200 + 350 = 550, remaining = 450!
                return 350;
            });
            h.assertTrue(outerMoved == 350, "Outer insert with nested commit moved mismatch: " + outerMoved);
            h.assertTrue(commitBudget.remaining(2L, 0) == 450,
                    "Budget remaining after nested COMMIT (200) + outer move (350) must be 450, got " + commitBudget.remaining(2L, 0));
            outer.commit();
        }
        h.assertTrue(commitBudget.remaining(2L, 0) == 450, "Committed nested-commit budget remaining mismatch: " + commitBudget.remaining(2L, 0));

        // 2. P0-04b: Simulated extract + rollback on MachineBlockEntity energy handler must NEVER fire comparator/neighbor callbacks!
        // Place solid STONE supports under both generator and comparator so DiodeBlock keeps the comparator alive,
        // verify positive detection of setChanged() first, then assert ZERO callbacks during simulation & abort, then positive detection on commit!
        var genPos = new BlockPos(3, 2, 3);
        var compPos = genPos.west();
        h.setBlock(genPos.below(), Blocks.STONE.defaultBlockState());
        h.setBlock(compPos.below(), Blocks.STONE.defaultBlockState());
        h.setBlock(genPos, ModContent.MACHINES.get(MachineKind.CRYSTAL_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        h.setBlock(compPos, Blocks.COMPARATOR.defaultBlockState().setValue(net.minecraft.world.level.block.ComparatorBlock.FACING, Direction.EAST));
        var gen = h.getBlockEntity(genPos, MachineBlockEntity.class);
        gen.placedBy(owner, ItemStack.EMPTY);
        gen.energy().set(10_000);
        BlockPos absGen = h.absolutePos(genPos);
        BlockPos absComp = h.absolutePos(compPos);
        h.assertTrue(level.getBlockState(absComp).is(Blocks.COMPARATOR),
                "P2-07 test setup: comparator did not stay placed on stone support!");
        // Positive control: calling gen.setChanged() MUST schedule the adjacent comparator via Level.updateNeighbourForOutputSignal!
        gen.setChanged();
        h.assertTrue(level.getBlockTicks().hasScheduledTick(absComp, Blocks.COMPARATOR),
                "P2-07 positive control failed: gen.setChanged() did not schedule adjacent comparator!");
        level.getBlockTicks().clearArea(new net.minecraft.world.level.levelgen.structure.BoundingBox(absComp));
        h.assertTrue(!level.getBlockTicks().hasScheduledTick(absComp, Blocks.COMPARATOR),
                "P2-07 test setup: comparator tick was not cleared!");

        var energyCap = level.getCapability(Capabilities.Energy.BLOCK, absGen, Direction.EAST);
        h.assertTrue(energyCap != null, "Generator EAST energy capability missing");
        try (var simTx = Transaction.openRoot()) {
            int extracted = energyCap.extract(4_000, simTx);
            h.assertTrue(extracted == 2_048, "Simulated extract rate mismatch: " + extracted);
            h.assertTrue(!level.getBlockTicks().hasScheduledTick(absComp, Blocks.COMPARATOR),
                    "P0-04: EnergyHandler.extract() fired comparator callback inside open simulation transaction!");
            // Abort simTx -> revertToSnapshot must be silent (no setChanged() / updateNeighbourForOutputSignal!)
        }
        h.assertTrue(!level.getBlockTicks().hasScheduledTick(absComp, Blocks.COMPARATOR),
                "P0-04: EnergyHandler rollback fired comparator callback on abort!");
        h.assertTrue(gen.energy().getAmountAsInt() == 10_000, "Rollback did not restore exact 10,000 FE: " + gen.energy().getAmountAsInt());
        // Positive control on commit: committing an extract MUST publish setChanged() and schedule the comparator!
        try (var commitTx = Transaction.openRoot()) {
            h.assertTrue(energyCap.extract(2_048, commitTx) == 2_048, "Commit extract failed");
            commitTx.commit();
        }
        h.assertTrue(level.getBlockTicks().hasScheduledTick(absComp, Blocks.COMPARATOR),
                "P0-04 positive control: committed EnergyHandler.extract() did not notify adjacent comparator!");
        h.assertTrue(gen.energy().getAmountAsInt() == 7_952, "Committed extract FE mismatch: " + gen.energy().getAmountAsInt());

        // 3. P1-01: Real re-entrant serverTick() recursion from a live neighbor EnergyHandler callback (both inside insert AND onRootCommit)!
        var thermalPos = new BlockPos(6, 2, 3);
        var hookPos = thermalPos.east();
        BlockPos absHook = h.absolutePos(hookPos);
        h.setBlock(thermalPos.below(), Blocks.LAVA.defaultBlockState());
        h.setBlock(thermalPos.above(), Blocks.BLUE_ICE.defaultBlockState());
        h.setBlock(thermalPos, ModContent.MACHINES.get(MachineKind.THERMAL_GRADIENT_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        h.setBlock(hookPos, Blocks.STRUCTURE_VOID.defaultBlockState());
        var thermal = h.getBlockEntity(thermalPos, MachineBlockEntity.class);
        thermal.placedBy(owner, ItemStack.EMPTY);
        thermal.energy().set(0);

        AtomicInteger receivedFe = new AtomicInteger();
        AtomicInteger recursiveCalls = new AtomicInteger();
        SnapshotJournal<Integer> hookJournal = new SnapshotJournal<>() {
            @Override protected Integer createSnapshot() { return receivedFe.get(); }
            @Override protected void revertToSnapshot(Integer snapshot) { receivedFe.set(snapshot); }
            @Override protected void onRootCommit(Integer originalState) {
                recursiveCalls.incrementAndGet();
                thermal.serverTick(); // Re-entrant call during root commit inside active serverTick()!
            }
        };
        TEST_ENERGY_HOOKS.put(absHook, new EnergyHandler() {
            @Override public long getAmountAsLong() { return receivedFe.get(); }
            @Override public long getCapacityAsLong() { return 1_000_000L; }
            @Override public int insert(int amount, TransactionContext tx) {
                hookJournal.updateSnapshots(tx);
                receivedFe.addAndGet(amount);
                recursiveCalls.incrementAndGet();
                thermal.serverTick(); // Re-entrant call directly inside active EnergyHandler.insert()!
                return amount;
            }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
        });
        try {
            level.invalidateCapabilities(absHook);
            thermal.serverTick();
            h.assertTrue(recursiveCalls.get() >= 2,
                    "P1-01 test setup: expected both insert & onRootCommit re-entrant callbacks to fire, got " + recursiveCalls.get());
            h.assertTrue(receivedFe.get() + thermal.energy().getAmountAsInt() == 192,
                    "P1-01: Re-entrant serverTick() caused double generation or FE drift: received=" + receivedFe.get()
                            + " stored=" + thermal.energy().getAmountAsInt());
        } finally {
            TEST_ENERGY_HOOKS.remove(absHook);
            level.invalidateCapabilities(absHook);
        }
        h.succeed();
    }

    /** P0-05, P1-10, P1-11, P2-01: Oversized/transient fluids rejected; registry-backed ENCHANTMENTS fluid survives drop->upgrade->STREAM_CODEC->place; malformed tank items rejected on place. */
    private static void p005TankCodecsAndMalformed(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(3, 2, 3);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(pos)));
        h.setBlock(pos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(pos, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);

        // 1. P0-05: 40 KiB CUSTOM_DATA fluid MUST be rejected before accepting any unit!
        CompoundTag huge = new CompoundTag();
        huge.putString("bloat", "B".repeat(40_000));
        var hugeFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.CUSTOM_DATA, CustomData.of(huge))
                .build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tank.internalFluidBridge().insert(0, hugeFluid, 1_000, tx) == 0,
                    "P0-05: Pressurized Tank accepted 40 KiB fluid that would blow portable ItemStack wire limits!");
        }

        // 2. P1-11: Persistent registry-backed DataComponents.ENCHANTMENTS fluid MUST be accepted and survive drop -> upgrade -> STREAM_CODEC -> place losslessly!
        var enchLookup = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        var unbreaking = enchLookup.getOrThrow(Enchantments.UNBREAKING);
        var enchMutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
        enchMutable.set(unbreaking, 2);
        var enchFluid = FluidResource.of(Fluids.WATER, DataComponentPatch.builder()
                .set(DataComponents.ENCHANTMENTS, enchMutable.toImmutable())
                .build());
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tank.internalFluidBridge().insert(0, enchFluid, 4_000, tx) == 4_000,
                    "P1-11: Pressurized Tank rejected valid persistent ENCHANTMENTS fluid");
            tx.commit();
        }
        ItemStack tankDrop = tank.getBlockState().getDrops(new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(pos)))
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, new ItemStack(Items.NETHERITE_PICKAXE))
                .withOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, tank))
                .stream().filter(s -> s.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().asItem())).findFirst().orElseThrow();

        var grid = CraftingInput.of(3, 3, List.of(
                new ItemStack(ModContent.LUMIVEX_INGOT.get()), new ItemStack(ModContent.PRESSURE_SEAL.get()), new ItemStack(ModContent.LUMIVEX_INGOT.get()),
                new ItemStack(Items.GLASS), tankDrop.copy(), new ItemStack(Items.GLASS),
                new ItemStack(ModContent.OPTICAL_CIRCUIT.get()), new ItemStack(ModContent.DIAMOND_LATTICE.get()), new ItemStack(ModContent.OPTICAL_CIRCUIT.get())));
        var match = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, grid, level);
        h.assertTrue(match.isPresent(), "P1-11: Tank upgrade matches() rejected ENCHANTMENTS fluid tank");
        ItemStack upgraded = match.get().value().assemble(grid);
        h.assertTrue(upgraded.is(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.REINFORCED).get().asItem()),
                "P1-11: Tank upgrade assemble() failed for registry-backed ENCHANTMENTS fluid!");

        // Real ItemStack.STREAM_CODEC roundtrip
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
        ItemStack.STREAM_CODEC.encode(buf, upgraded);
        ItemStack wireCopy = ItemStack.STREAM_CODEC.decode(buf);
        h.assertTrue(ItemStack.isSameItemSameComponents(upgraded, wireCopy), "P1-11: ItemStack.STREAM_CODEC altered upgraded tank!");

        // Real ChemicalTankItem.place() into world -> exact ENCHANTMENTS fluid preserved!
        var placePos = new BlockPos(6, 2, 3);
        h.setBlock(placePos.below(), Blocks.STONE.defaultBlockState());
        var placeHit = new BlockHitResult(Vec3.atBottomCenterOf(h.absolutePos(placePos)), Direction.UP, h.absolutePos(placePos.below()), false);
        var placeRes = ((BlockItem) wireCopy.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, wireCopy, placeHit));
        h.assertTrue(placeRes.consumesAction(), "P1-11: Real ChemicalTankItem.place() failed for ENCHANTMENTS tank");
        var placedTank = h.getBlockEntity(placePos, ChemicalTankBlockEntity.class);
        h.assertTrue(placedTank.storedAmount() == 4_000L && enchFluid.equals(placedTank.storedFluid()),
                "P1-11: Placed upgraded tank lost ENCHANTMENTS fluid identity: " + placedTank.storedFluid());

        // 3. P2-01: Malformed portable tank items MUST be rejected by real ChemicalTankItem.place() WITHOUT consuming the stack!
        var badPlacePos = new BlockPos(9, 2, 3);
        h.setBlock(badPlacePos.below(), Blocks.STONE.defaultBlockState());
        var badHit = new BlockHitResult(Vec3.atBottomCenterOf(h.absolutePos(badPlacePos)), Direction.UP, h.absolutePos(badPlacePos.below()), false);

        // (a) Invalid port nibble 15
        ItemStack badPorts = new ItemStack(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get());
        CompoundTag badPortsTag = new CompoundTag();
        badPortsTag.putInt("schema", 2);
        badPortsTag.putInt("ports", 0x0000FA);
        badPorts.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.CHEMICAL_TANK_ENTITY.get(), badPortsTag));
        h.assertTrue(!((BlockItem) badPorts.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, badPorts, badHit)).consumesAction()
                        && badPorts.getCount() == 1 && h.getBlockState(badPlacePos).isAir(),
                "P2-01: Malformed port nibble 15 was placed instead of rejected!");

        // (b) Hidden "slots" inside portable tank item
        ItemStack hiddenSlots = new ItemStack(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get());
        CompoundTag hiddenSlotsTag = new CompoundTag();
        hiddenSlotsTag.putInt("schema", 2);
        hiddenSlotsTag.put("slots", new ListTag());
        hiddenSlots.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.CHEMICAL_TANK_ENTITY.get(), hiddenSlotsTag));
        h.assertTrue(!((BlockItem) hiddenSlots.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, hiddenSlots, badHit)).consumesAction()
                        && hiddenSlots.getCount() == 1 && h.getBlockState(badPlacePos).isAir(),
                "P2-01: Hidden 'slots' tank item was placed instead of rejected!");

        // (c) Non-canonical void_excess byte = 2
        ItemStack badVoid = new ItemStack(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get());
        CompoundTag badVoidTag = new CompoundTag();
        badVoidTag.putInt("schema", 2);
        badVoidTag.put("void_excess", ByteTag.valueOf((byte) 2));
        badVoid.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.CHEMICAL_TANK_ENTITY.get(), badVoidTag));
        h.assertTrue(!((BlockItem) badVoid.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, badVoid, badHit)).consumesAction()
                        && badVoid.getCount() == 1 && h.getBlockState(badPlacePos).isAir(),
                "P2-01: Non-canonical void_excess byte was placed instead of rejected!");

        // (d) Wrong BlockEntityType in BLOCK_ENTITY_DATA
        ItemStack wrongType = new ItemStack(ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get());
        CompoundTag wrongTypeTag = new CompoundTag();
        wrongTypeTag.putInt("schema", 1);
        wrongType.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(ModContent.PIPE_VALVE_ENTITY.get(), wrongTypeTag));
        h.assertTrue(!((BlockItem) wrongType.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, wrongType, badHit)).consumesAction()
                        && wrongType.getCount() == 1 && h.getBlockState(badPlacePos).isAir(),
                "P2-01: Foreign BE type in tank BLOCK_ENTITY_DATA was consumed instead of rejected!");
        h.succeed();
    }

    /** P0-06 & P2-06: Placing filled Wind/Resonance Generator under Sculk Vein refuses cleanly without data loss; foreign BreakBlockEvent on base cancels segment break. */
    private static void p006P206SculkAndBaseBreakHook(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Build a filled portable Resonance Generator item (with 80,000 FE + battery in Slot 1)
        BlockPos tmpPos = new BlockPos(2, 2, 2);
        h.setBlock(tmpPos, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var tmpGen = h.getBlockEntity(tmpPos, MachineBlockEntity.class);
        tmpGen.placedBy(owner, ItemStack.EMPTY);
        tmpGen.energy().set(80_000);
        tmpGen.setItem(1, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get()));
        ItemStack filledRes = tmpGen.getBlockState().getDrops(new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, Vec3.atCenterOf(h.absolutePos(tmpPos)))
                .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, new ItemStack(Items.NETHERITE_PICKAXE))
                .withOptionalParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, tmpGen))
                .stream().filter(s -> s.is(ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().asItem())).findFirst().orElseThrow();
        h.setBlock(tmpPos, Blocks.AIR.defaultBlockState());
        h.setBlock(tmpPos.above(), Blocks.AIR.defaultBlockState());

        // P0-06: Side-attached SCULK_VEIN at y+1 -> real BlockItem.place() MUST reject BEFORE consuming item!
        BlockPos resTarget = new BlockPos(5, 2, 5);
        h.setBlock(resTarget.below(), Blocks.STONE.defaultBlockState());
        h.setBlock(resTarget.above().north(), Blocks.STONE.defaultBlockState());
        h.setBlock(resTarget.above(), Blocks.SCULK_VEIN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.NORTH), true));
        var resHit = new BlockHitResult(Vec3.atBottomCenterOf(h.absolutePos(resTarget)), Direction.UP, h.absolutePos(resTarget.below()), false);
        var resPlace = ((BlockItem) filledRes.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, filledRes, resHit));
        h.assertTrue(!resPlace.consumesAction(), "P0-06: Resonance Generator placed into Sculk Vein instead of refusing!");
        h.assertTrue(filledRes.getCount() == 1 && filledRes.has(DataComponents.BLOCK_ENTITY_DATA),
                "P0-06: Refused Resonance Generator lost item or BLOCK_ENTITY_DATA!");
        h.assertTrue(h.getBlockState(resTarget).isAir(), "P0-06: Refused Resonance Generator left behind an orphaned base!");

        // Same for Wind Generator with SCULK_VEIN at y+2!
        ItemStack windItem = new ItemStack(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get());
        BlockPos windTarget = new BlockPos(9, 2, 5);
        h.setBlock(windTarget.below(), Blocks.STONE.defaultBlockState());
        h.setBlock(windTarget.above(2).north(), Blocks.STONE.defaultBlockState());
        h.setBlock(windTarget.above(2), Blocks.SCULK_VEIN.defaultBlockState().setValue(MultifaceBlock.getFaceProperty(Direction.NORTH), true));
        var windHit = new BlockHitResult(Vec3.atBottomCenterOf(h.absolutePos(windTarget)), Direction.UP, h.absolutePos(windTarget.below()), false);
        var windPlace = ((BlockItem) windItem.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, windItem, windHit));
        h.assertTrue(!windPlace.consumesAction() && windItem.getCount() == 1 && h.getBlockState(windTarget).isAir() && h.getBlockState(windTarget.above()).isAir(),
                "P0-06: Wind Generator placed under Sculk Vein at y+2 or left orphaned segments!");

        // P2-06: Place a complete Wind Generator cleanly, register a foreign BreakBlockEvent listener protecting ONLY basePos, and attempt to break upper segment!
        BlockPos fullWindPos = new BlockPos(2, 2, 7);
        h.setBlock(fullWindPos.below(), Blocks.STONE.defaultBlockState());
        ItemStack cleanWind = new ItemStack(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get());
        var cleanHit = new BlockHitResult(Vec3.atBottomCenterOf(h.absolutePos(fullWindPos)), Direction.UP, h.absolutePos(fullWindPos.below()), false);
        h.assertTrue(((BlockItem) cleanWind.getItem()).place(new BlockPlaceContext(level, owner, InteractionHand.MAIN_HAND, cleanWind, cleanHit)).consumesAction(),
                "Clean Wind Generator placement failed");
        BlockPos absBase = h.absolutePos(fullWindPos);
        BlockPos absTop = absBase.above(2);
        h.assertTrue(level.getBlockState(absTop).getBlock() instanceof PassiveGeneratorPartBlock, "Wind top segment missing");

        AtomicBoolean baseHookFired = new AtomicBoolean(false);
        Consumer<BreakBlockEvent> foreignProtector = event -> {
            if (event.getLevel() == level && event.getPos().equals(absBase)) {
                baseHookFired.set(true);
                event.setCanceled(true);
            }
        };
        NeoForge.EVENT_BUS.addListener(foreignProtector);
        try {
            var breakTop = NeoForge.EVENT_BUS.post(new BreakBlockEvent(level, absTop, level.getBlockState(absTop), owner));
            h.assertTrue(baseHookFired.get(), "P2-06: Foreign BreakBlockEvent listener for basePos was never invoked when breaking upper segment!");
            h.assertTrue(breakTop.isCanceled(), "P2-06: Breaking upper segment was NOT cancelled when foreign listener protected basePos!");
            h.assertTrue(level.getBlockState(absBase).getBlock() instanceof MachineBlock
                            && level.getBlockState(absTop).getBlock() instanceof PassiveGeneratorPartBlock,
                    "P2-06: Base or upper segment was damaged despite cancelled BreakBlockEvent!");
        } finally {
            NeoForge.EVENT_BUS.unregister(foreignProtector);
        }
        h.succeed();
    }

    /** P1-02, P1-03, P1-04, P2-02, P2-03: 66-panel wall zero-overlap, open menu invalidation, chunk-edge zero load, PRIVATE redaction/ACTIVE=false, reset idempotence. */
    private static void p102MonitorWallsMenuChunkReset(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. P2-03: Expanding a TANK_LEVEL monitor left, resetting new master to SUBSTANCE/OFF, then recomputing MUST NOT resurrect old slave config!
        BlockPos rightPos = new BlockPos(4, 2, 2);
        BlockPos leftPos = new BlockPos(3, 2, 2); // facing NORTH -> wallRight = WEST (-X), wallLeft = EAST (+X); place both to test!
        h.setBlock(rightPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var mA = h.getBlockEntity(rightPos, MatterMonitorBlockEntity.class);
        mA.placedBy(owner, ItemStack.EMPTY);
        MatterMonitorWall.recomputeAround(level, h.absolutePos(rightPos), Direction.NORTH);
        mA.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null, MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 40, 15);

        // Expand with a neighbor so one tile becomes new master (demoting old master to slave)
        BlockPos expandPos = h.absolutePos(rightPos).relative(MatterMonitorWall.wallLeft(Direction.NORTH));
        level.setBlock(expandPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_ALL);
        var mB = (MatterMonitorBlockEntity) level.getBlockEntity(expandPos);
        mB.placedBy(owner, ItemStack.EMPTY);
        MatterMonitorWall.recomputeAround(level, expandPos, Direction.NORTH);
        var master = mA.findLoadedWallMaster();
        h.assertTrue(master != null && master == mB && master.displayMode() == MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL,
                "Wall expansion did not elect new bottom-left master or adopt config");
        // Explicitly reset new master to SUBSTANCE / target=null / OFF
        master.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null, MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10);
        // Recompute wall again -> MUST stay SUBSTANCE / OFF!
        MatterMonitorWall.recomputeAround(level, expandPos, Direction.NORTH);
        h.assertTrue(master.displayMode() == MatterMonitorBlockEntity.DisplayMode.SUBSTANCE
                        && master.thresholdMode() == MatterMonitorBlockEntity.ThresholdMode.OFF,
                "P2-03: Recomputing reset wall resurrected old slave config: " + master.displayMode());

        // 2. P1-03: Open MatterMonitorMenu MUST become invalid when its panel becomes a slave (wall expansion) or splits/rotates!
        try (var cap = MenuPacketCapture.connect(level)) {
            var sp = cap.player();
            BlockPos singlePos = new BlockPos(8, 2, 2);
            sp.setPos(Vec3.atCenterOf(h.absolutePos(singlePos)));
            h.setBlock(singlePos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
            var mSingle = h.getBlockEntity(singlePos, MatterMonitorBlockEntity.class);
            mSingle.placedBy(sp, ItemStack.EMPTY);
            MatterMonitorWall.recomputeAround(level, h.absolutePos(singlePos), Direction.NORTH);
            var menu = new MatterMonitorMenu(1, sp.getInventory(), mSingle, h.absolutePos(singlePos));
            sp.containerMenu = menu;
            h.assertTrue(menu.stillValid(sp), "Open menu on 1x1 monitor should initially be valid");

            // Expand to the left -> mSingle is demoted to slave!
            BlockPos leftOfSingle = h.absolutePos(singlePos).relative(MatterMonitorWall.wallLeft(Direction.NORTH));
            level.setBlock(leftOfSingle, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_ALL);
            var mNewLeft = (MatterMonitorBlockEntity) level.getBlockEntity(leftOfSingle);
            mNewLeft.placedBy(sp, ItemStack.EMPTY);
            MatterMonitorWall.recomputeAround(level, leftOfSingle, Direction.NORTH);
            h.assertTrue(!menu.stillValid(sp), "P1-03: Open MatterMonitorMenu stayed valid after its master was demoted to slave!");
            // Re-open on new master, then break slave -> wall generation increments -> menu closes!
            var menu2 = new MatterMonitorMenu(2, sp.getInventory(), mNewLeft, leftOfSingle);
            sp.containerMenu = menu2;
            h.assertTrue(menu2.stillValid(sp), "Menu on 2x1 master should be valid");
            level.setBlock(h.absolutePos(singlePos), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            MatterMonitorWall.recomputeAround(level, h.absolutePos(singlePos), Direction.NORTH);
            h.assertTrue(!menu2.stillValid(sp), "P1-03: Open MatterMonitorMenu stayed valid after wall split!");

            // P1-03: Rotating a 1x1 monitor MUST also invalidate its open MatterMonitorMenu!
            var menuRot = new MatterMonitorMenu(3, sp.getInventory(), mNewLeft, leftOfSingle);
            sp.containerMenu = menuRot;
            h.assertTrue(menuRot.stillValid(sp), "Menu on 1x1 monitor before rotation should be valid");
            level.setBlock(leftOfSingle, level.getBlockState(leftOfSingle).setValue(MatterMonitorBlock.FACING, Direction.EAST), Block.UPDATE_CLIENTS);
            mNewLeft.afterRotation(level, Direction.NORTH);
            h.assertTrue(!menuRot.stillValid(sp), "P1-03: Open MatterMonitorMenu stayed valid after 1x1 monitor rotation!");
        }

        // 3. P2-02: Locked PRIVATE monitor connected to a live Drive MUST keep ACTIVE == false and omit mode/thresholds from getUpdateTag!
        BlockPos privMonPos = new BlockPos(2, 2, 6);
        BlockPos privDrivePos = new BlockPos(2, 2, 7);
        h.setBlock(privDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var privDrive = h.getBlockEntity(privDrivePos, MachineBlockEntity.class);
        privDrive.placedBy(owner, ItemStack.EMPTY);
        privDrive.setItem(privDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        h.setBlock(privMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var privMon = h.getBlockEntity(privMonPos, MatterMonitorBlockEntity.class);
        privMon.placedBy(owner, ItemStack.EMPTY);
        privMon.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_STATUS, null, MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 65, 85);
        privMon.setSecurityMode(owner, SecurityMode.PRIVATE);
        privMon.refreshTelemetryNow();
        h.assertTrue(!h.getBlockState(privMonPos).getValue(MatterMonitorBlock.ACTIVE),
                "P2-02: PRIVATE monitor leaked readiness via public ACTIVE blockstate!");
        CompoundTag privTag = privMon.getUpdateTag(level.registryAccess());
        h.assertTrue(privTag.getBooleanOr("locked", false)
                        && !privTag.contains("mode") && !privTag.contains("tmode")
                        && !privTag.contains("twarn") && !privTag.contains("tcrit"),
                "P2-02: PRIVATE monitor leaked mode or thresholds in public update tag: " + privTag);

        // 4. P1-02 (66-panel wall + disconnected 3x1 in same bucket + bridging -36..-1 & 1..35 at 0!) + P1-04 (chunk-edge zero load)!
        var chunkSource = level.getChunkSource();
        var chunk0 = new ChunkPos(620, 620);
        var chunk1 = new ChunkPos(621, 620);
        var chunk2 = new ChunkPos(622, 620); // stays UNLOADED for P1-04!
        var bridgeChunks = List.of(new ChunkPos(616, 624), new ChunkPos(617, 624), new ChunkPos(618, 624),
                new ChunkPos(619, 624), new ChunkPos(620, 624), new ChunkPos(621, 624));
        chunkSource.addTicketWithRadius(TicketType.FORCED, chunk0, 0);
        chunkSource.addTicketWithRadius(TicketType.FORCED, chunk1, 0);
        for (var bc : bridgeChunks) {
            chunkSource.addTicketWithRadius(TicketType.FORCED, bc, 0);
            level.getChunk(bc.x(), bc.z());
        }
        level.getChunk(chunk0.x(), chunk0.z());
        level.getChunk(chunk1.x(), chunk1.z());
        List<BlockPos> placedWall = new ArrayList<>(66);
        List<BlockPos> separateWall = new ArrayList<>(3);
        List<BlockPos> bridgedWall = new ArrayList<>(72);
        BlockPos edgeMonPos = new BlockPos((chunk1.x() << 4) + 14, 72, (chunk1.z() << 4) + 8);
        BlockPos edgeStonePos = edgeMonPos.east(); // x=15 conductive full block next to unloaded x=16 in chunk2!
        try {
            // P1-02: 22x3 = 66 panels facing NORTH across chunk0 + chunk1 (columns x = 0..21)
            // Plus a COMPLETELY DISCONNECTED 3x1 wall in the same 5x3 bucket row as the right end (separated by 2 air columns)
            // to prove oversized bucket partitioning NEVER grabs or splits unrelated neighbors!
            int baseX = (chunk0.x() << 4) + 2;
            int baseZ = (chunk0.z() << 4) + 4;
            for (int dx = 0; dx < 22; dx++) {
                for (int dy = 0; dy < 3; dy++) {
                    BlockPos wp = new BlockPos(baseX + dx, 64 + dy, baseZ);
                    level.setBlock(wp, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS);
                    if (level.getBlockEntity(wp) instanceof MatterMonitorBlockEntity mon) {
                        mon.placedBy(owner, ItemStack.EMPTY);
                    }
                    placedWall.add(wp);
                }
            }
            // Place disconnected 3x1 wall whose first tile shares the EXACT same 5x3 bucket as (baseX+21, 64, baseZ), separated by 1 air column at +22!
            int endCol = -(baseX + 21);
            int sepCol = -(baseX + 23);
            h.assertTrue(Math.floorDiv(endCol, MatterMonitorWall.MAX_WIDTH) == Math.floorDiv(sepCol, MatterMonitorWall.MAX_WIDTH),
                    "P1-02 setup: expected disconnected tile col=" + sepCol + " to share 5x3 bucket with oversized tail col=" + endCol);
            for (int dx = 23; dx <= 25; dx++) {
                BlockPos spPos = new BlockPos(baseX + dx, 64, baseZ);
                level.setBlock(spPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                if (level.getBlockEntity(spPos) instanceof MatterMonitorBlockEntity mon) {
                    mon.placedBy(owner, ItemStack.EMPTY);
                }
                separateWall.add(spPos);
            }
            MatterMonitorWall.recomputeAround(level, separateWall.getFirst(), Direction.NORTH);
            var sepMasterBefore = ((MatterMonitorBlockEntity) level.getBlockEntity(separateWall.getFirst())).findLoadedWallMaster();
            h.assertTrue(sepMasterBefore != null && sepMasterBefore.wallWidth() == 3 && sepMasterBefore.wallHeight() == 1,
                    "P1-02 setup: disconnected 3x1 neighbor wall did not form 3x1");

            // Recompute 66-panel wall from left corner, then from right corner — verify zero overlap, exact coverage == 66, AND separate 3x1 wall untouched!
            for (BlockPos trigger : List.of(placedWall.getFirst(), placedWall.getLast())) {
                MatterMonitorWall.recomputeAround(level, trigger, Direction.NORTH);
                Map<BlockPos, MatterMonitorBlockEntity> masters = new HashMap<>();
                for (BlockPos wp : placedWall) {
                    var tile = (MatterMonitorBlockEntity) level.getBlockEntity(wp);
                    h.assertTrue(tile != null, "Missing tile in 66-panel wall");
                    var m = tile.findLoadedWallMaster();
                    h.assertTrue(m != null, "P1-02: Tile at " + wp + " has null findLoadedWallMaster in 66-panel wall!");
                    masters.put(m.getBlockPos(), m);
                }
                Set<BlockPos> claimed = new HashSet<>();
                for (var m : masters.values()) {
                    for (BlockPos member : m.wallPositions()) {
                        h.assertTrue(claimed.add(member), "P1-02: Overlapping wall masters claimed " + member + " in 66-panel wall!");
                    }
                }
                h.assertTrue(claimed.size() == 66, "P1-02: 66-panel wall claimed " + claimed.size() + " instead of 66 tiles!");
                var sepMasterAfter = ((MatterMonitorBlockEntity) level.getBlockEntity(separateWall.getFirst())).findLoadedWallMaster();
                h.assertTrue(sepMasterAfter != null && sepMasterAfter.wallWidth() == 3 && sepMasterAfter.wallHeight() == 1,
                        "P1-02: Oversized bucket recompute grabbed or split disconnected 3x1 neighbor wall!");
            }

            // P1-02 Pass 3: Build two already-formed 1-row walls spanning worldCol -36..-1 and 1..35 (world x anchored around centerX),
            // then place the single bridge monitor at col 0 -> ALL 72 panels must reconcile with ZERO overlapping masters & ZERO orphaned slaves!
            int bridgeZ = (bridgeChunks.get(0).z() << 4) + 8;
            int centerX = (bridgeChunks.get(3).x() << 4); // facing SOUTH -> worldCol = +x; align centerX % 5 == 0 so col offsets match -36..-1, 0, 1..35!
            while (Math.floorMod(centerX, MatterMonitorWall.MAX_WIDTH) != 0) centerX++;
            for (int col = -36; col <= -1; col++) {
                BlockPos bp = new BlockPos(centerX + col, 64, bridgeZ);
                level.setBlock(bp, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                ((MatterMonitorBlockEntity) level.getBlockEntity(bp)).placedBy(owner, ItemStack.EMPTY);
                bridgedWall.add(bp);
            }
            for (int col = 1; col <= 35; col++) {
                BlockPos bp = new BlockPos(centerX + col, 64, bridgeZ);
                level.setBlock(bp, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                ((MatterMonitorBlockEntity) level.getBlockEntity(bp)).placedBy(owner, ItemStack.EMPTY);
                bridgedWall.add(bp);
            }
            MatterMonitorWall.recomputeAround(level, new BlockPos(centerX - 1, 64, bridgeZ), Direction.SOUTH);
            MatterMonitorWall.recomputeAround(level, new BlockPos(centerX + 1, 64, bridgeZ), Direction.SOUTH);
            // Now place the bridge at col 0!
            BlockPos bridgePos = new BlockPos(centerX, 64, bridgeZ);
            level.setBlock(bridgePos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.SOUTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            ((MatterMonitorBlockEntity) level.getBlockEntity(bridgePos)).placedBy(owner, ItemStack.EMPTY);
            bridgedWall.add(bridgePos);
            MatterMonitorWall.recomputeAround(level, bridgePos, Direction.SOUTH);

            Map<BlockPos, MatterMonitorBlockEntity> bridgeMasters = new HashMap<>();
            for (BlockPos bp : bridgedWall) {
                var tile = (MatterMonitorBlockEntity) level.getBlockEntity(bp);
                h.assertTrue(tile != null, "Missing tile in bridged 72-panel wall");
                var m = tile.findLoadedWallMaster();
                h.assertTrue(m != null, "P1-02: Bridged tile at " + bp + " lost its master (orphaned slave)!");
                bridgeMasters.put(m.getBlockPos(), m);
            }
            Set<BlockPos> bridgeClaimed = new HashSet<>();
            for (var m : bridgeMasters.values()) {
                for (BlockPos member : m.wallPositions()) {
                    h.assertTrue(bridgeClaimed.add(member),
                            "P1-02: Overlapping old/new masters claimed " + member + " after bridging -36..-1 & 1..35!");
                }
            }
            h.assertTrue(bridgeClaimed.size() == 72, "P1-02: Bridged wall claimed " + bridgeClaimed.size() + " instead of 72 tiles!");

            // P1-04: Monitor at x=14, conductive STONE at x=15, chunk2 (x=16) UNLOADED -> placedBy + recomputeAround MUST NOT load chunk2!
            h.assertTrue(chunkSource.getChunkNow(chunk2.x(), chunk2.z()) == null,
                    "P1-04 setup: chunk2 should be unloaded before monitor placement");
            level.setBlock(edgeStonePos, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            h.assertTrue(chunkSource.getChunkNow(chunk2.x(), chunk2.z()) == null,
                    "P1-04 setup: placing conductive stone with UPDATE_KNOWN_SHAPE should leave chunk2 unloaded");
            level.setBlock(edgeMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            var edgeMon = (MatterMonitorBlockEntity) level.getBlockEntity(edgeMonPos);
            edgeMon.placedBy(owner, ItemStack.EMPTY);
            level.setBlock(edgeMonPos.above(), ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            var edgeMonTop = (MatterMonitorBlockEntity) level.getBlockEntity(edgeMonPos.above());
            edgeMonTop.placedBy(owner, ItemStack.EMPTY);
            h.assertTrue(chunkSource.getChunkNow(chunk2.x(), chunk2.z()) == null,
                    "P1-04: MatterMonitorBlockEntity.placedBy() synchronously loaded unloaded neighbor chunk2!");
            MatterMonitorWall.recomputeAround(level, edgeMonPos, Direction.NORTH);
            h.assertTrue(chunkSource.getChunkNow(chunk2.x(), chunk2.z()) == null,
                    "P1-04: MatterMonitorWall.recomputeAround synchronously loaded unloaded neighbor chunk2 via conductive block at x=15!");
        } finally {
            for (BlockPos wp : placedWall) level.setBlock(wp, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            for (BlockPos spPos : separateWall) level.setBlock(spPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            for (BlockPos bp : bridgedWall) level.setBlock(bp, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(edgeMonPos.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(edgeMonPos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(edgeStonePos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            chunkSource.removeTicketWithRadius(TicketType.FORCED, chunk0, 0);
            chunkSource.removeTicketWithRadius(TicketType.FORCED, chunk1, 0);
            for (var bc : bridgeChunks) chunkSource.removeTicketWithRadius(TicketType.FORCED, bc, 0);
        }
        h.succeed();
    }

    /** P1-05..P1-09: Card stack identity, offhand cell zero-mask, Level Emitter resourceFilter/thresholds, atomic tank paste & STEP_SIDE, strict owner-only security. */
    private static void p105ConfigCardRegressions(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var guest = h.makeMockPlayer(GameType.SURVIVAL);
        var trusted = h.makeMockPlayer(GameType.SURVIVAL);
        var op = makeOperator(level, UUID.randomUUID(), "TestOperator");
        var fakeOwner = FakePlayerFactory.get(level, new GameProfile(owner.getUUID(), "FakeOwnerCard"));

        // 1. P1-05 + P1-08 (sanitizedForMenu & STEP_SIDE upper bits): Card stack identity binding across hand-swap, copy-swap, hotbar-switch!
        try (var cap = MenuPacketCapture.connect(level)) {
            var sp = cap.player();
            sp.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(2, 2, 2))));
            var setupA = new ConfigurationCardData.MatterMonitorSetup(
                    MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null, MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 30, 10, SecurityMode.PUBLIC);
            var setupB = new ConfigurationCardData.MatterMonitorSetup(
                    MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null, MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 80, 95, SecurityMode.PRIVATE);
            ItemStack cardA = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            CompoundTag bloatedA = ConfigurationCardData.fromMatterMonitor(setupA).copyTag();
            bloatedA.putString("extra_junk", "Z".repeat(32_768));
            cardA.set(ConfigurationCardData.TYPE.get(), new ConfigurationCardData(bloatedA));
            ItemStack cardB = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            cardB.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(setupB));

            // Verify writeInit strips 32 KiB junk via sanitizedForMenu()
            RegistryFriendlyByteBuf initBuf = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess(), ConnectionType.NEOFORGE);
            ConfigurationCardMenu.writeInit(initBuf, 0, cardA.get(ConfigurationCardData.TYPE.get()));
            h.assertTrue(initBuf.readableBytes() < 1_024, "P1-08: ConfigurationCardMenu.writeInit leaked 32 KiB extra NBT onto wire: " + initBuf.readableBytes());

            sp.getInventory().setSelectedSlot(0);
            sp.getInventory().setItem(0, cardA);
            sp.setItemInHand(InteractionHand.OFF_HAND, cardB);
            var menu = new ConfigurationCardMenu(1, sp.getInventory(), InteractionHand.MAIN_HAND, cardA);
            sp.containerMenu = menu;
            h.assertTrue(menu.stillValid(sp), "Menu should be valid on opened cardA");

            // P1-08: STEP_SIDE rejects unknown upper bits (0x100 or 0x08)!
            var tankCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            int tankPorts = PortSides.pack(s -> s == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED : MachinePortMode.AUTOMATIC);
            tankCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPressurizedTank(
                    new ConfigurationCardData.PressurizedTankSetup(PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.BUFFER,
                            TankFilter.NONE, false, tankPorts, SecurityMode.PUBLIC)));
            sp.getInventory().setItem(1, tankCard);
            sp.getInventory().setSelectedSlot(1);
            var tankMenu = new ConfigurationCardMenu(2, sp.getInventory(), InteractionHand.MAIN_HAND, tankCard);
            sp.containerMenu = tankMenu;
            h.assertTrue(!tankMenu.handleAction(sp, ConfigurationCardPayload.Action.STEP_SIDE, 0x102),
                    "P1-08: STEP_SIDE accepted unknown upper bit 0x100!");
            h.assertTrue(!tankMenu.handleAction(sp, ConfigurationCardPayload.Action.STEP_SIDE, 0x0A),
                    "P1-08: STEP_SIDE accepted reserved bit 0x08!");
            h.assertTrue(tankMenu.handleAction(sp, ConfigurationCardPayload.Action.STEP_SIDE, MachinePortMode.Side.LEFT.ordinal()),
                    "Valid STEP_SIDE should succeed");

            // Back to cardA in slot 0: simulate hand swap (F) -> cardB now in slot 0 -> menu MUST reject CLEAR_CARD and leave cardB untouched!
            sp.getInventory().setSelectedSlot(0);
            sp.containerMenu = menu;
            ItemStack mainNow = sp.getMainHandItem();
            ItemStack offNow = sp.getOffhandItem();
            sp.setItemInHand(InteractionHand.MAIN_HAND, offNow);
            sp.setItemInHand(InteractionHand.OFF_HAND, mainNow);
            h.assertTrue(!menu.stillValid(sp), "P1-05: Menu stayed valid after hand swap!");
            h.assertTrue(!menu.handleAction(sp, ConfigurationCardPayload.Action.CLEAR_CARD, 0),
                    "P1-05: CLEAR_CARD succeeded after hand swap and mutated cardB!");
            h.assertTrue(cardB.get(ConfigurationCardData.TYPE.get()) != null, "P1-05: cardB was wiped by swapped-hand menu!");

            // Swap back, then replace slot 0 with a fresh IDENTICAL copy of cardA -> reference identity mismatch MUST invalidate menu!
            sp.setItemInHand(InteractionHand.MAIN_HAND, cardA.copy());
            h.assertTrue(!menu.stillValid(sp), "P1-05: Menu stayed valid when slot 0 was replaced with a new identical stack instance!");

            // Put original cardA back, then switch selected hotbar slot to 1 -> MUST invalidate menu!
            sp.setItemInHand(InteractionHand.MAIN_HAND, cardA);
            h.assertTrue(menu.stillValid(sp), "Original cardA restored to slot 0");
            sp.getInventory().setSelectedSlot(1);
            h.assertTrue(!menu.stillValid(sp), "P1-05: Menu stayed valid after hotbar slot switch!");
        }

        // 2. P1-06: Disabled MASK_FILTER on offhand cell right-click MUST return FAIL and leave cell partition unchanged!
        var ironKey = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var copperKey = SubstanceKey.of("rematter:copper", Phase.SOLID);
        ItemStack offhandCell = new ItemStack(ModContent.MATTER_CELL_4M.get());
        offhandCell.set(CellPartitionData.TYPE.get(), CellPartitionData.from(new CellPartitionData.Spec(true, Set.of(copperKey))));
        ItemStack filterCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        filterCard.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromCellFilter(new CellPartitionData.Spec(true, Set.of(ironKey))).withApplyMask(0));
        owner.setItemInHand(InteractionHand.MAIN_HAND, filterCard);
        owner.setItemInHand(InteractionHand.OFF_HAND, offhandCell);
        owner.setShiftKeyDown(false);
        var handRes = filterCard.getItem().use(level, owner, InteractionHand.MAIN_HAND);
        h.assertTrue(handRes == InteractionResult.FAIL, "P1-06: Offhand cell paste with disabled MASK_FILTER did not return FAIL!");
        h.assertTrue(CellPartitionData.read(offhandCell).orElseThrow().allowed().equals(java.util.Set.of(copperKey)),
                "P1-06: Disabled MASK_FILTER overwrote offhand cell partition!");

        // 3. P1-07: Level Emitter FLUID_LEVEL/GAS_LEVEL resourceFilter roundtrip, invalidResourceFilter preservation, and deselected threshold refusal!
        BlockPos srcEmPos = new BlockPos(3, 2, 3);
        BlockPos dstEmPos = new BlockPos(5, 2, 3);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(dstEmPos)));
        h.setBlock(srcEmPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
        h.setBlock(dstEmPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
        var srcEm = h.getBlockEntity(srcEmPos, MatterLevelEmitterBlockEntity.class);
        var dstEm = h.getBlockEntity(dstEmPos, MatterLevelEmitterBlockEntity.class);
        srcEm.placedBy(owner, ItemStack.EMPTY);
        dstEm.placedBy(owner, ItemStack.EMPTY);
        var waterId = Identifier.fromNamespaceAndPath("minecraft", "water");
        var lavaId = Identifier.fromNamespaceAndPath("minecraft", "lava");
        srcEm.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 2_000L, false, false, 0L, waterId);
        dstEm.configure(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, 5_000L, false, false, 0L, lavaId);

        ItemStack emCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        owner.setShiftKeyDown(true);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(srcEmPos), emCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(srcEmPos)), Direction.UP, h.absolutePos(srcEmPos), false)).consumesAction(),
                "Copying FLUID_LEVEL emitter failed");
        owner.setShiftKeyDown(false);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstEmPos), emCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstEmPos)), Direction.UP, h.absolutePos(dstEmPos), false)).consumesAction(),
                "Pasting FLUID_LEVEL emitter failed");
        h.assertTrue(waterId.equals(dstEm.resourceFilter()), "P1-07: Pasting FLUID_LEVEL emitter did not copy resourceFilter (still " + dstEm.resourceFilter() + ")");

        // Incompatible ENERGY_PERCENT mode-only paste onto target with threshold 2000 MUST fail cleanly without clamping 2000 -> 100!
        ItemStack pctCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        pctCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLevelEmitter(
                new ConfigurationCardData.EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT, null, null, 50L, false, false, 0L, SecurityMode.PUBLIC),
                ConfigurationCardData.MASK_MODE));
        var clampRes = ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstEmPos), pctCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstEmPos)), Direction.UP, h.absolutePos(dstEmPos), false));
        h.assertTrue(clampRes == InteractionResult.FAIL, "P1-07: Incompatible ENERGY_PERCENT mode-only paste should fail");
        h.assertTrue(dstEm.sensorMode() == MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL && dstEm.threshold() == 2_000L,
                "P1-07: Incompatible mode-only paste mutated or clamped deselected threshold: mode=" + dstEm.sensorMode() + " thr=" + dstEm.threshold());

        // Reverse direction (P1-07 Pass 2): MASK_THRESHOLDS-only paste (threshold=2000) onto ENERGY_PERCENT target (50%) MUST fail cleanly without clamping 2000 -> 100!
        srcEm.configure(MatterLevelEmitterBlockEntity.SensorMode.ENERGY_PERCENT, null, 50L, false, false, 20L, null);
        ItemStack bigThreshOnlyCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        bigThreshOnlyCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLevelEmitter(
                new ConfigurationCardData.EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode.SUBSTANCE, null, null, 2_000L, false, false, 450L, SecurityMode.PUBLIC),
                ConfigurationCardData.MASK_THRESHOLDS));
        var revClampRes = ConfigurationCardInteractions.interact(owner, level, h.absolutePos(srcEmPos), bigThreshOnlyCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(srcEmPos)), Direction.UP, h.absolutePos(srcEmPos), false));
        h.assertTrue(revClampRes == InteractionResult.FAIL && srcEm.threshold() == 50L && srcEm.resetThreshold() == 20L,
                "P1-07: MASK_THRESHOLDS-only paste with 2000 clamped onto ENERGY_PERCENT target instead of failing: thr=" + srcEm.threshold());

        // Invalid resource_filter tag: copy MUST fail; paste with MASK_FILTER OFF MUST preserve invalidResourceFilterTag!
        CompoundTag corruptEmTag = new CompoundTag();
        corruptEmTag.putInt("schema", 1);
        corruptEmTag.putString("owner", owner.getUUID().toString());
        corruptEmTag.putString("sensor_mode", "fluid_level");
        corruptEmTag.put("resource_filter", IntTag.valueOf(1));
        corruptEmTag.putLong("threshold", 1_000L);
        dstEm.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), corruptEmTag));
        h.assertTrue(dstEm.hasInvalidResourceFilter(), "Failed to load invalidResourceFilterTag onto emitter");
        owner.setShiftKeyDown(true);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstEmPos), emCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstEmPos)), Direction.UP, h.absolutePos(dstEmPos), false)) == InteractionResult.FAIL,
                "P1-07: Shift-copy from emitter with invalidResourceFilterTag must fail");
        owner.setShiftKeyDown(false);
        ItemStack threshOnlyCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        threshOnlyCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromLevelEmitter(
                new ConfigurationCardData.EmitterSetup(MatterLevelEmitterBlockEntity.SensorMode.FLUID_LEVEL, null, null, 7_777L, false, false, 0L, SecurityMode.PUBLIC),
                ConfigurationCardData.MASK_THRESHOLDS));
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, h.absolutePos(dstEmPos), threshOnlyCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(dstEmPos)), Direction.UP, h.absolutePos(dstEmPos), false)).consumesAction(),
                "Thresholds-only paste onto emitter should succeed");
        h.assertTrue(dstEm.hasInvalidResourceFilter() && dstEm.threshold() == 7_777L,
                "P1-07: Pasting MASK_THRESHOLDS wiped preserved invalidResourceFilterTag!");

        // 4. P1-08: Atomic Pressurized Tank paste rejects missing registry fluid WITHOUT mutating ports or voidExcess!
        BlockPos atomTankPos = new BlockPos(8, 2, 3);
        h.setBlock(atomTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var atomTank = h.getBlockEntity(atomTankPos, ChemicalTankBlockEntity.class);
        atomTank.placedBy(owner, ItemStack.EMPTY);
        int customPorts = PortSides.pack(s -> s == MachinePortMode.Side.FRONT ? MachinePortMode.DISABLED
                : (s == MachinePortMode.Side.LEFT ? MachinePortMode.FLUID_OUTPUT : MachinePortMode.AUTOMATIC));
        ItemStack missingFluidTankCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        missingFluidTankCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromPressurizedTank(
                new ConfigurationCardData.PressurizedTankSetup(PressurizedTankTier.BASIC, ChemicalTankBlockEntity.TransferMode.DRAIN_TO_NETWORK,
                        TankFilter.ofFluid(Identifier.fromNamespaceAndPath("missingmod", "unregistered_fluid")),
                        true, customPorts, SecurityMode.PUBLIC)));
        var atomRes = ConfigurationCardInteractions.interact(owner, level, h.absolutePos(atomTankPos), missingFluidTankCard,
                new BlockHitResult(Vec3.atCenterOf(h.absolutePos(atomTankPos)), Direction.UP, h.absolutePos(atomTankPos), false));
        h.assertTrue(atomRes == InteractionResult.FAIL, "P1-08: Tank card with unregistered fluid must fail");
        h.assertTrue(atomTank.portMode(MachinePortMode.Side.LEFT) == MachinePortMode.AUTOMATIC && !atomTank.voidExcess(),
                "P1-08: Failed Tank card partially mutated ports or voidExcess!");

        // 5. P1-09: Strict owner-only security rule across Owner, Guest, Trusted, real Server Operator, FakePlayer, and Unowned target!
        BlockPos secMonPos = new BlockPos(3, 2, 7);
        h.setBlock(secMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var secMon = h.getBlockEntity(secMonPos, MatterMonitorBlockEntity.class);
        secMon.placedBy(owner, ItemStack.EMPTY);
        secMon.setSecurityMode(owner, SecurityMode.PRIVATE);
        BlockPos absSecMon = h.absolutePos(secMonPos);
        var secHit = new BlockHitResult(Vec3.atCenterOf(absSecMon), Direction.NORTH, absSecMon, false);
        owner.setPos(Vec3.atCenterOf(absSecMon));
        guest.setPos(Vec3.atCenterOf(absSecMon));
        trusted.setPos(Vec3.atCenterOf(absSecMon));
        op.setPos(Vec3.atCenterOf(absSecMon));
        fakeOwner.setPos(Vec3.atCenterOf(absSecMon));

        ItemStack secOnlyPublic = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        secOnlyPublic.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(
                new ConfigurationCardData.MatterMonitorSetup(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                        MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PUBLIC),
                ConfigurationCardData.MASK_SECURITY));

        var trustData = SecurityTrustSavedData.get(level.getServer());
        trustData.add(owner.getUUID(), trusted.getUUID(), "TrustedBuddy");
        try {
            // Guest denied
            h.assertTrue(ConfigurationCardInteractions.interact(guest, level, absSecMon, secOnlyPublic, secHit) == InteractionResult.FAIL
                    && secMon.securityMode() == SecurityMode.PRIVATE, "P1-09: Guest changed security via card!");
            // Trusted teammate denied (even on TRUSTED monitor!)
            secMon.setSecurityMode(owner, SecurityMode.TRUSTED);
            h.assertTrue(ConfigurationCardInteractions.interact(trusted, level, absSecMon, secOnlyPublic, secHit) == InteractionResult.FAIL
                    && secMon.securityMode() == SecurityMode.TRUSTED, "P1-09: Trusted teammate changed security via card!");
            // Real Server Operator (COMMANDS_GAMEMASTER) denied on PRIVATE monitor!
            secMon.setSecurityMode(owner, SecurityMode.PRIVATE);
            h.assertTrue(ConfigurationCardInteractions.interact(op, level, absSecMon, secOnlyPublic, secHit) == InteractionResult.FAIL
                    && secMon.securityMode() == SecurityMode.PRIVATE, "P1-09: Operator bypassed strict owner-only card security rule!");
            // FakePlayer with Owner's UUID denied!
            h.assertTrue(ConfigurationCardInteractions.interact(fakeOwner, level, absSecMon, secOnlyPublic, secHit) == InteractionResult.FAIL
                    && secMon.securityMode() == SecurityMode.PRIVATE, "P1-09: FakePlayer changed security via card!");
            // Real Owner succeeds!
            h.assertTrue(ConfigurationCardInteractions.interact(owner, level, absSecMon, secOnlyPublic, secHit).consumesAction()
                    && secMon.securityMode() == SecurityMode.PUBLIC, "P1-09: Real owner should succeed with MASK_SECURITY!");

            // Unowned monitor (owner == null) AND unowned Drive with Bay-0 cell: test through FULL ServerPlayerGameMode.useItemOn() event dispatch!
            // RightClickBlock MUST cancel FAIL so Vanilla never falls through to block.useWithoutItem() and claims ownership!
            BlockPos unownedPos = new BlockPos(6, 2, 7);
            h.setBlock(unownedPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
            var unownedMon = h.getBlockEntity(unownedPos, MatterMonitorBlockEntity.class);
            BlockPos absUnowned = h.absolutePos(unownedPos);
            ItemStack secOnlyPrivate = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            secOnlyPrivate.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(
                    new ConfigurationCardData.MatterMonitorSetup(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                            MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PRIVATE),
                    ConfigurationCardData.MASK_SECURITY));

            BlockPos unownedDrivePos = new BlockPos(8, 2, 7);
            h.setBlock(unownedDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
            var unownedDrive = h.getBlockEntity(unownedDrivePos, MachineBlockEntity.class);
            unownedDrive.setItem(unownedDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            BlockPos absUnownedDrive = h.absolutePos(unownedDrivePos);
            ItemStack driveSecOnly = new ItemStack(ModContent.CONFIGURATION_CARD.get());
            driveSecOnly.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMachine(
                    new ConfigurationCardData.MachineSetup(MachineKind.DRIVE, 0, RedstoneMode.IGNORED, false, false, false, false,
                            "", MachineSettings.DEFAULT, MachineSoundLevel.HIGH, null, false, false,
                            OreProcessing.LeachingMode.OFF, SecurityMode.PRIVATE),
                    ConfigurationCardData.MASK_SECURITY));

            try (var realCap = MenuPacketCapture.connect(level)) {
                var sp = realCap.player();
                sp.setPos(Vec3.atCenterOf(absUnowned));
                sp.setItemInHand(InteractionHand.MAIN_HAND, secOnlyPrivate);
                var monRes = sp.gameMode.useItemOn(sp, level, secOnlyPrivate, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absUnowned), Direction.NORTH, absUnowned, false));
                h.assertTrue(monRes == InteractionResult.FAIL && unownedMon.owner() == null
                                && unownedMon.securityMode() == SecurityMode.PUBLIC && sp.containerMenu == sp.inventoryMenu,
                        "P1-09: Full useItemOn() allowed unowned Monitor to be claimed or opened on denied MASK_SECURITY-only paste!");

                // Also test INCOMPATIBLE Drive card (driveSecOnly) on unowned Monitor -> must NOT claim ownership!
                sp.setItemInHand(InteractionHand.MAIN_HAND, driveSecOnly);
                var incompatMonRes = sp.gameMode.useItemOn(sp, level, driveSecOnly, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absUnowned), Direction.NORTH, absUnowned, false));
                h.assertTrue(incompatMonRes == InteractionResult.FAIL && unownedMon.owner() == null
                                && unownedMon.securityMode() == SecurityMode.PUBLIC && sp.containerMenu == sp.inventoryMenu,
                        "P1-09: Incompatible Drive card claimed unowned Monitor via setup==null interact!");

                sp.setPos(Vec3.atCenterOf(absUnownedDrive));
                sp.setItemInHand(InteractionHand.MAIN_HAND, driveSecOnly);
                // Aim directly at Bay 0 on the Drive's NORTH front face (facing NORTH -> left=+X -> x+0.75, y+0.75 = Bay 0!)
                Vec3 bay0HitLoc = new Vec3(absUnownedDrive.getX() + 0.75, absUnownedDrive.getY() + 0.75, absUnownedDrive.getZ());
                BlockHitResult bay0Hit = new BlockHitResult(bay0HitLoc, Direction.NORTH, absUnownedDrive, false);
                h.assertTrue(DriveBayInteraction.hitBay(absUnownedDrive, Direction.NORTH, bay0Hit) == 0,
                        "P2-07 test setup: expected Bay 0 hit on NORTH Drive face, got " + DriveBayInteraction.hitBay(absUnownedDrive, Direction.NORTH, bay0Hit));
                var driveRes = sp.gameMode.useItemOn(sp, level, driveSecOnly, InteractionHand.MAIN_HAND, bay0Hit);
                h.assertTrue(driveRes == InteractionResult.FAIL && unownedDrive.networkOwner() == null
                                && unownedDrive.securityMode() == SecurityMode.PUBLIC && sp.containerMenu == sp.inventoryMenu,
                        "P1-09: Full useItemOn() on Drive Bay 0 prematurely claimed unowned Drive on denied MASK_SECURITY-only paste!");

                // P1-09 Pass 4: Late validation failure on unowned Level Emitter (threshold 1000 + ENERGY_PERCENT mode-only)
                // and unowned Pressurized Tank (unregistered fluid filter) MUST leave owner == null!
                BlockPos unownedEmPos = new BlockPos(2, 2, 7);
                h.setBlock(unownedEmPos, ModContent.MATTER_LEVEL_EMITTER.get().defaultBlockState().setValue(MatterLevelEmitterBlock.FACING, Direction.NORTH));
                var unownedEm = h.getBlockEntity(unownedEmPos, MatterLevelEmitterBlockEntity.class);
                BlockPos absUnownedEm = h.absolutePos(unownedEmPos);
                sp.setPos(Vec3.atCenterOf(absUnownedEm));
                sp.setItemInHand(InteractionHand.MAIN_HAND, pctCard);
                var unownedEmRes = sp.gameMode.useItemOn(sp, level, pctCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absUnownedEm), Direction.UP, absUnownedEm, false));
                h.assertTrue(unownedEmRes == InteractionResult.FAIL && unownedEm.owner() == null
                                && unownedEm.threshold() == MatterLevelEmitterBlockEntity.DEFAULT_THRESHOLD,
                        "P1-09: Late validation failure on unowned Level Emitter claimed ownership!");

                BlockPos unownedTankPos = new BlockPos(4, 2, 7);
                h.setBlock(unownedTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get().defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
                var unownedTank = h.getBlockEntity(unownedTankPos, ChemicalTankBlockEntity.class);
                BlockPos absUnownedTank = h.absolutePos(unownedTankPos);
                sp.setPos(Vec3.atCenterOf(absUnownedTank));
                sp.setItemInHand(InteractionHand.MAIN_HAND, missingFluidTankCard);
                var unownedTankRes = sp.gameMode.useItemOn(sp, level, missingFluidTankCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absUnownedTank), Direction.UP, absUnownedTank, false));
                h.assertTrue(unownedTankRes == InteractionResult.FAIL && unownedTank.owner() == null
                                && !unownedTank.voidExcess(),
                        "P1-09: Late validation failure on unowned Pressurized Tank claimed ownership!");

                // P2 Pass 5: Unowned locked Energy Cube (schema 91) and unowned Machine with unsupportedData (schema 91)
                // MUST reject both paste and shift-copy immediately without claiming ownership!
                BlockPos lockedCubePos = new BlockPos(2, 2, 8);
                h.setBlock(lockedCubePos, ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState());
                var lockedCube = h.getBlockEntity(lockedCubePos, EnergyCubeBlockEntity.class);
                var futureCubeTag = new CompoundTag();
                futureCubeTag.putInt("schema", 91);
                lockedCube.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), futureCubeTag));
                h.assertTrue(lockedCube.locked() && lockedCube.owner() == null,
                        "P2 Pass 5 test setup: locked cube must start locked and unowned");
                BlockPos absLockedCube = h.absolutePos(lockedCubePos);
                ItemStack validCubeCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
                validCubeCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromEnergyCube(
                        new ConfigurationCardData.EnergyCubeSetup(EnergyCubeTier.BASIC, 0, SecurityMode.PUBLIC),
                        ConfigurationCardData.MASK_SIDES));
                sp.setPos(Vec3.atCenterOf(absLockedCube));
                sp.setItemInHand(InteractionHand.MAIN_HAND, validCubeCard);
                var lockedCubePaste = sp.gameMode.useItemOn(sp, level, validCubeCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absLockedCube), Direction.UP, absLockedCube, false));
                h.assertTrue(lockedCubePaste == InteractionResult.FAIL && lockedCube.owner() == null && lockedCube.locked(),
                        "P2 Pass 5: Valid card paste on unowned locked Energy Cube claimed ownership!");
                sp.setShiftKeyDown(true);
                var lockedCubeCopy = sp.gameMode.useItemOn(sp, level, validCubeCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absLockedCube), Direction.UP, absLockedCube, false));
                sp.setShiftKeyDown(false);
                h.assertTrue(lockedCubeCopy == InteractionResult.FAIL && lockedCube.owner() == null && lockedCube.locked(),
                        "P2 Pass 5: Shift-copy on unowned locked Energy Cube claimed ownership!");

                BlockPos lockedMachPos = new BlockPos(4, 2, 8);
                h.setBlock(lockedMachPos, ModContent.MACHINES.get(MachineKind.DECOMPOSER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
                var lockedMach = h.getBlockEntity(lockedMachPos, MachineBlockEntity.class);
                var futureMachTag = new CompoundTag();
                futureMachTag.putInt("schema", 91);
                lockedMach.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(
                        net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), futureMachTag));
                h.assertTrue(lockedMach.hasUnsupportedData() && lockedMach.networkOwner() == null,
                        "P2 Pass 5 test setup: unsupported machine must start locked and unowned");
                BlockPos absLockedMach = h.absolutePos(lockedMachPos);
                ItemStack validMachCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
                validMachCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMachine(
                        new ConfigurationCardData.MachineSetup(MachineKind.DECOMPOSER, 0, RedstoneMode.HIGH, false, false, false, false,
                                "", MachineSettings.DEFAULT, MachineSoundLevel.HIGH, null, false, false,
                                OreProcessing.LeachingMode.OFF, SecurityMode.PUBLIC),
                        ConfigurationCardData.MASK_REDSTONE));
                sp.setPos(Vec3.atCenterOf(absLockedMach));
                sp.setItemInHand(InteractionHand.MAIN_HAND, validMachCard);
                var lockedMachPaste = sp.gameMode.useItemOn(sp, level, validMachCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absLockedMach), Direction.UP, absLockedMach, false));
                h.assertTrue(lockedMachPaste == InteractionResult.FAIL && lockedMach.networkOwner() == null && lockedMach.hasUnsupportedData(),
                        "P2 Pass 5: Valid card paste on unowned unsupported Machine claimed ownership!");
                sp.setShiftKeyDown(true);
                var lockedMachCopy = sp.gameMode.useItemOn(sp, level, validMachCard, InteractionHand.MAIN_HAND,
                        new BlockHitResult(Vec3.atCenterOf(absLockedMach), Direction.UP, absLockedMach, false));
                sp.setShiftKeyDown(false);
                h.assertTrue(lockedMachCopy == InteractionResult.FAIL && lockedMach.networkOwner() == null && lockedMach.hasUnsupportedData(),
                        "P2 Pass 5: Shift-copy on unowned unsupported Machine claimed ownership!");
            }
        } finally {
            trustData.remove(owner.getUUID(), trusted.getUUID());
        }
        h.succeed();
    }

    /** P2-07: Primal Matter Cable network topology limit (1,024 routed nodes accepted vs 1,025 routed nodes -> network_too_large). */
    private static void p207PrimalCableNodeLimit(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var chunkSource = level.getChunkSource();
        var chunk = new ChunkPos(640, 640);
        chunkSource.addTicketWithRadius(TicketType.FORCED, chunk, 0);
        level.getChunk(chunk.x(), chunk.z());
        int bx = chunk.x() << 4;
        int bz = chunk.z() << 4;
        // Build a non-touching 3D serpentine path inside a single chunk (y layers every 2 blocks, x lanes every 2 blocks)
        // so BFS shortest path visits EVERY cable between Drive (index 0) and Terminal (index 1023 or 1024)!
        List<BlockPos> path = new ArrayList<>(1_100);
        int x = 0, y = 64, z = 0;
        int zDir = 1, xDir = 1;
        path.add(new BlockPos(bx + x, y, bz + z));
        while (path.size() < 1_030) {
            // Walk along Z from 0..14 (or 14..0)
            for (int step = 0; step < 14 && path.size() < 1_030; step++) {
                z += zDir;
                path.add(new BlockPos(bx + x, y, bz + z));
            }
            if (path.size() >= 1_030) break;
            // Turn across X by 2 blocks (with 1 connecting block in between) if still inside [0..14], else step UP 2 layers!
            if ((xDir > 0 && x + 2 <= 14) || (xDir < 0 && x - 2 >= 0)) {
                x += xDir;
                path.add(new BlockPos(bx + x, y, bz + z));
                x += xDir;
                path.add(new BlockPos(bx + x, y, bz + z));
                zDir = -zDir;
            } else {
                y += 1;
                path.add(new BlockPos(bx + x, y, bz + z));
                y += 1;
                path.add(new BlockPos(bx + x, y, bz + z));
                xDir = -xDir;
                zDir = -zDir;
            }
        }
        List<BlockPos> placed = new ArrayList<>(1_030);
        try {
            // Node 0: Drive with a 4M cell
            BlockPos drivePos = path.get(0);
            level.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS);
            var drive = (MachineBlockEntity) level.getBlockEntity(drivePos);
            drive.placedBy(owner, ItemStack.EMPTY);
            drive.setItem(drive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            placed.add(drivePos);

            // Nodes 1..1022: 1,022 Primal Matter Cables
            for (int i = 1; i <= 1_022; i++) {
                BlockPos cp = path.get(i);
                level.setBlock(cp, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS);
                CableOwners.set(level, cp, owner.getUUID(), SecurityMode.PUBLIC);
                placed.add(cp);
            }
            // Node 1023 (1,024th node total): Terminal facing opposite to incoming cable -> BACK connects to cable!
            BlockPos term1024Pos = path.get(1_023);
            Direction fromPrev1024 = Direction.getApproximateNearest(
                    term1024Pos.getX() - path.get(1_022).getX(),
                    term1024Pos.getY() - path.get(1_022).getY(),
                    term1024Pos.getZ() - path.get(1_022).getZ());
            Direction termFacing = fromPrev1024.getAxis().isHorizontal() ? fromPrev1024 : Direction.NORTH;
            level.setBlock(term1024Pos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, termFacing), Block.UPDATE_CLIENTS);
            var term1024 = (MachineBlockEntity) level.getBlockEntity(term1024Pos);
            term1024.placedBy(owner, ItemStack.EMPTY);
            placed.add(term1024Pos);

            var net1024 = MachineMatterNetwork.discover(drive);
            h.assertTrue("ready".equals(net1024.status()),
                    "P2-07: 1,024-node Primal Matter Cable network expected 'ready', got '" + net1024.status() + "'!");

            // Convert node 1023 to a 1,023rd Primal Cable and place Drive at node 1024 (1,025th node total) -> MUST report network_too_large!
            level.setBlock(term1024Pos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS);
            CableOwners.set(level, term1024Pos, owner.getUUID(), SecurityMode.PUBLIC);
            BlockPos term1025Pos = path.get(1_024);
            Direction fromPrev1025 = Direction.getApproximateNearest(
                    term1025Pos.getX() - term1024Pos.getX(),
                    term1025Pos.getY() - term1024Pos.getY(),
                    term1025Pos.getZ() - term1024Pos.getZ());
            Direction termFacing2 = fromPrev1025.getAxis().isHorizontal() ? fromPrev1025 : Direction.NORTH;
            level.setBlock(term1025Pos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, termFacing2), Block.UPDATE_CLIENTS);
            var term1025 = (MachineBlockEntity) level.getBlockEntity(term1025Pos);
            term1025.placedBy(owner, ItemStack.EMPTY);
            placed.add(term1025Pos);

            var net1025 = MachineMatterNetwork.discover(drive);
            h.assertTrue("network_too_large".equals(net1025.status()),
                    "P2-07: 1,025-node Primal Matter Cable network did NOT trigger network_too_large (got " + net1025.status() + ")!");

            // P1 (ControllerThroughput NO_CABLE) + P2-07: Real Primal Matter Cable 65,536 u/t Matter transfer via advanceTransfer()
            // AND mixed-tier Basic cable fallback to 128 u/t!
            BlockPos mDrivePos = new BlockPos(bx + 1, 130, bz + 2);
            BlockPos mCable1Pos = new BlockPos(bx + 2, 130, bz + 2);
            BlockPos mCable2Pos = new BlockPos(bx + 3, 130, bz + 2);
            BlockPos mWorkerPos = new BlockPos(bx + 4, 130, bz + 2);
            level.setBlock(mDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            var mDrive = (MachineBlockEntity) level.getBlockEntity(mDrivePos);
            mDrive.placedBy(owner, ItemStack.EMPTY);
            mDrive.setItem(mDrive.cellSlotForBay(0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
            level.setBlock(mCable1Pos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            CableOwners.set(level, mCable1Pos, owner.getUUID(), SecurityMode.PUBLIC);
            level.setBlock(mCable2Pos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            CableOwners.set(level, mCable2Pos, owner.getUUID(), SecurityMode.PUBLIC);
            level.setBlock(mWorkerPos, ModContent.MACHINES.get(MachineKind.SYNTHESIZER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            var mWorker = (MachineBlockEntity) level.getBlockEntity(mWorkerPos);
            mWorker.placedBy(owner, ItemStack.EMPTY);
            placed.add(mDrivePos);
            placed.add(mCable1Pos);
            placed.add(mCable2Pos);
            placed.add(mWorkerPos);

            var primalMatterNet = MachineMatterNetwork.discover(mWorker);
            h.assertTrue(primalMatterNet.ready(), "Primal Matter route must be ready: " + primalMatterNet.status());
            h.assertTrue(primalMatterNet.throughputTier(mWorker) == MatterCableBlock.Tier.PRIMAL
                            && primalMatterNet.matterRate(mWorker) == MatterCableBlock.Tier.PRIMAL.matterRate(),
                    "P1: Pure Primal Matter Cable route fell back to " + primalMatterNet.throughputTier(mWorker)
                            + " (" + primalMatterNet.matterRate(mWorker) + " u/t) instead of PRIMAL (65,536 u/t)!");
            ControllerThroughput primalWork = new ControllerThroughput();
            boolean doneTick1 = primalMatterNet.advanceTransfer(mWorker, primalWork, "primal_job", 100_000L, 10L, Map.of(), Map.of());
            h.assertTrue(!doneTick1 && primalWork.paid() == 65_536L,
                    "P1/P2-07: Tick 1 Primal advanceTransfer expected 65,536 u paid, got " + primalWork.paid());
            boolean doneTick2 = primalMatterNet.advanceTransfer(mWorker, primalWork, "primal_job", 100_000L, 11L, Map.of(), Map.of());
            h.assertTrue(doneTick2 && primalWork.paid() == 100_000L,
                    "P1/P2-07: Tick 2 Primal advanceTransfer did not finish remaining 34,464 u (paid=" + primalWork.paid() + ")");

            // Replace 1 cable with Basic Matter Cable -> route must cap strictly at 128 u/t!
            level.setBlock(mCable2Pos, ModContent.MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            CableOwners.set(level, mCable2Pos, owner.getUUID(), SecurityMode.PUBLIC);
            var mixedMatterNet = MachineMatterNetwork.discover(mWorker);
            h.assertTrue(mixedMatterNet.throughputTier(mWorker) == MatterCableBlock.Tier.BASIC
                            && mixedMatterNet.matterRate(mWorker) == MatterCableBlock.Tier.BASIC.matterRate(),
                    "P2-07: Mixed Primal+Basic Matter route did not cap at BASIC (128 u/t): " + mixedMatterNet.matterRate(mWorker));
            ControllerThroughput mixedWork = new ControllerThroughput();
            boolean mixedDone1 = mixedMatterNet.advanceTransfer(mWorker, mixedWork, "mixed_job", 500L, 20L, Map.of(), Map.of());
            h.assertTrue(!mixedDone1 && mixedWork.paid() == 128L,
                    "P2-07: Mixed Primal+Basic advanceTransfer expected 128 u paid on tick 1, got " + mixedWork.paid());

            // P2-07: Real Primal Matter Cable full 16,777,216 FE/t transfer ceiling AND transaction abort preservation!
            BlockPos sourceTestPos = new BlockPos(bx + 1, 120, bz + 2);
            BlockPos cableTestPos = new BlockPos(bx + 2, 120, bz + 2);
            BlockPos sinkTestPos = cableTestPos.east();
            level.setBlock(sourceTestPos, Blocks.STRUCTURE_VOID.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(cableTestPos, ModContent.PRIMAL_MATTER_CABLE.get().defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            CableOwners.set(level, cableTestPos, owner.getUUID(), SecurityMode.PUBLIC);
            level.setBlock(sinkTestPos, Blocks.STRUCTURE_VOID.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            placed.add(sourceTestPos);
            placed.add(cableTestPos);
            placed.add(sinkTestPos);

            AtomicInteger sinkFe = new AtomicInteger();
            SnapshotJournal<Integer> sinkJournal = new SnapshotJournal<>() {
                @Override protected Integer createSnapshot() { return sinkFe.get(); }
                @Override protected void revertToSnapshot(Integer snap) { sinkFe.set(snap); }
            };
            TEST_ENERGY_HOOKS.put(sourceTestPos, new EnergyHandler() {
                @Override public long getAmountAsLong() { return 50_000_000L; }
                @Override public long getCapacityAsLong() { return 50_000_000L; }
                @Override public int insert(int amount, TransactionContext tx) { return 0; }
                @Override public int extract(int amount, TransactionContext tx) { return 0; }
            });
            TEST_ENERGY_HOOKS.put(sinkTestPos, new EnergyHandler() {
                @Override public long getAmountAsLong() { return sinkFe.get(); }
                @Override public long getCapacityAsLong() { return 50_000_000L; }
                @Override public int insert(int amount, TransactionContext tx) {
                    sinkJournal.updateSnapshots(tx);
                    sinkFe.addAndGet(amount);
                    return amount;
                }
                @Override public int extract(int amount, TransactionContext tx) { return 0; }
            });
            try {
                level.invalidateCapabilities(sourceTestPos);
                level.invalidateCapabilities(sinkTestPos);
                level.invalidateCapabilities(cableTestPos);
                MatterCableBlock.refreshLoadedAround(level, cableTestPos);
                var cableCap = level.getCapability(Capabilities.Energy.BLOCK, cableTestPos, Direction.WEST);
                h.assertTrue(cableCap != null, "P2-07: Primal Matter Cable energy capability missing");
                // 1. Aborted transaction must report full 16,777,216 FE in sim, leave sink at 0, and NOT spend tick budget!
                try (var abortTx = Transaction.openRoot()) {
                    int simMoved = cableCap.insert(20_000_000, abortTx);
                    h.assertTrue(simMoved == MatterCableBlock.Tier.PRIMAL.energyRate(),
                            "P2-07: Primal Cable sim cap mismatch: expected " + MatterCableBlock.Tier.PRIMAL.energyRate() + ", got " + simMoved);
                }
                h.assertTrue(sinkFe.get() == 0, "P2-07: Aborted Primal Cable FE transfer mutated sink: " + sinkFe.get());
                // 2. Committed transaction must move EXACTLY 16,777,216 FE, and a second push in same tick must move 0!
                try (var commitTx = Transaction.openRoot()) {
                    int moved = cableCap.insert(20_000_000, commitTx);
                    h.assertTrue(moved == MatterCableBlock.Tier.PRIMAL.energyRate(),
                            "P2-07: Primal Cable real throughput mismatch: expected " + MatterCableBlock.Tier.PRIMAL.energyRate() + ", got " + moved);
                    commitTx.commit();
                }
                h.assertTrue(sinkFe.get() == MatterCableBlock.Tier.PRIMAL.energyRate(),
                        "P2-07: Sink did not receive exact 16,777,216 FE: " + sinkFe.get());
                try (var overflowTx = Transaction.openRoot()) {
                    h.assertTrue(cableCap.insert(1_000, overflowTx) == 0,
                            "P2-07: Primal Cable exceeded 16,777,216 FE/t ceiling on same tick!");
                }
            } finally {
                TEST_ENERGY_HOOKS.remove(sourceTestPos);
                TEST_ENERGY_HOOKS.remove(sinkTestPos);
                level.invalidateCapabilities(sourceTestPos);
                level.invalidateCapabilities(sinkTestPos);
            }
        } finally {
            for (BlockPos p : placed) {
                CableOwners.set(level, p, null);
                level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
            chunkSource.removeTicketWithRadius(TicketType.FORCED, chunk, 0);
        }
        h.succeed();
    }
}
