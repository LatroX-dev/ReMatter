package dev.latrox.rematter.content;

import com.mojang.authlib.GameProfile;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.energy.EnergyCubeBlock;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeSideMode;
import dev.latrox.rematter.energy.EnergyCubeTier;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CalibratedSculkSensorBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.TripWireHookBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/**
 * Live server GameTests for ReMatter Rev 6:
 * universal Charge-Slot priority (generators, Energy Cubes, Energy Matrix, Energy Reactor),
 * Matter Monitor Option 2A (wallLinked / Solo placement), Redstone Alarm output (7 WARN / 15 CRIT),
 * Vanilla/Mod Item Storage + StorageFilter + Slot Index, Remote Target Configuration Card binding + security,
 * and multi-panel Watchlist / Auto Top-N / Stalled-Worker diagnosis / Sparkline history & privacy boundaries.
 */
@EventBusSubscriber(modid = "rematter")
public final class Rev6FeaturesGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("rev6_charge_slot_priority_generators_and_cubes", Rev6FeaturesGameTests::chargeSlotPriorityGeneratorsAndCubes),
            Map.entry("rev6_charge_slot_priority_matrix_and_reactor", Rev6FeaturesGameTests::chargeSlotPriorityMatrixAndReactor),
            Map.entry("rev6_monitor_option_2a_solo_and_linked", Rev6FeaturesGameTests::monitorOption2aSoloAndLinked),
            Map.entry("monitor_chunk_load_scan_union_and_tick_lifetime", MonitorChunkScanGameTests::denseChunkLoads),
            Map.entry("monitor_chunk_load_remote_then_local_alarm", MonitorChunkScanGameTests::overlappingLocalAndRemote),
            Map.entry("rev6_monitor_redstone_alarm_signals", Rev6FeaturesGameTests::monitorRedstoneAlarmSignals),
            Map.entry("rev6_monitor_item_storage_filter_and_slots", Rev6FeaturesGameTests::monitorItemStorageFilterAndSlots),
            Map.entry("rev6_monitor_remote_target_and_security", Rev6FeaturesGameTests::monitorRemoteTargetAndSecurity),
            Map.entry("rev6_monitor_wall_watchlist_stalled_sparkline_privacy", Rev6FeaturesGameTests::monitorWallWatchlistStalledSparklinePrivacy),
            Map.entry("rev6_p1_energy_cube_commit_replacement_and_multislot", Rev6FeaturesGameTests::energyCubeCommitReplacementAndMultiSlot),
            Map.entry("rev6_p1_monitor_alarm_privacy_rotation_security_and_boundary", Rev6FeaturesGameTests::monitorAlarmPrivacyRotationSecurityAndBoundary),
            Map.entry("rev6_p1_double_chest_loot_and_locked_container", Rev6FeaturesGameTests::doubleChestLootAndLockedContainer),
            Map.entry("rev6_p2_card_solo_slave_block_identity_single_pin_and_corrupt_nbt", Rev6FeaturesGameTests::cardSoloSlaveBlockIdentitySinglePinAndCorruptNbt));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    private static final Map<BlockPos, Runnable> SINK_COMMIT_HOOKS = new ConcurrentHashMap<>();
    private static volatile @org.jspecify.annotations.Nullable Runnable CLOCK_COMMIT_HOOK;
    private static volatile @org.jspecify.annotations.Nullable Runnable SWAP_COMMIT_HOOK;

    @SubscribeEvent
    public static void registerRev6TestCapabilities(RegisterCapabilitiesEvent event) {
        // Test-only packet-aligned battery on COMPASS: accepts ONLY multiples of 400 FE (P2-02 Pass 2 regression).
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) -> new ItemAccessEnergyHandler(access, DataComponents.REPAIR_COST, 4_000, 4_000, 0) {
            @Override
            public int insert(int amount, TransactionContext tx) {
                int aligned = (amount / 400) * 400;
                return aligned <= 0 ? 0 : super.insert(aligned, tx);
            }
        }, Items.COMPASS);
        // Test-only callback battery on CLOCK: runs CLOCK_COMMIT_HOOK during onRootCommit (P2-03 Pass 3 regression).
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) -> new ItemAccessEnergyHandler(access, DataComponents.REPAIR_COST, 4_000, 4_000, 0) {
            private boolean moved;
            private final SnapshotJournal<Boolean> journal = new SnapshotJournal<>() {
                @Override protected Boolean createSnapshot() { return moved; }
                @Override protected void revertToSnapshot(Boolean snapshot) { moved = snapshot; }
                @Override protected void onRootCommit(Boolean originalState) {
                    if (moved) {
                        moved = false;
                        Runnable hook = CLOCK_COMMIT_HOOK;
                        if (hook != null) hook.run();
                    }
                }
            };
            @Override
            public int insert(int amount, TransactionContext tx) {
                int res = super.insert(amount, tx);
                if (res > 0) {
                    journal.updateSnapshots(tx);
                    moved = true;
                }
                return res;
            }
        }, Items.CLOCK);
        // Test-only callback battery on RECOVERY_COMPASS: runs SWAP_COMMIT_HOOK during onRootCommit (P2-02 Pass 4 regression).
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) -> new ItemAccessEnergyHandler(access, DataComponents.REPAIR_COST, 4_000, 4_000, 0) {
            private boolean moved;
            private final SnapshotJournal<Boolean> journal = new SnapshotJournal<>() {
                @Override protected Boolean createSnapshot() { return moved; }
                @Override protected void revertToSnapshot(Boolean snapshot) { moved = snapshot; }
                @Override protected void onRootCommit(Boolean originalState) {
                    if (moved) {
                        moved = false;
                        Runnable hook = SWAP_COMMIT_HOOK;
                        if (hook != null) hook.run();
                    }
                }
            };
            @Override
            public int insert(int amount, TransactionContext tx) {
                int res = super.insert(amount, tx);
                if (res > 0) {
                    journal.updateSnapshots(tx);
                    moved = true;
                }
                return res;
            }
        }, Items.RECOVERY_COMPASS);
        // Test-only energy sink on LAPIS_BLOCK that runs a registered synchronous onRootCommit hook (P1-01 regression).
        event.registerBlock(Capabilities.Energy.BLOCK, (level, pos, state, be, side) -> new EnergyHandler() {
            private boolean accepted;
            private final SnapshotJournal<Boolean> hookJournal = new SnapshotJournal<>() {
                @Override protected Boolean createSnapshot() { return accepted; }
                @Override protected void revertToSnapshot(Boolean snapshot) { accepted = snapshot; }
                @Override protected void onRootCommit(Boolean originalState) {
                    if (accepted) {
                        accepted = false;
                        Runnable hook = SINK_COMMIT_HOOKS.get(pos);
                        if (hook != null) hook.run();
                    }
                }
            };
            @Override public long getAmountAsLong() { return 0L; }
            @Override public long getCapacityAsLong() { return 1_000_000L; }
            @Override public int extract(int amount, TransactionContext tx) { return 0; }
            @Override public int insert(int amount, TransactionContext tx) {
                if (amount <= 0) return 0;
                hookJournal.updateSnapshots(tx);
                accepted = true;
                return amount;
            }
        }, Blocks.LAPIS_BLOCK);
    }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("rev6_features_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 160, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static long itemEnergy(ItemStack stack) {
        if (stack.isEmpty()) return 0L;
        var cap = ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM);
        return cap != null ? cap.getAmountAsLong() : 0L;
    }

    private static MatterMonitorBlockEntity placeMonitor(GameTestHelper h, BlockPos pos, Direction facing, Player owner, boolean solo) {
        h.setBlock(pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, facing));
        var monitor = h.getBlockEntity(pos, MatterMonitorBlockEntity.class);
        boolean prevShift = owner.isShiftKeyDown();
        owner.setShiftKeyDown(solo);
        try {
            monitor.placedBy(owner, ItemStack.EMPTY);
        } finally {
            owner.setShiftKeyDown(prevShift);
        }
        MatterMonitorWall.recomputeAround(h.getLevel(), h.absolutePos(pos), facing);
        return monitor;
    }

    private static EnergyCubeBlockEntity placeCube(GameTestHelper h, BlockPos pos, EnergyCubeTier tier, Player owner) {
        h.setBlock(pos, ModContent.ENERGY_CUBES.get(tier).get().defaultBlockState().setValue(EnergyCubeBlock.FACING, Direction.NORTH));
        var cube = h.getBlockEntity(pos, EnergyCubeBlockEntity.class);
        cube.placedBy(owner, ItemStack.EMPTY);
        return cube;
    }

    private static void chargeSlotPriorityGeneratorsAndCubes(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Crystal Generator directly adjacent to a hungry Resonant Energy Cube (high input rate):
        //    Charge Slot 1 battery must receive FE FIRST before any surplus flows into the hungry external cube!
        BlockPos genPos = new BlockPos(2, 2, 2);
        BlockPos sinkCubePos = new BlockPos(3, 2, 2);
        h.setBlock(genPos, ModContent.MACHINES.get(MachineKind.CRYSTAL_GENERATOR).get()
                .defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var gen = h.getBlockEntity(genPos, MachineBlockEntity.class);
        gen.placedBy(owner, ItemStack.EMPTY);
        gen.setItem(0, new ItemStack(ModContent.MATRIX_CRYSTAL.get()));
        ItemStack genBattery = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.RESONANT).get());
        gen.setItem(1, genBattery);
        if (!gen.running()) gen.toggleRunning();

        var sinkCube = placeCube(h, sinkCubePos, EnergyCubeTier.RESONANT, owner);
        sinkCube.applyCopiedSides(owner, 0); // all sides INPUT

        // 2. Basic Energy Cube with 400 FE in buffer, a hungry external Cube on EAST, and an empty Portable Cell in Charge Slot 0:
        //    Basic Cube output rate is 1,000 FE/t, buffer has 400 FE -> Charge Slot 0 must take all 400 FE BEFORE external sink!
        BlockPos srcCubePos = new BlockPos(6, 2, 2);
        BlockPos extCubePos = new BlockPos(7, 2, 2);
        var srcCube = placeCube(h, srcCubePos, EnergyCubeTier.BASIC, owner);
        var extCube = placeCube(h, extCubePos, EnergyCubeTier.RESONANT, owner);
        extCube.applyCopiedSides(owner, 0); // all sides INPUT
        // Configure srcCube: EAST (LEFT when facing NORTH? Actually facing NORTH: EAST is RIGHT -> let's set ALL sides OUTPUT!)
        int allOutput = 0;
        for (int i = 0; i < 6; i++) allOutput |= (EnergyCubeSideMode.OUTPUT.ordinal() << (i * 2));
        srcCube.applyCopiedSides(owner, allOutput);
        // Load 400 FE into srcCube via Discharge Slot 1 (a partially charged cell) OR direct insertion before switching sides:
        srcCube.applyCopiedSides(owner, 0); // temporarily INPUT to inject exact 400 FE
        var srcCap = h.getLevel().getCapability(Capabilities.Energy.BLOCK, h.absolutePos(srcCubePos), Direction.UP);
        h.assertTrue(srcCap != null, "Basic Cube UP energy capability missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(srcCap.insert(400, tx) == 400, "Failed to seed 400 FE into Basic Energy Cube");
            tx.commit();
        }
        srcCube.applyCopiedSides(owner, allOutput);
        srcCube.setItem(0, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.RESONANT).get()));

        h.runAfterDelay(5, () -> {
            long genBatFe = itemEnergy(gen.getItem(1));
            h.assertTrue(genBatFe > 0L, "Crystal Generator Charge Slot 1 was starved by external cube (FE=" + genBatFe + ")");
            // Crystal Generator produces 120 FE/t; Resonant Portable Cell accepts far more than 120 FE/t, so external cube should have 0 FE!
            h.assertTrue(sinkCube.energy() == 0L,
                    "External cube stole FE before Crystal Generator Charge Slot 1 was saturated! sinkCube=" + sinkCube.energy() + " bat=" + genBatFe);

            long cubeBatFe = itemEnergy(srcCube.getItem(0));
            h.assertTrue(cubeBatFe == 400L, "Energy Cube Charge Slot 0 did not receive full 400 FE first! bat=" + cubeBatFe);
            h.assertTrue(extCube.energy() == 0L, "External cube stole FE from Energy Cube before Charge Slot 0! ext=" + extCube.energy());
            h.succeed();
        });
    }

    private static void chargeSlotPriorityMatrixAndReactor(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Formed 4x3x3 Energy Matrix (x=6..9, y=2..4, z=6..8), port at (6,3,7) facing WEST into hungry Resonant Cube at (5,3,7)
        BlockPos matrixCtrl = new BlockPos(7, 3, 6);
        var casing = ModContent.ENERGY_MATRIX_CASING.get();
        var glass = ModContent.ENERGY_MATRIX_GLASS.get();
        var port = ModContent.ENERGY_MATRIX_PORT.get();
        for (int mx = 6; mx <= 9; mx++) {
            for (int my = 2; my <= 4; my++) {
                for (int mz = 6; mz <= 8; mz++) {
                    BlockPos p = new BlockPos(mx, my, mz);
                    if (p.equals(matrixCtrl)) continue;
                    if (mx >= 7 && mx <= 8 && my == 3 && mz == 7) continue;
                    boolean sideWall = my == 3 && ((mx == 6 || mx == 9) && mz == 7 || (mz == 6 || mz == 8) && mx >= 7 && mx <= 8);
                    if (my == 3 && (mx == 6 || mx == 9) && mz == 7) {
                        h.setBlock(p, port.defaultBlockState().setValue(MachinePortBlock.FACING, mx == 6 ? Direction.WEST : Direction.EAST));
                    } else if (sideWall) {
                        h.setBlock(p, glass);
                    } else {
                        h.setBlock(p, casing);
                    }
                }
            }
        }
        h.setBlock(new BlockPos(7, 3, 7), ModContent.ENERGY_MATRIX_CELLS.get(dev.latrox.rematter.energy.EnergyMatrixCellTier.BASIC).get());
        h.setBlock(new BlockPos(8, 3, 7), ModContent.ENERGY_MATRIX_PROVIDERS.get(dev.latrox.rematter.energy.EnergyMatrixProviderTier.BASIC).get());
        h.setBlock(matrixCtrl, ModContent.MACHINES.get(MachineKind.ENERGY_MATRIX).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH));
        var matrix = h.getBlockEntity(matrixCtrl, MachineBlockEntity.class);
        matrix.placedBy(owner, ItemStack.EMPTY);
        matrix.serverTick();
        h.assertTrue(IndustrialStructure.inspect(matrix).formed(), "Energy Matrix failed to form");

        BlockPos matrixOutPortPos = new BlockPos(6, 3, 7);
        var outPort = h.getBlockEntity(matrixOutPortPos, MachinePortBlockEntity.class);
        outPort.refreshNow();
        var matrixCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(matrixOutPortPos), Direction.WEST);
        h.assertTrue(matrixCap != null, "Energy Matrix port cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(matrixCap.insert(2_000, tx) == 2_000, "Failed to seed 2,000 FE into Energy Matrix");
            tx.commit();
        }
        // Switch port to POWER_OUTPUT and place a hungry Resonant Energy Cube right outside (5,3,7)
        owner.setPos(Vec3.atCenterOf(h.absolutePos(matrixOutPortPos)));
        for (int i = 0; i < 8 && outPort.mode() != MachinePortMode.POWER_OUTPUT; i++) {
            outPort.cycleMode(owner, Direction.WEST);
        }
        h.assertTrue(outPort.mode() == MachinePortMode.POWER_OUTPUT, "Failed to switch Energy Matrix port to POWER_OUTPUT, got " + outPort.mode());
        var matrixSinkCube = placeCube(h, new BlockPos(5, 3, 7), EnergyCubeTier.RESONANT, owner);
        matrixSinkCube.applyCopiedSides(owner, 0); // all INPUT
        matrix.setItem(1, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.RESONANT).get()));

        // 2. Formed 5x5x5 Energy Reactor (x=1..5, y=5..9, z=1..5), port at (1,6,3) facing WEST into hungry Primal Cube at (0,6,3)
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
        var rPort = h.getBlockEntity(rPortPos, MachinePortBlockEntity.class);
        rPort.refreshNow();
        h.getBlockEntity(rPort2Pos, MachinePortBlockEntity.class).refreshNow();
        reactor.serverTick();
        h.assertTrue(IndustrialStructure.inspect(reactor).formed(),
                "Energy Reactor failed to form: " + IndustrialStructure.inspect(reactor).diagnostic());
        owner.setPos(Vec3.atCenterOf(h.absolutePos(rPortPos)));
        for (int i = 0; i < 8 && rPort.mode() != MachinePortMode.POWER_OUTPUT; i++) {
            rPort.cycleMode(owner, Direction.WEST);
        }
        h.assertTrue(rPort.mode() == MachinePortMode.POWER_OUTPUT, "Failed to switch Energy Reactor port to POWER_OUTPUT, got " + rPort.mode());
        var reactorSinkCube = placeCube(h, new BlockPos(0, 6, 3), EnergyCubeTier.PRIMAL, owner);
        reactorSinkCube.applyCopiedSides(owner, 0); // all INPUT
        reactor.setItem(0, new ItemStack(ModContent.MATRIX_CRYSTAL.get()));
        reactor.setItem(1, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.PRIMAL).get()));
        if (!reactor.running()) reactor.toggleRunning();

        h.runAfterDelay(6, () -> {
            long mBat = itemEnergy(matrix.getItem(1));
            h.assertTrue(mBat == 2_000L, "Energy Matrix Slot 1 did not receive full 2,000 FE first! bat=" + mBat + " sink=" + matrixSinkCube.energy());
            h.assertTrue(matrixSinkCube.energy() == 0L, "External cube drained Energy Matrix before Slot 1! sink=" + matrixSinkCube.energy());

            long rBat = itemEnergy(reactor.getItem(1));
            h.assertTrue(rBat > 0L, "Energy Reactor Slot 1 was starved by external port cube!");
            h.assertTrue(reactorSinkCube.energy() == 0L,
                    "External cube stole FE before Energy Reactor Slot 1 was saturated! bat=" + rBat + " sink=" + reactorSinkCube.energy());
            h.succeed();
        });
    }

    private static void monitorOption2aSoloAndLinked(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(3, 2, 2))));

        // Option 2A: Normal placement of two adjacent monitors merges into a 2x1 wall.
        var m1 = placeMonitor(h, new BlockPos(2, 2, 2), Direction.NORTH, owner, false);
        var m2 = placeMonitor(h, new BlockPos(3, 2, 2), Direction.NORTH, owner, false);
        h.assertTrue(m1.wallMaster().wallWidth() == 2 && m1.wallMaster().wallHeight() == 1,
                "Normal placement must merge adjacent monitors into 2x1");

        // Sneak + Place immediately beside them (pos 4,2,2) stays an independent 1x1 Solo panel!
        var mSolo = placeMonitor(h, new BlockPos(4, 2, 2), Direction.NORTH, owner, true);
        h.assertTrue(!mSolo.wallLinked(), "Sneak+Place monitor must start with wallLinked=false");
        h.assertTrue(mSolo.isWallMaster() && mSolo.wallWidth() == 1 && mSolo.wallHeight() == 1,
                "Solo monitor must remain 1x1 beside linked wall");
        h.assertTrue(m1.wallMaster().wallWidth() == 2, "Adjacent 2x1 wall must remain unaffected by Solo neighbor");

        // Configure Solo monitor independently from the 2x1 wall.
        mSolo.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null);
        m1.wallMaster().configure(MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null);
        h.assertTrue(mSolo.displayMode() == MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, "Solo config mismatch");
        h.assertTrue(m1.wallMaster().displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW, "Wall config mismatch");

        // Toggle wallLinked ON -> joins into a 3x1 wall; toggle OFF -> cleanly detaches back to 1x1 Solo!
        mSolo.setWallLinked(true);
        h.assertTrue(m1.wallMaster().wallWidth() == 3, "Enabling wallLinked should merge into 3x1 wall");
        mSolo.setWallLinked(false);
        h.assertTrue(mSolo.isWallMaster() && mSolo.wallWidth() == 1 && m1.wallMaster().wallWidth() == 2,
                "Disabling wallLinked should cleanly detach back into 1x1 Solo + 2x1 wall");
        h.succeed();
    }

    private static void monitorRedstoneAlarmSignals(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Behind monitor (facing NORTH -> rear is SOUTH = (3,2,3)): Basic Pressurized Tank (capacity 64,000 mB).
        BlockPos monPos = new BlockPos(3, 2, 2);
        BlockPos tankPos = new BlockPos(3, 2, 3);
        h.setBlock(tankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(tankPos, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);
        var cap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankPos), Direction.UP);
        h.assertTrue(cap != null, "Tank fluid cap missing");
        int target80 = 51_200; // exact 80% of 64,000 mB
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cap.insert(FluidResource.of(Fluids.WATER), target80, tx) == target80, "Failed to fill tank to 80%");
            tx.commit();
        }
        var mon = placeMonitor(h, monPos, Direction.NORTH, owner, true);
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 50, 20,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(mon.alarmSignal() == 0, "At 80% (GOOD), alarmSignal must be 0");
        h.assertTrue(level.getSignal(h.absolutePos(monPos), Direction.NORTH) == 0, "Expected block signal 0 at 80%");

        // Switch to HIGH_ALERT with warn=50, crit=90 -> at 80% should emit WARN = 7!
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 90,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(mon.alarmSignal() == 7, "Expected WARN signal 7 at 80% (warn=50, crit=90), got " + mon.alarmSignal());
        h.assertTrue(level.getSignal(h.absolutePos(monPos), Direction.WEST) == 7, "Expected weak signal 7");
        h.assertTrue(level.getDirectSignal(h.absolutePos(monPos), Direction.NORTH) == 7, "Expected strong backing signal 7");

        // Switch to HIGH_ALERT with warn=50, crit=75 -> at 80% should emit CRIT = 15!
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(mon.alarmSignal() == 15, "Expected CRIT signal 15 at 80% (crit=75), got " + mon.alarmSignal());
        h.assertTrue(level.getDirectSignal(h.absolutePos(monPos), Direction.NORTH) == 15, "Expected strong backing signal 15");

        // Disabling redstoneAlarm returns signal to 0 immediately.
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(mon.alarmSignal() == 0 && level.getSignal(h.absolutePos(monPos), Direction.WEST) == 0,
                "Disabling redstoneAlarm must drop signal to 0");
        h.succeed();
    }

    private static void monitorItemStorageFilterAndSlots(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        BlockPos monPos = new BlockPos(3, 2, 2);
        BlockPos chestPos = new BlockPos(3, 2, 3);
        h.setBlock(chestPos, Blocks.CHEST.defaultBlockState());
        var chest = h.getBlockEntity(chestPos, ChestBlockEntity.class);
        chest.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
        chest.setItem(1, new ItemStack(Items.GOLD_INGOT, 16));
        chest.setItem(2, new ItemStack(Items.IRON_INGOT, 32));

        var mon = placeMonitor(h, monPos, Direction.NORTH, owner, true);
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);

        // AUTO reads external Item storage cleanly: 112 items, dominant iron_ingot, 3/27 SLOTS!
        h.assertTrue(mon.networkReady(), "Monitor must read Vanilla Chest via Capabilities.Item.BLOCK in AUTO mode");
        h.assertTrue(mon.primaryValue() == 112L, "Expected 112 items, got " + mon.primaryValue());
        h.assertTrue(mon.secondaryValue() == 27L * 64L, "Expected 1728 capacity, got " + mon.secondaryValue());
        h.assertTrue("minecraft:iron_ingot".equals(mon.detailLabel()), "Expected dominant iron_ingot, got " + mon.detailLabel());
        h.assertTrue("items".equals(mon.detailUnit()), "Expected unit 'items', got " + mon.detailUnit());
        h.assertTrue("3/27 SLOTS".equals(mon.detailSub()), "Expected '3/27 SLOTS', got " + mon.detailSub());

        // Slot #2 (index 1) specifically reads the 16 Gold Ingots!
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10,
                true, false, MatterMonitorBlockEntity.StorageFilter.ITEMS, 2, List.of());
        h.assertTrue(mon.networkReady() && mon.primaryValue() == 16L && "minecraft:gold_ingot".equals(mon.detailLabel()),
                "Slot #2 should read 16 gold_ingot, got " + mon.primaryValue() + " / " + mon.detailLabel());

        // FLUID filter ignores Item-only Chest cleanly.
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10,
                true, false, MatterMonitorBlockEntity.StorageFilter.FLUID, 0, List.of());
        h.assertTrue(!mon.networkReady(), "FLUID filter must not read an Item-only chest");
        h.succeed();
    }

    private static void monitorRemoteTargetAndSecurity(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var alice = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "Rev6Alice"));
        var bob = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "Rev6Bob"));
        // Use real mock survival players so owner assignment works normally (non-FakePlayer!).
        var playerA = h.makeMockPlayer(GameType.SURVIVAL);
        var playerB = h.makeMockPlayer(GameType.SURVIVAL);

        BlockPos chestPos = new BlockPos(7, 2, 7);
        h.setBlock(chestPos, Blocks.CHEST.defaultBlockState());
        var chest = h.getBlockEntity(chestPos, ChestBlockEntity.class);
        chest.setItem(0, new ItemStack(Items.DIAMOND, 42));

        BlockPos monPos = new BlockPos(2, 2, 2);
        var mon = placeMonitor(h, monPos, Direction.NORTH, playerA, true);
        playerA.setPos(Vec3.atCenterOf(h.absolutePos(chestPos)));

        // 1. Sneak + Right-Click Chest with Configuration Card -> stores monitor_target!
        ItemStack card = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        playerA.setShiftKeyDown(true);
        BlockPos absChest = h.absolutePos(chestPos);
        var copyRes = ConfigurationCardInteractions.interact(playerA, level, absChest, card,
                new BlockHitResult(Vec3.atCenterOf(absChest), Direction.UP, absChest, false));
        playerA.setShiftKeyDown(false);
        h.assertTrue(copyRes == InteractionResult.SUCCESS, "Expected Sneak+RC Chest to store monitor_target, got " + copyRes);
        var stored = card.get(ConfigurationCardData.TYPE.get());
        h.assertTrue(stored != null && "monitor_target".equals(stored.kind()), "Expected monitor_target card");

        // 2. Right-Click Monitor within 32 blocks -> binds remote Chest & reads live 42 Diamonds!
        playerA.setPos(Vec3.atCenterOf(h.absolutePos(monPos)));
        BlockPos absMon = h.absolutePos(monPos);
        var bindRes = ConfigurationCardInteractions.interact(playerA, level, absMon, card,
                new BlockHitResult(Vec3.atCenterOf(absMon), Direction.NORTH, absMon, false));
        h.assertTrue(bindRes == InteractionResult.SUCCESS, "Expected remote bind to succeed, got " + bindRes);
        h.assertTrue(mon.displayMode() == MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL
                        && mon.networkReady() && mon.primaryValue() == 42L
                        && "minecraft:diamond".equals(mon.detailLabel()),
                "Remote monitor should display 42 diamonds, got ready=" + mon.networkReady() + " p=" + mon.primaryValue() + " lbl=" + mon.detailLabel());

        // 3. Out-of-range (> 32 blocks) monitor_target card rejected on unowned monitor WITHOUT claiming ownership!
        BlockPos unownedPos = new BlockPos(4, 2, 2);
        h.setBlock(unownedPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var unowned = h.getBlockEntity(unownedPos, MatterMonitorBlockEntity.class);
        BlockPos absUnowned = h.absolutePos(unownedPos);
        ItemStack farCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        farCard.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(level.dimension(), absUnowned.offset(40, 0, 0), Direction.UP, "chest"));
        playerB.setPos(Vec3.atCenterOf(absUnowned));
        var farRes = ConfigurationCardInteractions.interact(playerB, level, absUnowned, farCard,
                new BlockHitResult(Vec3.atCenterOf(absUnowned), Direction.NORTH, absUnowned, false));
        h.assertTrue(farRes == InteractionResult.FAIL, "Out-of-range remote target must fail");
        h.assertTrue(unowned.owner() == null, "Rejected out-of-range bind must NOT claim unowned monitor!");

        // 4. Security check: Alice's PRIVATE Tank cannot be bound by Bob onto an unowned monitor!
        BlockPos tankPos = new BlockPos(5, 2, 5);
        h.setBlock(tankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var privTank = h.getBlockEntity(tankPos, ChemicalTankBlockEntity.class);
        privTank.placedBy(playerA, ItemStack.EMPTY);
        privTank.setSecurityMode(playerA, SecurityMode.PRIVATE);
        ItemStack stealCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        stealCard.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(level.dimension(), h.absolutePos(tankPos), Direction.UP, "pressurized_tank"));
        var stealRes = ConfigurationCardInteractions.interact(playerB, level, absUnowned, stealCard,
                new BlockHitResult(Vec3.atCenterOf(absUnowned), Direction.NORTH, absUnowned, false));
        h.assertTrue(stealRes == InteractionResult.FAIL && unowned.owner() == null,
                "Bob must NOT bind Alice's PRIVATE tank or claim unowned monitor!");

        // 5. Copy/Paste full Rev-6 matter_monitor card preserves wallLinked, showBar, redstoneAlarm, storageFilter, storageSlot, watchlist, and remotePos!
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, iron,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 45, 15,
                false, true, MatterMonitorBlockEntity.StorageFilter.ITEMS, 1, List.of(iron));
        ItemStack monCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        playerA.setShiftKeyDown(true);
        h.assertTrue(ConfigurationCardInteractions.interact(playerA, level, absMon, monCard,
                new BlockHitResult(Vec3.atCenterOf(absMon), Direction.NORTH, absMon, false)) == InteractionResult.SUCCESS,
                "Failed to copy monitor setup");
        playerA.setShiftKeyDown(false);
        BlockPos mon2Pos = new BlockPos(2, 2, 4);
        var mon2 = placeMonitor(h, mon2Pos, Direction.NORTH, playerA, false);
        BlockPos absMon2 = h.absolutePos(mon2Pos);
        playerA.setPos(Vec3.atCenterOf(absMon2));
        h.assertTrue(ConfigurationCardInteractions.interact(playerA, level, absMon2, monCard,
                new BlockHitResult(Vec3.atCenterOf(absMon2), Direction.NORTH, absMon2, false)) == InteractionResult.SUCCESS,
                "Failed to paste full Rev 6 monitor setup");
        h.assertTrue(!mon2.wallLinked() && !mon2.showBar() && mon2.redstoneAlarm()
                        && mon2.storageFilter() == MatterMonitorBlockEntity.StorageFilter.ITEMS
                        && mon2.storageSlot() == 1 && mon2.watchlist().equals(List.of(iron))
                        && absChest.equals(mon2.remoteTargetPos()),
                "Pasted Rev 6 monitor fields did not match source!");
        h.succeed();
    }

    private static void monitorWallWatchlistStalledSparklinePrivacy(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Build a 2x2 Monitor Wall facing NORTH at x=2..3, y=2..3, z=2.
        var m00 = placeMonitor(h, new BlockPos(2, 2, 2), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(3, 2, 2), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(2, 3, 2), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(3, 3, 2), Direction.NORTH, owner, false);
        var master = m00.wallMaster();
        h.assertTrue(master.wallWidth() == 2 && master.wallHeight() == 2, "Expected 2x2 monitor wall");

        // Connect a PUBLIC Matter Drive behind (2,2,3) with Iron & Copper stock, plus a PUBLIC stalled Decomposer at (3,2,3)
        // AND a PRIVATE stalled Synthesizer at (3,2,4) connected by cable.
        BlockPos drivePos = new BlockPos(2, 2, 3);
        h.setBlock(drivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var drive = h.getBlockEntity(drivePos, MachineBlockEntity.class);
        drive.placedBy(owner, ItemStack.EMPTY);
        ItemStack cell = new ItemStack(ModContent.MATTER_CELL_4M.get());
        drive.setItem(MachineCellAccess.slotForBay(MachineKind.DRIVE, 0), cell);
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var copper = SubstanceKey.of("rematter:copper", Phase.SOLID);
        var inv = drive.matterNetwork(true).inventory();
        h.assertTrue(inv != null, "Drive inventory missing");
        h.assertTrue(inv.apply(Map.of(), Map.of(iron, 2500L, copper, 900L)), "Failed to seed Drive matter");

        BlockPos pubWorkerPos = new BlockPos(3, 2, 3);
        h.setBlock(pubWorkerPos, ModContent.MACHINES.get(MachineKind.DECOMPOSER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var pubWorker = h.getBlockEntity(pubWorkerPos, MachineBlockEntity.class);
        pubWorker.placedBy(owner, ItemStack.EMPTY);
        pubWorker.setCustomName("Ore Crusher");
        pubWorker.work().status = "missing_energy";

        BlockPos privWorkerPos = new BlockPos(3, 2, 4);
        h.setBlock(privWorkerPos, ModContent.MACHINES.get(MachineKind.SYNTHESIZER).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var privWorker = h.getBlockEntity(privWorkerPos, MachineBlockEntity.class);
        privWorker.placedBy(owner, ItemStack.EMPTY);
        privWorker.setCustomName("Secret Lab");
        privWorker.setSecurityMode(owner, SecurityMode.PRIVATE);
        privWorker.work().status = "missing_energy";

        // 1. SUBSTANCE mode with target=null on 2x2 wall -> Auto Top-N shows Iron then Copper!
        master.setCustomName("Main Control");
        master.refreshTelemetryNow();
        h.assertTrue(master.wallRows().size() == 2, "Expected 2 Auto Top-N rows, got " + master.wallRows().size());
        h.assertTrue(master.wallRows().get(0).label().contains("IRON"), "Expected IRON as top row, got " + master.wallRows().get(0).label());

        // 2. Pinned Watchlist ordering overrides Auto Top-N.
        master.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(copper, iron));
        h.assertTrue(master.wallRows().size() == 2 && master.wallRows().get(0).label().contains("COPPER"),
                "Watchlist should show COPPER first, got " + master.wallRows());

        // 3. NETWORK_STATUS on 2x2 PUBLIC wall shows PUBLIC stalled worker ("Ore Crusher" -> "NO ENERGY") and NEVER leaks PRIVATE "Secret Lab"!
        master.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_STATUS, null);
        h.assertTrue(master.wallRows().size() == 1, "Expected 1 PUBLIC stalled row (not PRIVATE), got " + master.wallRows());
        h.assertTrue("Ore Crusher".equals(master.wallRows().get(0).label())
                        && "NO ENERGY".equals(master.wallRows().get(0).detail()),
                "Expected 'Ore Crusher' / 'NO ENERGY', got " + master.wallRows().get(0));

        // 4. Sparkline history is gameTime-based (OPT-02): repeated refreshes in the same tick record 1 point; 60+ ticks later records >= 2!
        for (int i = 0; i < 6; i++) master.refreshTelemetryNow();
        h.assertTrue(master.history().length == 1, "Same-tick repeated refreshes must not spam sparkline, got " + master.history().length);
        CompoundTag pubTag = master.getUpdateTag(level.registryAccess());
        h.assertTrue("Main Control".equals(pubTag.getStringOr("cn", "")), "PUBLIC update tag missing customName");
        h.assertTrue(pubTag.contains("rows") && pubTag.contains("hist"), "PUBLIC update tag missing wallRows or history");

        h.runAfterDelay(65, () -> {
            master.refreshTelemetryNow();
            h.assertTrue(master.history().length >= 2, "Expected >= 2 sparkline history points after 65 ticks, got " + master.history().length);

            // 5. Switching monitor to PRIVATE strips customName, rows, hist, and telemetry completely from getUpdateTag!
            master.setSecurityMode(owner, SecurityMode.PRIVATE);
            CompoundTag privTag = master.getUpdateTag(level.registryAccess());
            h.assertTrue(privTag.getBooleanOr("locked", false), "PRIVATE monitor update tag must be locked=true");
            h.assertTrue(!privTag.contains("cn") && !privTag.contains("rows") && !privTag.contains("hist") && !privTag.contains("p"),
                    "PRIVATE monitor leaked customName, wallRows, history, or telemetry in update tag: " + privTag);
            h.succeed();
        });
    }

    /**
     * Regressions for P1-01 (Energy Cube must never write back FLOW over a replacement block after commit callback)
     * and P2-02 (Multi-slot Reinforced Energy Cube fills remaining Charge Slots via water-filling before external push).
     */
    private static void energyCubeCommitReplacementAndMultiSlot(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Part A (P2-02): Reinforced Cube with 400 FE, Slot 0 = empty Resonant Cell, Slot 1 = Basic Cell with 1 FE room,
        // external hungry Resonant Cube on OUTPUT face -> Slot 0 gets 399 FE, Slot 1 gets 1 FE, external cube gets 0 FE!
        BlockPos multiPos = new BlockPos(2, 2, 2);
        var multi = placeCube(h, multiPos, EnergyCubeTier.REINFORCED, owner);
        var extSink = placeCube(h, new BlockPos(2, 2, 1), EnergyCubeTier.RESONANT, owner);
        extSink.applyCopiedSides(owner, 0); // all INPUT
        int allOutput = 0;
        for (int s = 0; s < 6; s++) allOutput |= (EnergyCubeSideMode.OUTPUT.ordinal() << (s * 2));
        multi.applyCopiedSides(owner, 0); // INPUT to seed 400 FE
        var multiCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(multiPos), Direction.UP);
        h.assertTrue(multiCap != null, "Reinforced cube cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(multiCap.insert(400, tx) == 400, "Failed to seed 400 FE into Reinforced cube");
            tx.commit();
        }
        multi.applyCopiedSides(owner, allOutput);

        ItemStack emptyCell = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.RESONANT).get());
        ItemStack almostFullCell = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get());
        var almostFullCap = ItemAccess.forStack(almostFullCell).getCapability(Capabilities.Energy.ITEM);
        h.assertTrue(almostFullCap != null, "Basic portable cell cap missing");
        int targetFill = (int) almostFullCap.getCapacityAsLong() - 1;
        while (almostFullCap.getAmountAsLong() < targetFill) {
            int want = targetFill - (int) almostFullCap.getAmountAsLong();
            try (var tx = Transaction.openRoot()) {
                int added = almostFullCap.insert(want, tx);
                tx.commit();
                if (added <= 0) break;
            }
        }
        h.assertTrue(almostFullCap.getCapacityAsLong() - almostFullCap.getAmountAsLong() == 1L,
                "Expected exactly 1 FE room in Slot 1 cell");
        multi.setItem(0, emptyCell);
        multi.setItem(1, almostFullCell);

        // Part A2 (P2-02 Pass 2): Reinforced Cube with 400 FE and TWO packet-aligned (400-FE-only) COMPASS batteries
        // plus an external hungry cube -> water-filling offers 200 each (rejected), residual pass offers 400 to Slot 0!
        BlockPos packetPos = new BlockPos(2, 4, 2);
        var packetCube = placeCube(h, packetPos, EnergyCubeTier.REINFORCED, owner);
        var packetExtSink = placeCube(h, new BlockPos(2, 4, 1), EnergyCubeTier.RESONANT, owner);
        packetExtSink.applyCopiedSides(owner, 0);
        packetCube.applyCopiedSides(owner, 0);
        var packetCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(packetPos), Direction.UP);
        h.assertTrue(packetCap != null, "Packet cube cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(packetCap.insert(400, tx) == 400, "Failed to seed 400 FE into packetCube");
            tx.commit();
        }
        packetCube.applyCopiedSides(owner, allOutput);
        packetCube.setItem(0, new ItemStack(Items.COMPASS));
        packetCube.setItem(1, new ItemStack(Items.COMPASS));

        // Part A3 (P2-03 Pass 3): Reinforced Cube (400 FE) with TWO CLOCK batteries + external cube.
        // On Slot A's Pass-1 commit (200 FE), the synchronous commit hook empties the OTHER charge slot ->
        // Pass 2 must redistribute the remaining 200 FE to the surviving battery (400 internal, 0 external)!
        BlockPos cbCubePos = new BlockPos(4, 4, 2);
        var cbCube = placeCube(h, cbCubePos, EnergyCubeTier.REINFORCED, owner);
        var cbExtSink = placeCube(h, new BlockPos(4, 4, 1), EnergyCubeTier.RESONANT, owner);
        cbExtSink.applyCopiedSides(owner, 0);
        cbCube.applyCopiedSides(owner, 0);
        var cbCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(cbCubePos), Direction.UP);
        h.assertTrue(cbCap != null, "Callback cube cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cbCap.insert(400, tx) == 400, "Failed to seed 400 FE into cbCube");
            tx.commit();
        }
        cbCube.applyCopiedSides(owner, allOutput);
        cbCube.setItem(0, new ItemStack(Items.CLOCK));
        cbCube.setItem(1, new ItemStack(Items.CLOCK));
        boolean[] emptiedOther = {false};
        CLOCK_COMMIT_HOOK = () -> {
            if (!emptiedOther[0]) {
                emptiedOther[0] = true;
                // Clear whichever slot still has 0 FE (the second slot about to be visited in Pass 1).
                if (itemEnergy(cbCube.getItem(0)) > 0L) {
                    cbCube.setItem(1, ItemStack.EMPTY);
                } else {
                    cbCube.setItem(0, ItemStack.EMPTY);
                }
            }
        };

        // Part A4 (P2-02 Pass 4): Reinforced Cube (20,000 FE) where first-visited RECOVERY_COMPASS (4,000 FE) commits
        // and swaps the OTHER slot from Basic Portable Energy Cell (16,000 FE/t) to Wireless Matter Terminal (4,000 FE/t).
        // Pass 2 must NOT reuse the stale 16,000 FE simulated capacity to double-charge the Wireless Terminal to 8,000 FE in 1 tick!
        BlockPos swapCubePos = new BlockPos(6, 4, 2);
        var swapCube = placeCube(h, swapCubePos, EnergyCubeTier.REINFORCED, owner);
        swapCube.applyCopiedSides(owner, 0);
        var swapCap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(swapCubePos), Direction.UP);
        h.assertTrue(swapCap != null, "Swap cube cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(swapCap.insert(20_000, tx) == 20_000, "Failed to seed 20,000 FE into swapCube");
            tx.commit();
        }
        swapCube.applyCopiedSides(owner, allOutput);
        int firstVisitedSlot = (int) Math.floorMod(level.getGameTime() + 1L, 2L);
        int swappedSlot = 1 - firstVisitedSlot;
        swapCube.setItem(firstVisitedSlot, new ItemStack(Items.RECOVERY_COMPASS));
        swapCube.setItem(swappedSlot, new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(PortableEnergyCellTier.BASIC).get()));
        boolean[] swappedToTerminal = {false};
        SWAP_COMMIT_HOOK = () -> {
            if (!swappedToTerminal[0]) {
                swappedToTerminal[0] = true;
                swapCube.setItem(swappedSlot, new ItemStack(ModContent.WIRELESS_MATTER_TERMINAL.get()));
            }
        };

        // Part A5 (P2-02 Pass 5): Reinforced Cube with 1,200 FE and TWO 400-FE-aligned COMPASS batteries + external cube.
        // Pass 1 offers 600 each -> 400 + 400 accepted (positive partial accept!) -> Pass 2 redistributes leftover 400 FE internally (0 external)!
        BlockPos p1200Pos = new BlockPos(8, 4, 2);
        var p1200Cube = placeCube(h, p1200Pos, EnergyCubeTier.REINFORCED, owner);
        var p1200ExtSink = placeCube(h, new BlockPos(8, 4, 1), EnergyCubeTier.RESONANT, owner);
        p1200ExtSink.applyCopiedSides(owner, 0);
        p1200Cube.applyCopiedSides(owner, 0);
        var p1200Cap = level.getCapability(Capabilities.Energy.BLOCK, h.absolutePos(p1200Pos), Direction.UP);
        h.assertTrue(p1200Cap != null, "1200-FE packet cube cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(p1200Cap.insert(1_200, tx) == 1_200, "Failed to seed 1,200 FE into p1200Cube");
            tx.commit();
        }
        p1200Cube.applyCopiedSides(owner, allOutput);
        p1200Cube.setItem(0, new ItemStack(Items.COMPASS));
        p1200Cube.setItem(1, new ItemStack(Items.COMPASS));

        // Part B (P1-01): Genuine synchronous onRootCommit callback on the EXACT tick a FLOW transition is due!
        // Seed flowCube with 21 * 8192 FE draining into a LAPIS_BLOCK sink; on the 21st commit (2nd 10-tick window -> Flow.OUT)
        // the sink's onRootCommit synchronously replaces absFlowPos with DIAMOND_BLOCK right before FLOW writeback!
        BlockPos flowPos = new BlockPos(6, 2, 2);
        BlockPos absFlowPos = h.absolutePos(flowPos);
        BlockPos sinkPos = new BlockPos(6, 2, 1);
        BlockPos absSinkPos = h.absolutePos(sinkPos);
        var flowCube = placeCube(h, flowPos, EnergyCubeTier.BASIC, owner);
        flowCube.applyCopiedSides(owner, allOutput);
        h.setBlock(sinkPos, Blocks.LAPIS_BLOCK.defaultBlockState());
        TagValueOutput flowOut = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        flowCube.saveWithoutMetadata(flowOut);
        CompoundTag seedTag = flowOut.buildResult();
        seedTag.putLong("energy", 21L * 8192L);
        flowCube.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), seedTag));
        h.assertTrue(flowCube.energy() == 21L * 8192L, "Expected 172032 FE seeded into flowCube, got " + flowCube.energy());

        int[] commitCount = {0};
        boolean[] replaced = {false};
        SINK_COMMIT_HOOKS.put(absSinkPos, () -> {
            commitCount[0]++;
            // Window 0 at tick 1, window 1 at tick 11, window 2 (FLOW -> OUT) at tick 21!
            if (commitCount[0] == 21 && !replaced[0]) {
                replaced[0] = true;
                level.setBlock(absFlowPos, Blocks.DIAMOND_BLOCK.defaultBlockState(), 3);
            }
        });

        h.runAfterDelay(1, () -> {
            SWAP_COMMIT_HOOK = null;
            h.assertTrue(swappedToTerminal[0], "P2-02 Pass 4: RECOVERY_COMPASS onRootCommit must have swapped sibling slot to Wireless Terminal");
            long termFe = itemEnergy(swapCube.getItem(swappedSlot));
            h.assertTrue(swapCube.getItem(swappedSlot).is(ModContent.WIRELESS_MATTER_TERMINAL.get()) && termFe == 4_000L,
                    "P2-02 Pass 4: Swapped Wireless Terminal must receive strictly 4,000 FE in 1 tick (not 8,000 FE via stale capacity!), got " + termFe);
        });

        h.runAfterDelay(2, () -> {
            long s0 = itemEnergy(multi.getItem(0));
            long s1 = itemEnergy(multi.getItem(1));
            h.assertTrue(s0 == 399L, "P2-02: Slot 0 expected 399 FE, got " + s0 + " (ext=" + extSink.energy() + ")");
            h.assertTrue(s1 == almostFullCap.getCapacityAsLong(), "P2-02: Slot 1 expected full, got " + s1);
            h.assertTrue(extSink.energy() == 0L, "P2-02: External cube stole FE while Slot 0 had room! ext=" + extSink.energy());

            long p0 = itemEnergy(packetCube.getItem(0));
            long p1 = itemEnergy(packetCube.getItem(1));
            h.assertTrue(p0 + p1 == 400L, "P2-02 Pass 2: Packet-aligned slots expected 400 FE total, got " + p0 + "+" + p1);
            h.assertTrue(packetExtSink.energy() == 0L,
                    "P2-02 Pass 2: External cube stole FE from 400-FE packet-aligned slots! ext=" + packetExtSink.energy());

            CLOCK_COMMIT_HOOK = null;
            long cbTotal = itemEnergy(cbCube.getItem(0)) + itemEnergy(cbCube.getItem(1));
            h.assertTrue(emptiedOther[0], "P2-03 Pass 3: CLOCK onRootCommit hook must have fired and emptied the sibling slot");
            h.assertTrue(cbTotal == 400L, "P2-03 Pass 3: Surviving charge slot must receive full 400 FE via Pass 2, got " + cbTotal);
            h.assertTrue(cbExtSink.energy() == 0L,
                    "P2-03 Pass 3: External cube stole FE after Pass-1 commit emptied sibling slot! ext=" + cbExtSink.energy());

            long q0 = itemEnergy(p1200Cube.getItem(0));
            long q1 = itemEnergy(p1200Cube.getItem(1));
            h.assertTrue(q0 + q1 == 1_200L, "P2-02 Pass 5: 1,200 FE across two 400-FE-aligned slots must deliver 1,200 FE total, got " + q0 + "+" + q1);
            h.assertTrue(p1200ExtSink.energy() == 0L,
                    "P2-02 Pass 5: External cube stole leftover 400 FE after 2x400 partial packet accepts! ext=" + p1200ExtSink.energy());
        });

        h.runAfterDelay(26, () -> {
            SINK_COMMIT_HOOKS.remove(absSinkPos);
            h.assertTrue(replaced[0], "P1-01: Synchronous onRootCommit callback MUST have fired on FLOW transition tick 21! commits=" + commitCount[0]);
            h.assertTrue(level.getBlockState(absFlowPos).is(Blocks.DIAMOND_BLOCK),
                    "P1-01: Removed Energy Cube overwrote replacement Diamond Block with FLOW state: " + level.getBlockState(absFlowPos));
            h.succeed();
        });
    }

    /**
     * Regressions for P1-04 (PRIVATE/TRUSTED monitors stay silent on physical Redstone),
     * P2-01 (wall security switch & 1x1 rotation update old & new backing receivers cleanly),
     * and P1-02 (deferred alarm notification never loads an unloaded neighbor chunk).
     */
    private static void monitorAlarmPrivacyRotationSecurityAndBoundary(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        owner.setPos(Vec3.atCenterOf(h.absolutePos(new BlockPos(4, 2, 4))));

        // 2x1 PUBLIC wall at (3,2,3) and (4,2,3) facing NORTH; tank at 80% behind (3,2,4); Redstone Lamp beside slave at (5,2,3).
        BlockPos tankPos = new BlockPos(3, 2, 4);
        h.setBlock(tankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var tank = h.getBlockEntity(tankPos, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);
        var cap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankPos), Direction.UP);
        h.assertTrue(cap != null, "Tank cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Tank 80% fill failed");
            tx.commit();
        }
        var mLeft = placeMonitor(h, new BlockPos(3, 2, 3), Direction.NORTH, owner, false);
        var mRight = placeMonitor(h, new BlockPos(4, 2, 3), Direction.NORTH, owner, false);
        var master = mLeft.wallMaster();
        h.assertTrue(master.wallWidth() == 2, "Expected 2x1 wall");

        BlockPos lampPos = new BlockPos(5, 2, 3);
        h.setBlock(lampPos, Blocks.REDSTONE_LAMP.defaultBlockState());

        // Turn HIGH_ALERT crit=75% + redstoneAlarm=true -> PUBLIC emits 15 on BOTH master and slave!
        master.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(master.alarmSignal() == 15, "Expected PUBLIC CRIT signal 15");
        h.assertTrue(level.getSignal(h.absolutePos(new BlockPos(4, 2, 3)), Direction.WEST) == 15, "Slave must emit 15 when PUBLIC");

        // P1-04 + P2-01: Switching to PRIVATE drops physical alarmSignal and slave world signal to 0 immediately!
        h.assertTrue(master.setSecurityMode(owner, SecurityMode.PRIVATE), "Failed to switch wall to PRIVATE");
        h.assertTrue(master.alarmSignal() == 0, "P1-04: PRIVATE monitor must emit 0 alarmSignal, got " + master.alarmSignal());
        h.assertTrue(level.getSignal(h.absolutePos(new BlockPos(3, 2, 3)), Direction.WEST) == 0, "PRIVATE master must emit 0");
        h.assertTrue(level.getSignal(h.absolutePos(new BlockPos(4, 2, 3)), Direction.WEST) == 0, "PRIVATE slave must emit 0");

        // Switching to TRUSTED also keeps physical alarmSignal at 0!
        h.assertTrue(master.setSecurityMode(owner, SecurityMode.TRUSTED), "Failed to switch wall to TRUSTED");
        h.assertTrue(master.alarmSignal() == 0, "P1-04: TRUSTED monitor must emit 0 alarmSignal, got " + master.alarmSignal());

        // Switching back to PUBLIC restores signal 15 on BOTH master AND slave!
        h.assertTrue(master.setSecurityMode(owner, SecurityMode.PUBLIC), "Failed to switch wall back to PUBLIC");
        h.assertTrue(master.alarmSignal() == 15, "PUBLIC restore must re-arm alarmSignal 15, got " + master.alarmSignal());
        h.assertTrue(level.getSignal(h.absolutePos(new BlockPos(4, 2, 3)), Direction.WEST) == 15,
                "P2-01: Slave signal must restore to 15 after PUBLIC switch");

        // P2-01 Rotation: 1x1 solo monitor at (7,2,3) facing NORTH with remote target = tankPos, stone behind SOUTH (7,2,4) & WEST (6,2,3).
        // Redstone lamp behind SOUTH stone at (7,2,5) and behind WEST stone at (5,2,3) -> wait, use (8,2,3) facing NORTH:
        // SOUTH stone = (8,2,4) -> lamp behind it at (8,2,5). After clockwise rotation (facing EAST), backing is WEST = (7,2,3) -> lamp at (6,2,3)!
        BlockPos rotPos = new BlockPos(8, 2, 3);
        h.setBlock(new BlockPos(8, 2, 4), Blocks.STONE.defaultBlockState());
        h.setBlock(new BlockPos(8, 2, 5), Blocks.REDSTONE_LAMP.defaultBlockState());
        h.setBlock(new BlockPos(7, 2, 3), Blocks.STONE.defaultBlockState());
        h.setBlock(new BlockPos(6, 2, 3), Blocks.REDSTONE_LAMP.defaultBlockState());
        var rotMon = placeMonitor(h, rotPos, Direction.NORTH, owner, true);
        h.assertTrue(rotMon.bindRemoteTarget(level, owner, h.absolutePos(tankPos), Direction.UP, "tank", true),
                "Failed to bind remote tank on rotating monitor");
        rotMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(rotMon.alarmSignal() == 15, "Rotating monitor expected alarm 15");
        h.assertTrue(level.getBlockState(h.absolutePos(new BlockPos(8, 2, 5))).getValue(RedstoneLampBlock.LIT),
                "South backing lamp should be LIT before rotation");
        h.assertTrue(!level.getBlockState(h.absolutePos(new BlockPos(6, 2, 3))).getValue(RedstoneLampBlock.LIT),
                "West backing lamp should be OFF before rotation");

        // Rotate clockwise NORTH -> EAST (backing moves from SOUTH to WEST while alarmSignal stays 15!).
        BlockPos absRot = h.absolutePos(rotPos);
        level.setBlock(absRot, level.getBlockState(absRot).setValue(MatterMonitorBlock.FACING, Direction.EAST), 3);
        rotMon.afterRotation(level, Direction.NORTH);
        h.assertTrue(rotMon.alarmSignal() == 15, "Alarm signal should stay 15 with remote target after rotation");
        h.assertTrue(level.getBlockState(h.absolutePos(new BlockPos(6, 2, 3))).getValue(RedstoneLampBlock.LIT),
                "P2-01: New WEST backing lamp must turn LIT immediately after 1x1 rotation with unchanged alarm value!");

        // P1-02 Pass 3: REAL active alarm edge (0 -> 15) across half-loaded chunk boundaries + fully loaded 17x17 dust grid!
        // Scenario 1: East-facing Piston at x=12 beside ACTIVE alarm monitor at x=11 with stones at x=13..15 bordering unloaded x=16!
        int farCx = 6250, farCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(farCx, farCz) == null
                        && level.getChunkSource().getChunkNow(farCx + 1, farCz) == null,
                "Expected isolated far chunks (piston) to start unloaded");
        var pistonChunk = level.getChunk(farCx, farCz);
        h.assertTrue(pistonChunk != null && level.getChunkSource().getChunkNow(farCx + 1, farCz) == null,
                "Expected ONLY chunk (farCx, farCz) loaded and (farCx+1, farCz) strictly unloaded");
        int baseX = farCx * 16;
        int baseZ = farCz * 16 + 8;
        var pSec64 = pistonChunk.getSection(pistonChunk.getSectionIndex(64));
        // Place East-facing Piston at x=12 and stone chain x=13..15 directly in section so setup never touches x=16.
        pSec64.setBlockState(12, 64 & 15, 8, Blocks.PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING, Direction.EAST), false);
        for (int lx = 13; lx <= 15; lx++) {
            pSec64.setBlockState(lx, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        // Place 80%-full Tank behind monitor at (11, 64, 9) and PUBLIC Monitor at (11, 64, 8) facing NORTH.
        BlockPos pTankPos = new BlockPos(baseX + 11, 64, baseZ + 1);
        BlockPos pMonPos = new BlockPos(baseX + 11, 64, baseZ);
        level.setBlock(pTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var pTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(pTankPos);
        h.assertTrue(pTankBe != null, "Piston boundary tank missing");
        pTankBe.placedBy(owner, ItemStack.EMPTY);
        var pTankCap = level.getCapability(Capabilities.Fluid.BLOCK, pTankPos, Direction.UP);
        h.assertTrue(pTankCap != null, "Piston boundary tank cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(pTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Boundary tank fill failed");
            tx.commit();
        }
        level.setBlock(pMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var pMon = (MatterMonitorBlockEntity) level.getBlockEntity(pMonPos);
        h.assertTrue(pMon != null, "Piston boundary monitor missing");
        pMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(farCx + 1, farCz) == null,
                "Piston test setup must not have loaded (farCx+1, farCz)");
        // Fire REAL active alarm transition (0 -> 15)!
        pMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(pMon.alarmSignal() == 15, "Piston boundary monitor must arm active CRIT alarm 15, got " + pMon.alarmSignal());
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(baseX + 12, 64, baseZ)),
                "P1-02 Pass 3: East piston at x=12 bordering unloaded x=16 MUST be rejected as unsafe!");
        h.assertTrue(level.getChunkSource().getChunkNow(farCx + 1, farCz) == null,
                "P1-02 Pass 3: Active alarm edge into East piston at x=12 synchronously loaded unloaded chunk x=16!");
        h.assertTrue(MatterMonitorBlock.deferredAlarmQueueSize(level) > 0,
                "P1-02 Pass 3: Piston target must be durably queued in MatterMonitorAlarmSavedData");

        // Scenario 2: PoweredRail chain x=2..15 in chunk (6300, 6250) with loaded west (6299, 6250) & unloaded east (6301, 6250)!
        int railCx = 6300, railCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(railCx, railCz) == null
                        && level.getChunkSource().getChunkNow(railCx + 1, railCz) == null,
                "Expected isolated far chunks (rail) to start unloaded");
        level.getChunk(railCx - 1, railCz);
        var railChunk = level.getChunk(railCx, railCz);
        h.assertTrue(railChunk != null && level.getChunkSource().getChunkNow(railCx + 1, railCz) == null,
                "Expected (railCx+1, railCz) strictly unloaded");
        int railBaseX = railCx * 16;
        int railBaseZ = railCz * 16 + 8;
        var rSec63 = railChunk.getSection(railChunk.getSectionIndex(63));
        var rSec64 = railChunk.getSection(railChunk.getSectionIndex(64));
        for (int lx = 1; lx <= 15; lx++) {
            rSec63.setBlockState(lx, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        for (int lx = 2; lx <= 15; lx++) {
            rSec64.setBlockState(lx, 64 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                    .setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        }
        BlockPos rTankPos = new BlockPos(railBaseX + 1, 64, railBaseZ + 1);
        BlockPos rMonPos = new BlockPos(railBaseX + 1, 64, railBaseZ);
        level.setBlock(rTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var rTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(rTankPos);
        h.assertTrue(rTankBe != null, "Rail boundary tank missing");
        rTankBe.placedBy(owner, ItemStack.EMPTY);
        var rTankCap = level.getCapability(Capabilities.Fluid.BLOCK, rTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(rTankCap != null && rTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Rail tank fill failed");
            tx.commit();
        }
        level.setBlock(rMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var rMon = (MatterMonitorBlockEntity) level.getBlockEntity(rMonPos);
        h.assertTrue(rMon != null, "Rail boundary monitor missing");
        rMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(railCx + 1, railCz) == null,
                "Rail test setup must not have loaded (railCx+1, railCz)");
        // Fire REAL active alarm transition (0 -> 15) into PoweredRail x=2..15!
        rMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(rMon.alarmSignal() == 15, "Rail boundary monitor must arm active CRIT alarm 15");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(railBaseX + 2, 64, railBaseZ)),
                "P1-02 Pass 3: PoweredRail chain x=2..15 bordering unloaded x=16 MUST be rejected as unsafe!");
        h.assertTrue(level.getChunkSource().getChunkNow(railCx + 1, railCz) == null,
                "P1-02 Pass 3: Active alarm edge into PoweredRail x=2..15 synchronously loaded unloaded chunk x=16!");

        // Scenario 3 (P2-01 Pass 3): Fully loaded 17x17 Redstone Dust field (289 > 256 nodes!) must NOT deadlock!
        int fieldCx = 6403, fieldCz = 6253;
        for (int dcx = -3; dcx <= 4; dcx++) {
            for (int dcz = -3; dcz <= 4; dcz++) {
                level.getChunk(fieldCx + dcx, fieldCz + dcz);
            }
        }
        int fBaseX = fieldCx * 16;
        int fBaseZ = fieldCz * 16;
        BlockPos fLampPos = new BlockPos(fBaseX + 7, 63, fBaseZ + 7);
        for (int dx = 0; dx < 17; dx++) {
            for (int dz = 0; dz < 17; dz++) {
                BlockPos floorPos = new BlockPos(fBaseX + dx, 63, fBaseZ + dz);
                level.setBlock(floorPos, floorPos.equals(fLampPos)
                        ? Blocks.REDSTONE_LAMP.defaultBlockState() : Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(new BlockPos(fBaseX + dx, 64, fBaseZ + dz), Blocks.REDSTONE_WIRE.defaultBlockState(), 3);
            }
        }
        BlockPos fTankPos = new BlockPos(fBaseX - 1, 64, fBaseZ + 1);
        BlockPos fMonPos = new BlockPos(fBaseX - 1, 64, fBaseZ);
        level.setBlock(fTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var fTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(fTankPos);
        h.assertTrue(fTankBe != null, "17x17 dust tank missing");
        fTankBe.placedBy(owner, ItemStack.EMPTY);
        var fTankCap = level.getCapability(Capabilities.Fluid.BLOCK, fTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(fTankCap != null && fTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "17x17 tank fill failed");
            tx.commit();
        }
        level.setBlock(fMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var fMon = (MatterMonitorBlockEntity) level.getBlockEntity(fMonPos);
        h.assertTrue(fMon != null, "17x17 dust monitor missing");
        fMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(fBaseX, 64, fBaseZ)),
                "P2-01 Pass 3: Fully loaded 17x17 (>256 nodes) dust field must pass O(1) propagation check immediately!");
        fMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(fMon.alarmSignal() == 15
                        && level.getBlockState(fLampPos).getValue(RedstoneLampBlock.LIT),
                "P2-01 Pass 3: Active alarm edge must light Redstone Lamp across loaded 17x17 (>256-node) dust field without deadlock!");

        // Scenario 4 (P1 Pass 4): Top TrapDoor at x=12 opens under Redstone Wire at (12, 65) next to PoweredRail x=13..15 ->
        // breaking dust via TrapDoor updateShape must NEVER load strictly unloaded chunk x=16!
        int trapCx = 6450, trapCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(trapCx, trapCz) == null
                        && level.getChunkSource().getChunkNow(trapCx + 1, trapCz) == null,
                "Expected isolated far chunks (trapdoor) to start unloaded");
        var trapChunk = level.getChunk(trapCx, trapCz);
        h.assertTrue(trapChunk != null && level.getChunkSource().getChunkNow(trapCx + 1, trapCz) == null,
                "Expected (trapCx+1, trapCz) strictly unloaded");
        int tBaseX = trapCx * 16;
        int tBaseZ = trapCz * 16 + 8;
        var tSec64 = trapChunk.getSection(trapChunk.getSectionIndex(64));
        var tSec65 = trapChunk.getSection(trapChunk.getSectionIndex(65));
        tSec64.setBlockState(12, 64 & 15, 8, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.OPEN, false), false);
        tSec65.setBlockState(12, 65 & 15, 8, Blocks.REDSTONE_WIRE.defaultBlockState(), false);
        for (int lx = 13; lx <= 15; lx++) {
            tSec64.setBlockState(lx, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
            tSec65.setBlockState(lx, 65 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                    .setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        }
        BlockPos tTankPos = new BlockPos(tBaseX + 11, 64, tBaseZ + 1);
        BlockPos tMonPos = new BlockPos(tBaseX + 11, 64, tBaseZ);
        level.setBlock(tTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var tTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(tTankPos);
        h.assertTrue(tTankBe != null, "Trapdoor boundary tank missing");
        tTankBe.placedBy(owner, ItemStack.EMPTY);
        var tTankCap = level.getCapability(Capabilities.Fluid.BLOCK, tTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(tTankCap != null && tTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Trapdoor tank fill failed");
            tx.commit();
        }
        level.setBlock(tMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var tMon = (MatterMonitorBlockEntity) level.getBlockEntity(tMonPos);
        h.assertTrue(tMon != null, "Trapdoor boundary monitor missing");
        tMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(trapCx + 1, trapCz) == null,
                "Trapdoor setup must not have loaded (trapCx+1, trapCz)");
        tMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(tMon.alarmSignal() == 15, "Trapdoor monitor must arm active CRIT alarm 15");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(tBaseX + 12, 64, tBaseZ)),
                "P1 Pass 4: Top TrapDoor under wire next to PoweredRail x=13..15 MUST be rejected before unloaded x=16!");
        h.assertTrue(level.getChunkSource().getChunkNow(trapCx + 1, trapCz) == null,
                "P1 Pass 4: TrapDoor -> breaking wire -> PoweredRail synchronously loaded unloaded chunk x=16!");

        // Scenario 5 (P2-01 Pass 4 & Pass 5): Single-chunk forceload (exact 5x5 FULL chunks loaded, outer ring unloaded!)
        // with a 25x25x4 DEEPSLATE (RotatedPillarBlock, 2,500 > 2,048 blocks!) bed directly beneath the Redstone Dust line ->
        // passive deepslate must NOT expand or block the alarm, lamp lights immediately, and flCx+3 stays strictly unloaded!
        int flCx = 6500, flCz = 6250;
        for (int dcx = -2; dcx <= 2; dcx++) {
            for (int dcz = -2; dcz <= 2; dcz++) {
                level.getChunk(flCx + dcx, flCz + dcz);
            }
        }
        h.assertTrue(level.getChunkSource().getChunkNow(flCx + 3, flCz) == null,
                "Expected chunk outside 5x5 forceload ring to stay strictly unloaded");
        int flBaseX = flCx * 16 + 8;
        int flBaseZ = flCz * 16 + 8;
        for (int dx = -4; dx < 21; dx++) {
            for (int dz = -12; dz < 13; dz++) {
                for (int y = 60; y <= 63; y++) {
                    level.setBlock(new BlockPos(flBaseX + dx, y, flBaseZ + dz), Blocks.DEEPSLATE.defaultBlockState(), 2);
                }
            }
        }
        BlockPos flLampPos = new BlockPos(flBaseX + 8, 63, flBaseZ);
        level.setBlock(flLampPos, Blocks.REDSTONE_LAMP.defaultBlockState(), 3);
        for (int dx = 1; dx <= 8; dx++) {
            level.setBlock(new BlockPos(flBaseX + dx, 64, flBaseZ), Blocks.REDSTONE_WIRE.defaultBlockState(), 3);
        }
        BlockPos flTankPos = new BlockPos(flBaseX, 64, flBaseZ + 1);
        BlockPos flMonPos = new BlockPos(flBaseX, 64, flBaseZ);
        level.setBlock(flTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var flTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(flTankPos);
        h.assertTrue(flTankBe != null, "5x5 forceload tank missing");
        flTankBe.placedBy(owner, ItemStack.EMPTY);
        var flTankCap = level.getCapability(Capabilities.Fluid.BLOCK, flTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(flTankCap != null && flTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "5x5 tank fill failed");
            tx.commit();
        }
        level.setBlock(flMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var flMon = (MatterMonitorBlockEntity) level.getBlockEntity(flMonPos);
        h.assertTrue(flMon != null, "5x5 forceload monitor missing");
        flMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(flBaseX + 1, 64, flBaseZ)),
                "P2-01 Pass 5: Dust alarm over 25x25x4 deepslate inside a 5x5 single-chunk forceload must NOT be blocked!");
        flMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(flMon.alarmSignal() == 15
                        && level.getBlockState(flLampPos).getValue(RedstoneLampBlock.LIT)
                        && level.getChunkSource().getChunkNow(flCx + 3, flCz) == null,
                "P2-01 Pass 5: Dust alarm over 25x25x4 deepslate inside 5x5 forceload must light lamp without loading outside chunks!");

        // Scenario 6 (P1 Pass 5): Loaded chunk axes -3..+2 around twCx (40-block radius would have passed at x=7..47!),
        // open TrapDoor at x=7 + East TripWireHook at x=8 + 39 TripWire strings x=9..47 -> alarm drop at x=6 must NEVER load x=48!
        int twCx = 6600, twCz = 6250;
        for (int dcx = -3; dcx <= 2; dcx++) {
            for (int dcz = -3; dcz <= 3; dcz++) {
                level.getChunk(twCx + dcx, twCz + dcz);
            }
        }
        h.assertTrue(level.getChunkSource().getChunkNow(twCx + 3, twCz) == null,
                "Expected chunk twCx+3 (x=48) to start strictly unloaded");
        int twBaseX = twCx * 16;
        int twBaseZ = twCz * 16 + 8;
        BlockPos twMonPos = new BlockPos(twBaseX + 6, 64, twBaseZ);
        BlockPos twTankPos = new BlockPos(twBaseX + 6, 64, twBaseZ + 1);
        BlockPos twTrapPos = new BlockPos(twBaseX + 7, 64, twBaseZ);
        BlockPos twHookPos = new BlockPos(twBaseX + 8, 64, twBaseZ);
        level.setBlock(twTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var twTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(twTankPos);
        h.assertTrue(twTankBe != null, "Tripwire boundary tank missing");
        twTankBe.placedBy(owner, ItemStack.EMPTY);
        var twTankCap = level.getCapability(Capabilities.Fluid.BLOCK, twTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(twTankCap != null && twTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Tripwire tank fill failed");
            tx.commit();
        }
        level.setBlock(twMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var twMon = (MatterMonitorBlockEntity) level.getBlockEntity(twMonPos);
        h.assertTrue(twMon != null, "Tripwire boundary monitor missing");
        twMon.placedBy(owner, ItemStack.EMPTY);
        // Arm alarm BEFORE placing the trapdoor/hook/strings directly in loaded chunk sections, then trigger falling edge 15 -> 0!
        twMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(twMon.alarmSignal() == 15, "Tripwire monitor expected initial alarm 15");
        var twC0 = level.getChunk(twCx, twCz);
        var twC0Sec64 = twC0.getSection(twC0.getSectionIndex(64));
        twC0Sec64.setBlockState(7, 64 & 15, 8, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.FACING, Direction.WEST)
                .setValue(TrapDoorBlock.OPEN, true)
                .setValue(TrapDoorBlock.POWERED, true), false);
        twC0Sec64.setBlockState(8, 64 & 15, 8, Blocks.TRIPWIRE_HOOK.defaultBlockState()
                .setValue(TripWireHookBlock.FACING, Direction.EAST)
                .setValue(TripWireHookBlock.ATTACHED, true), false);
        for (int ox = 9; ox <= 47; ox++) {
            int wx = twBaseX + ox;
            var wc = level.getChunk(wx >> 4, twCz);
            wc.getSection(wc.getSectionIndex(64)).setBlockState(wx & 15, 64 & 15, 8, Blocks.TRIPWIRE.defaultBlockState(), false);
        }
        h.assertTrue(level.getChunkSource().getChunkNow(twCx + 3, twCz) == null,
                "Tripwire setup must not have loaded twCx+3 (x=48)");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, twTrapPos),
                "P1 Pass 5: Open TrapDoor x=7 with East TripWireHook x=8 + 39 strings MUST reject before unloaded x=48!");
        // Trigger REAL falling edge (15 -> 0) on twMon!
        twMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(twMon.alarmSignal() == 0, "Tripwire monitor expected falling edge alarm 0");
        h.assertTrue(level.getChunkSource().getChunkNow(twCx + 3, twCz) == null,
                "P1 Pass 5: TrapDoor -> TripWireHook -> 39 strings synchronously loaded unloaded chunk twCx+3 (x=48)!");

        // Scenario 7 (P1 Pass 6): Normal curved RailBlock switch at (12, 64, 8) with elevated connecting RailBlock at (13, 65, 8)
        // and PoweredRailBlock at (14..15, 65, 8) bordering strictly unloaded x=16 -> falling edge at (12, 64, 9) must NEVER load x=16!
        int swCx = 6650, swCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(swCx, swCz) == null
                        && level.getChunkSource().getChunkNow(swCx + 1, swCz) == null,
                "Expected isolated far chunks (rail switch) to start unloaded");
        var swChunk = level.getChunk(swCx, swCz);
        h.assertTrue(swChunk != null && level.getChunkSource().getChunkNow(swCx + 1, swCz) == null,
                "Expected (swCx+1, swCz) strictly unloaded");
        int swBaseX = swCx * 16;
        int swBaseZ = swCz * 16 + 8;
        var swSec63 = swChunk.getSection(swChunk.getSectionIndex(63));
        var swSec64 = swChunk.getSection(swChunk.getSectionIndex(64));
        var swSec65 = swChunk.getSection(swChunk.getSectionIndex(65));
        for (int lx = 11; lx <= 15; lx++) {
            swSec63.setBlockState(lx, 63 & 15, 7, Blocks.STONE.defaultBlockState(), false);
            swSec63.setBlockState(lx, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        for (int lx = 13; lx <= 15; lx++) {
            swSec64.setBlockState(lx, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        // N, W, and switch rails at y=64; elevated connecting rail at (13, 65, 8) and powered rails at (14..15, 65, 8).
        swSec64.setBlockState(12, 64 & 15, 7, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), false);
        swSec64.setBlockState(11, 64 & 15, 8, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), false);
        swSec64.setBlockState(12, 64 & 15, 8, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_WEST), false);
        swSec65.setBlockState(13, 65 & 15, 8, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), false);
        swSec65.setBlockState(14, 65 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        swSec65.setBlockState(15, 65 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        BlockPos swTankPos = new BlockPos(swBaseX + 12, 64, swBaseZ + 2);
        BlockPos swMonPos = new BlockPos(swBaseX + 12, 64, swBaseZ + 1);
        level.setBlock(swTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var swTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(swTankPos);
        h.assertTrue(swTankBe != null, "Rail switch tank missing");
        swTankBe.placedBy(owner, ItemStack.EMPTY);
        var swTankCap = level.getCapability(Capabilities.Fluid.BLOCK, swTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(swTankCap != null && swTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Rail switch tank fill failed");
            tx.commit();
        }
        level.setBlock(swMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var swMon = (MatterMonitorBlockEntity) level.getBlockEntity(swMonPos);
        h.assertTrue(swMon != null, "Rail switch monitor missing");
        swMon.placedBy(owner, ItemStack.EMPTY);
        swMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(swMon.alarmSignal() == 15, "Rail switch monitor expected initial alarm 15");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(swBaseX + 12, 64, swBaseZ)),
                "P1 Pass 6: RailBlock switch at (12,64,8) -> elevated rail (13,65,8) -> PoweredRail (14..15,65,8) MUST reject before unloaded x=16!");
        swMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(swMon.alarmSignal() == 0, "Rail switch monitor expected falling edge 0");
        h.assertTrue(level.getChunkSource().getChunkNow(swCx + 1, swCz) == null,
                "P1 Pass 6: RailBlock diagonal y+1 connection synchronously loaded unloaded chunk x=16!");

        // Scenario 8 (P2-01 Pass 6): Redstone Lamp directly adjacent to a 17x17x15 WATER pool (4,335 > 4,096 blocks!) ->
        // LiquidBlock must NOT flood across the 4,096-node cap; alarm fires immediately and lights the lamp!
        int watCx = 6700, watCz = 6250;
        for (int dcx = -1; dcx <= 2; dcx++) {
            for (int dcz = -1; dcz <= 2; dcz++) {
                level.getChunk(watCx + dcx, watCz + dcz);
            }
        }
        int wBaseX = watCx * 16;
        int wBaseZ = watCz * 16;
        for (int dx = 0; dx < 17; dx++) {
            for (int dz = 0; dz < 17; dz++) {
                int wx = wBaseX + dx, wz = wBaseZ + dz;
                var wc = level.getChunk(wx >> 4, wz >> 4);
                for (int y = 50; y < 65; y++) {
                    wc.getSection(wc.getSectionIndex(y)).setBlockState(wx & 15, y & 15, wz & 15, Blocks.WATER.defaultBlockState(), false);
                }
            }
        }
        BlockPos wLampPos = new BlockPos(wBaseX - 1, 64, wBaseZ + 8);
        BlockPos wMonPos = new BlockPos(wBaseX - 2, 64, wBaseZ + 8);
        BlockPos wTankPos = new BlockPos(wBaseX - 2, 64, wBaseZ + 9);
        level.setBlock(wLampPos, Blocks.REDSTONE_LAMP.defaultBlockState(), 2);
        level.setBlock(wTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var wTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(wTankPos);
        h.assertTrue(wTankBe != null, "Water pool tank missing");
        wTankBe.placedBy(owner, ItemStack.EMPTY);
        var wTankCap = level.getCapability(Capabilities.Fluid.BLOCK, wTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(wTankCap != null && wTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Water pool tank fill failed");
            tx.commit();
        }
        level.setBlock(wMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var wMon = (MatterMonitorBlockEntity) level.getBlockEntity(wMonPos);
        h.assertTrue(wMon != null, "Water pool monitor missing");
        wMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, wLampPos),
                "P2-01 Pass 6: Redstone Lamp touching 17x17x15 (4,335-block) water pool must NOT hit 4096-node limit!");
        wMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(wMon.alarmSignal() == 15 && level.getBlockState(wLampPos).getValue(RedstoneLampBlock.LIT),
                "P2-01 Pass 6: Redstone Lamp beside 17x17x15 water pool must light immediately on active alarm edge!");

        // Scenario 9 (P1 Pass 7): Monitor x=9 -> TrapDoor x=10 -> registered inactive CalibratedSculkSensor x=15 (FACING=WEST) ->
        // GameEvent.BLOCK_OPEN must NEVER trigger synchronous getBackSignal() into strictly unloaded chunk x=16!
        int scCx = 6750, scCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(scCx, scCz) == null
                        && level.getChunkSource().getChunkNow(scCx + 1, scCz) == null,
                "Expected isolated far chunks (sculk) to start unloaded");
        var scChunk = level.getChunk(scCx, scCz);
        h.assertTrue(level.getChunkSource().getChunkNow(scCx + 1, scCz) == null,
                "Expected (scCx+1, scCz) strictly unloaded");
        int scBaseX = scCx * 16;
        int scBaseZ = scCz * 16 + 8;
        BlockPos scSensorPos = new BlockPos(scBaseX + 15, 64, scBaseZ);
        // Flag 18 (UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE) skips x=16 neighbor shape update while registering the real GameEventListener!
        level.setBlock(scSensorPos, Blocks.CALIBRATED_SCULK_SENSOR.defaultBlockState()
                .setValue(CalibratedSculkSensorBlock.FACING, Direction.WEST), 18);
        h.assertTrue(!scChunk.getListenerRegistry(net.minecraft.core.SectionPos.blockToSectionCoord(64)).isEmpty(),
                "CalibratedSculkSensor GameEventListener must be registered in chunk section");
        BlockPos scTrapPos = new BlockPos(scBaseX + 10, 64, scBaseZ);
        level.setBlock(scTrapPos, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.OPEN, false), 2);
        BlockPos scTankPos = new BlockPos(scBaseX + 9, 64, scBaseZ + 1);
        BlockPos scMonPos = new BlockPos(scBaseX + 9, 64, scBaseZ);
        level.setBlock(scTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var scTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(scTankPos);
        h.assertTrue(scTankBe != null, "Sculk boundary tank missing");
        scTankBe.placedBy(owner, ItemStack.EMPTY);
        var scTankCap = level.getCapability(Capabilities.Fluid.BLOCK, scTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(scTankCap != null && scTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Sculk tank fill failed");
            tx.commit();
        }
        level.setBlock(scMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var scMon = (MatterMonitorBlockEntity) level.getBlockEntity(scMonPos);
        h.assertTrue(scMon != null, "Sculk boundary monitor missing");
        scMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(scCx + 1, scCz) == null,
                "Sculk setup must not have loaded (scCx+1, scCz)");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, scTrapPos),
                "P1 Pass 7: TrapDoor x=10 within range of CalibratedSculkSensor x=15 (back x=16 unloaded) MUST reject!");
        scMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(scMon.alarmSignal() == 15, "Sculk boundary monitor expected alarm 15");
        h.assertTrue(level.getChunkSource().getChunkNow(scCx + 1, scCz) == null,
                "P1 Pass 7: TrapDoor GameEvent into CalibratedSculkSensor x=15 synchronously loaded unloaded chunk x=16!");

        // Scenario 10 (P2-01 Pass 7): N/W/E RailBlock switch at x=8 with flat normal east RailBlocks x=9..47 inside a 5x5 forceload ->
        // must NOT chain down x=9..47 into unloaded x=48; switch flips cleanly and outer chunk stays unloaded!
        int frCx = 6800, frCz = 6250;
        for (int dcx = -2; dcx <= 2; dcx++) {
            for (int dcz = -2; dcz <= 2; dcz++) {
                level.getChunk(frCx + dcx, frCz + dcz);
            }
        }
        h.assertTrue(level.getChunkSource().getChunkNow(frCx + 3, frCz) == null,
                "Expected chunk outside 5x5 rail forceload to start unloaded");
        int frBaseX = frCx * 16;
        int frBaseZ = frCz * 16 + 8;
        for (int ox = 7; ox <= 47; ox++) {
            int wx = frBaseX + ox;
            var wc = level.getChunk(wx >> 4, frCz);
            wc.getSection(wc.getSectionIndex(63)).setBlockState(wx & 15, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        var frC0 = level.getChunk(frCx, frCz);
        frC0.getSection(frC0.getSectionIndex(63)).setBlockState(8, 63 & 15, 7, Blocks.STONE.defaultBlockState(), false);
        frC0.getSection(frC0.getSectionIndex(64)).setBlockState(8, 64 & 15, 7,
                Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), false);
        frC0.getSection(frC0.getSectionIndex(64)).setBlockState(7, 64 & 15, 8,
                Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), false);
        BlockPos frSwitchPos = new BlockPos(frBaseX + 8, 64, frBaseZ);
        frC0.getSection(frC0.getSectionIndex(64)).setBlockState(8, 64 & 15, 8,
                Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_EAST), false);
        for (int ox = 9; ox <= 47; ox++) {
            int wx = frBaseX + ox;
            var wc = level.getChunk(wx >> 4, frCz);
            wc.getSection(wc.getSectionIndex(64)).setBlockState(wx & 15, 64 & 15, 8,
                    Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), false);
        }
        BlockPos frMonPos = new BlockPos(frBaseX + 8, 64, frBaseZ + 1);
        BlockPos frTankPos = new BlockPos(frBaseX + 8, 64, frBaseZ + 2);
        level.setBlock(frTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var frTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(frTankPos);
        h.assertTrue(frTankBe != null, "Flat rail tank missing");
        frTankBe.placedBy(owner, ItemStack.EMPTY);
        var frTankCap = level.getCapability(Capabilities.Fluid.BLOCK, frTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(frTankCap != null && frTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Flat rail tank fill failed");
            tx.commit();
        }
        level.setBlock(frMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var frMon = (MatterMonitorBlockEntity) level.getBlockEntity(frMonPos);
        h.assertTrue(frMon != null, "Flat rail monitor missing");
        frMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, frSwitchPos),
                "P2-01 Pass 7: N/W/E RailBlock switch x=8 with flat normal rails x=9..47 in 5x5 forceload must NOT be blocked!");
        frMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(frMon.alarmSignal() == 15
                        && level.getBlockState(frSwitchPos).getValue(RailBlock.SHAPE) == RailShape.NORTH_WEST
                        && level.getChunkSource().getChunkNow(frCx + 3, frCz) == null,
                "P2-01 Pass 7: RailBlock switch must flip to NORTH_WEST without loading frCx+3! shape="
                        + level.getBlockState(frSwitchPos).getValue(RailBlock.SHAPE));

        // Scenario 11 (P1 Pass 8): N/W/E RailBlock switch (11,64,8) -> elevated DetectorRailBlock (12,65,8) on stone ->
        // PoweredRailBlock (13..15,64,8) bordering strictly unloaded x=16 -> falling edge at (11,64,9) must NEVER load x=16!
        int drCx = 6850, drCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(drCx, drCz) == null
                        && level.getChunkSource().getChunkNow(drCx + 1, drCz) == null,
                "Expected isolated far chunks (detector rail) to start unloaded");
        var drChunk = level.getChunk(drCx, drCz);
        h.assertTrue(drChunk != null && level.getChunkSource().getChunkNow(drCx + 1, drCz) == null,
                "Expected (drCx+1, drCz) strictly unloaded");
        int drBaseX = drCx * 16;
        int drBaseZ = drCz * 16 + 8;
        var drSec63 = drChunk.getSection(drChunk.getSectionIndex(63));
        var drSec64 = drChunk.getSection(drChunk.getSectionIndex(64));
        var drSec65 = drChunk.getSection(drChunk.getSectionIndex(65));
        for (int lx = 10; lx <= 15; lx++) {
            drSec63.setBlockState(lx, 63 & 15, 7, Blocks.STONE.defaultBlockState(), false);
            drSec63.setBlockState(lx, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        }
        drSec64.setBlockState(12, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        drSec64.setBlockState(11, 64 & 15, 7, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), false);
        drSec64.setBlockState(10, 64 & 15, 8, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), false);
        drSec64.setBlockState(11, 64 & 15, 8, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_WEST), false);
        drSec65.setBlockState(12, 65 & 15, 8, Blocks.DETECTOR_RAIL.defaultBlockState().setValue(DetectorRailBlock.SHAPE, RailShape.NORTH_SOUTH), false);
        for (int lx = 13; lx <= 15; lx++) {
            drSec64.setBlockState(lx, 64 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        }
        BlockPos drTankPos = new BlockPos(drBaseX + 11, 64, drBaseZ + 2);
        BlockPos drMonPos = new BlockPos(drBaseX + 11, 64, drBaseZ + 1);
        level.setBlock(drTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var drTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(drTankPos);
        h.assertTrue(drTankBe != null, "Detector rail tank missing");
        drTankBe.placedBy(owner, ItemStack.EMPTY);
        var drTankCap = level.getCapability(Capabilities.Fluid.BLOCK, drTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(drTankCap != null && drTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Detector rail tank fill failed");
            tx.commit();
        }
        level.setBlock(drMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var drMon = (MatterMonitorBlockEntity) level.getBlockEntity(drMonPos);
        h.assertTrue(drMon != null, "Detector rail monitor missing");
        drMon.placedBy(owner, ItemStack.EMPTY);
        drMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(drMon.alarmSignal() == 15, "Detector rail monitor expected initial alarm 15");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(drBaseX + 11, 64, drBaseZ)),
                "P1 Pass 8: RailBlock switch -> elevated DetectorRailBlock (below updates!) -> PoweredRail x=13..15 MUST reject before x=16!");
        drMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(drMon.alarmSignal() == 0 && level.getChunkSource().getChunkNow(drCx + 1, drCz) == null,
                "P1 Pass 8: DetectorRailBlock below-neighbor update synchronously loaded unloaded chunk x=16!");

        // Scenario 12 (P2-01 Pass 8): Lamp (NO GameEvent!) at x=10 beside registered CalibratedSculkSensor at x=15 (back x=16 unloaded) ->
        // must NOT be blocked by Sculk Sensor; lamp lights immediately and x=16 stays unloaded!
        int slCx = 6900, slCz = 6250;
        var slChunk = level.getChunk(slCx, slCz);
        h.assertTrue(level.getChunkSource().getChunkNow(slCx + 1, slCz) == null,
                "Expected (slCx+1, slCz) strictly unloaded");
        int slBaseX = slCx * 16;
        int slBaseZ = slCz * 16 + 8;
        BlockPos slSensorPos = new BlockPos(slBaseX + 15, 64, slBaseZ);
        level.setBlock(slSensorPos, Blocks.CALIBRATED_SCULK_SENSOR.defaultBlockState()
                .setValue(CalibratedSculkSensorBlock.FACING, Direction.WEST), 18);
        h.assertTrue(!slChunk.getListenerRegistry(net.minecraft.core.SectionPos.blockToSectionCoord(64)).isEmpty(),
                "Lamp-sculk test sensor listener must be registered");
        BlockPos slLampPos = new BlockPos(slBaseX + 10, 64, slBaseZ);
        level.setBlock(slLampPos, Blocks.REDSTONE_LAMP.defaultBlockState(), 2);
        BlockPos slTankPos = new BlockPos(slBaseX + 9, 64, slBaseZ + 1);
        BlockPos slMonPos = new BlockPos(slBaseX + 9, 64, slBaseZ);
        level.setBlock(slTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var slTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(slTankPos);
        h.assertTrue(slTankBe != null, "Lamp-sculk tank missing");
        slTankBe.placedBy(owner, ItemStack.EMPTY);
        var slTankCap = level.getCapability(Capabilities.Fluid.BLOCK, slTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(slTankCap != null && slTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Lamp-sculk tank fill failed");
            tx.commit();
        }
        level.setBlock(slMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var slMon = (MatterMonitorBlockEntity) level.getBlockEntity(slMonPos);
        h.assertTrue(slMon != null, "Lamp-sculk monitor missing");
        slMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, slLampPos),
                "P2-01 Pass 8: RedstoneLamp (emits no GameEvent!) must NOT be blocked by nearby CalibratedSculkSensor!");
        slMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(slMon.alarmSignal() == 15
                        && level.getBlockState(slLampPos).getValue(RedstoneLampBlock.LIT)
                        && level.getChunkSource().getChunkNow(slCx + 1, slCz) == null,
                "P2-01 Pass 8: RedstoneLamp must light beside CalibratedSculkSensor without loading x=16!");

        // Scenario 13 (P2-02 Pass 8 & P2-01 Pass 9): TWO parallel unpowered flat PoweredRail lines (z=7 AND z=8) across
        // x=8..47 in 5x5 forceload (x=48 unloaded) -> parallel z=7 must NOT ping-pong back to z=8 into unloaded x=48!
        int prCx = 6950, prCz = 6250;
        for (int dcx = -2; dcx <= 2; dcx++) {
            for (int dcz = -2; dcz <= 2; dcz++) {
                level.getChunk(prCx + dcx, prCz + dcz);
            }
        }
        h.assertTrue(level.getChunkSource().getChunkNow(prCx + 3, prCz) == null,
                "Expected chunk outside 5x5 powered-rail forceload to start unloaded");
        int prBaseX = prCx * 16;
        int prBaseZ = prCz * 16 + 8;
        for (int ox = 8; ox <= 47; ox++) {
            int wx = prBaseX + ox;
            var wc = level.getChunk(wx >> 4, prCz);
            for (int lz : new int[]{7, 8}) {
                wc.getSection(wc.getSectionIndex(63)).setBlockState(wx & 15, 63 & 15, lz, Blocks.STONE.defaultBlockState(), false);
                wc.getSection(wc.getSectionIndex(64)).setBlockState(wx & 15, 64 & 15, lz,
                        Blocks.POWERED_RAIL.defaultBlockState().setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
            }
        }
        BlockPos prRailStart = new BlockPos(prBaseX + 8, 64, prBaseZ);
        BlockPos prMonPos = new BlockPos(prBaseX + 7, 64, prBaseZ);
        BlockPos prTankPos = new BlockPos(prBaseX + 7, 64, prBaseZ + 1);
        level.setBlock(prTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var prTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(prTankPos);
        h.assertTrue(prTankBe != null, "Long powered-rail tank missing");
        prTankBe.placedBy(owner, ItemStack.EMPTY);
        var prTankCap = level.getCapability(Capabilities.Fluid.BLOCK, prTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(prTankCap != null && prTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Long powered-rail tank fill failed");
            tx.commit();
        }
        level.setBlock(prMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var prMon = (MatterMonitorBlockEntity) level.getBlockEntity(prMonPos);
        h.assertTrue(prMon != null, "Long powered-rail monitor missing");
        prMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(MatterMonitorBlock.isRedstonePropagationLoaded(level, prRailStart),
                "P2-01 Pass 9: Parallel unpowered PoweredRail lines z=7 & z=8 across x=8..47 in 5x5 forceload must NOT be blocked by x=48!");
        prMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(prMon.alarmSignal() == 15
                        && level.getBlockState(prRailStart).getValue(PoweredRailBlock.POWERED)
                        && level.getBlockState(new BlockPos(prBaseX + 16, 64, prBaseZ)).getValue(PoweredRailBlock.POWERED)
                        && !level.getBlockState(new BlockPos(prBaseX + 8, 64, prBaseZ - 1)).getValue(PoweredRailBlock.POWERED)
                        && level.getChunkSource().getChunkNow(prCx + 3, prCz) == null,
                "P2-01 Pass 9: Parallel PoweredRail line z=8 x=8..16 must energize without bouncing on z=7 or loading x=48!");

        // Scenario 13b (P1-01 Pass 9): ASCENDING_WEST PoweredRail at (12,64,8) -> pos.above() notifies unconnected E/W
        // PoweredRail (13..15,65,8) on stone -> falling edge at (12,64,9) must NEVER load strictly unloaded x=16!
        int awCx = 7000, awCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(awCx, awCz) == null
                        && level.getChunkSource().getChunkNow(awCx + 1, awCz) == null,
                "Expected isolated far chunks (ascending_west) to start unloaded");
        var awChunk = level.getChunk(awCx, awCz);
        h.assertTrue(awChunk != null && level.getChunkSource().getChunkNow(awCx + 1, awCz) == null,
                "Expected (awCx+1, awCz) strictly unloaded");
        int awBaseX = awCx * 16;
        int awBaseZ = awCz * 16 + 8;
        var awSec63 = awChunk.getSection(awChunk.getSectionIndex(63));
        var awSec64 = awChunk.getSection(awChunk.getSectionIndex(64));
        var awSec65 = awChunk.getSection(awChunk.getSectionIndex(65));
        awSec63.setBlockState(12, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        awSec64.setBlockState(11, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        awSec64.setBlockState(12, 64 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                .setValue(PoweredRailBlock.SHAPE, RailShape.ASCENDING_WEST)
                .setValue(PoweredRailBlock.POWERED, true), false);
        for (int lx = 13; lx <= 15; lx++) {
            awSec64.setBlockState(lx, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
            awSec65.setBlockState(lx, 65 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                    .setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST), false);
        }
        BlockPos awTankPos = new BlockPos(awBaseX + 12, 64, awBaseZ + 2);
        BlockPos awMonPos = new BlockPos(awBaseX + 12, 64, awBaseZ + 1);
        level.setBlock(awTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 2);
        var awTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(awTankPos);
        h.assertTrue(awTankBe != null, "Ascending-west tank missing");
        awTankBe.placedBy(owner, ItemStack.EMPTY);
        var awTankCap = level.getCapability(Capabilities.Fluid.BLOCK, awTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(awTankCap != null && awTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Ascending-west tank fill failed");
            tx.commit();
        }
        level.setBlock(awMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 2);
        var awMon = (MatterMonitorBlockEntity) level.getBlockEntity(awMonPos);
        h.assertTrue(awMon != null, "Ascending-west monitor missing");
        awMon.placedBy(owner, ItemStack.EMPTY);
        awMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(awMon.alarmSignal() == 15, "Ascending-west monitor expected initial alarm 15");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(awBaseX + 12, 64, awBaseZ)),
                "P1-01 Pass 9: ASCENDING_WEST (12,64,8) -> pos.above() -> unconnected (13..15,65,8) MUST reject before x=16!");
        awMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(awMon.alarmSignal() == 0 && level.getChunkSource().getChunkNow(awCx + 1, awCz) == null,
                "P1-01 Pass 9: ASCENDING_WEST pos.above() update synchronously loaded unloaded chunk x=16!");

        // Scenario 14 (P2-03 Pass 8 + P1-02 Pass 9): Solo monitor reload beside LIT lamp AND top TrapDoor holding a Comparator
        // inside the EXACT SAME LevelChunk (same-chunk BlockEntity removal during chunk-load refresh must NEVER throw CME!).
        int rlCx = 7020, rlCz = 6250;
        for (int dcx = -1; dcx <= 1; dcx++) {
            for (int dcz = -1; dcz <= 1; dcz++) {
                level.getChunk(rlCx + dcx, rlCz + dcz);
            }
        }
        int rlBaseX = rlCx * 16;
        int rlBaseZ = rlCz * 16 + 8;
        BlockPos absRlTank = new BlockPos(rlBaseX + 8, 64, rlBaseZ + 1);
        BlockPos absRlMon = new BlockPos(rlBaseX + 8, 64, rlBaseZ);
        BlockPos absRlLamp = new BlockPos(rlBaseX + 9, 64, rlBaseZ);
        BlockPos absRlTrap = new BlockPos(rlBaseX + 7, 64, rlBaseZ);
        BlockPos absRlComp = new BlockPos(rlBaseX + 7, 65, rlBaseZ);
        level.setBlock(absRlTank, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 3);
        var rlTank = (ChemicalTankBlockEntity) level.getBlockEntity(absRlTank);
        h.assertTrue(rlTank != null, "Reload lamp tank missing");
        rlTank.placedBy(owner, ItemStack.EMPTY);
        var rlTankCap = level.getCapability(Capabilities.Fluid.BLOCK, absRlTank, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(rlTankCap != null && rlTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Reload lamp tank fill failed");
            tx.commit();
        }
        level.setBlock(absRlLamp, Blocks.REDSTONE_LAMP.defaultBlockState(), 3);
        level.setBlock(absRlMon, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 3);
        var rlMon = (MatterMonitorBlockEntity) level.getBlockEntity(absRlMon);
        h.assertTrue(rlMon != null, "Reload monitor missing");
        boolean prevShiftRl = owner.isShiftKeyDown();
        owner.setShiftKeyDown(true);
        try {
            rlMon.placedBy(owner, ItemStack.EMPTY);
        } finally {
            owner.setShiftKeyDown(prevShiftRl);
        }
        rlMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(rlMon.alarmSignal() == 15 && level.getBlockState(absRlLamp).getValue(RedstoneLampBlock.LIT),
                "Reload test lamp must start LIT before simulated chunk reload");
        // Simulate chunk reload of Solo monitor (alarmSignal -> 0, needsInitialSample -> true) AND place closed TrapDoor + Comparator in same chunk!
        TagValueOutput rlOut = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        rlMon.saveWithoutMetadata(rlOut);
        rlMon.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), rlOut.buildResult()));
        h.assertTrue(rlMon.alarmSignal() == 0 && rlMon.needsInitialSample(),
                "Simulated reload must reset transient alarmSignal=0 and needsInitialSample=true");
        level.setBlock(absRlTrap, Blocks.OAK_TRAPDOOR.defaultBlockState()
                .setValue(TrapDoorBlock.HALF, Half.TOP).setValue(TrapDoorBlock.OPEN, false), 3);
        level.setBlock(absRlComp, Blocks.COMPARATOR.defaultBlockState(), 3);
        h.assertTrue(level.getBlockEntity(absRlComp) != null, "Comparator BE must exist in same chunk before chunk-load refresh");
        MatterMonitorBlock.onChunkLoad(new net.neoforged.neoforge.event.level.ChunkEvent.Load(
                level.getChunk(rlCx, rlCz), false));

        // Scenario 15 (P2-02 Pass 9): Solo monitor at x=15 facing WEST with LIT lamp at x=14 in chunk (7050,6250) loads
        // 1 tick BEFORE its backing full tank at x=16 in chunk (7051,6250) -> lamp must stay LIT after chunk 7051 loads!
        int stCx = 7050, stCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(stCx, stCz) == null
                        && level.getChunkSource().getChunkNow(stCx + 1, stCz) == null,
                "Expected staggered-reload far chunks to start unloaded");
        var stChunk0 = level.getChunk(stCx, stCz);
        int stBaseX = stCx * 16;
        int stBaseZ = stCz * 16 + 8;
        BlockPos stLampPos = new BlockPos(stBaseX + 14, 64, stBaseZ);
        BlockPos stMonPos = new BlockPos(stBaseX + 15, 64, stBaseZ);
        BlockPos stTankPos = new BlockPos(stBaseX + 16, 64, stBaseZ);
        level.setBlock(stLampPos, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, true), 18);
        level.setBlock(stMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.WEST), 18);
        var stMon = (MatterMonitorBlockEntity) level.getBlockEntity(stMonPos);
        h.assertTrue(stMon != null, "Staggered-reload monitor missing");
        boolean prevShift = owner.isShiftKeyDown();
        owner.setShiftKeyDown(true);
        try {
            stMon.placedBy(owner, ItemStack.EMPTY);
        } finally {
            owner.setShiftKeyDown(prevShift);
        }
        stMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        // Chunk 7051 is still unloaded -> monitor sampled Reading.EMPTY (networkReady=false, alarmSignal=0, needsInitialSample=false).
        h.assertTrue(!stMon.networkReady() && stMon.alarmSignal() == 0 && !stMon.needsInitialSample()
                        && level.getChunkSource().getChunkNow(stCx + 1, stCz) == null,
                "Staggered-reload tick 0 must have networkReady=false and chunk 7051 unloaded");
        MatterMonitorBlock.onChunkLoad(new net.neoforged.neoforge.event.level.ChunkEvent.Load(stChunk0, false));

        // Scenario 16 (P1 Pass 10): Rising 0->15 at (9,64,9) -> ASCENDING_WEST (9,64,8) -> pos.above() notifies E/W
        // (10,65,8) which reconnects west+below back onto (9,64,8), flips with Flag 3, and notifies N/S (10,65,7..0) ->
        // must NEVER load strictly unloaded z=-1 chunk (7100, 6249)!
        int rcCx = 7100, rcCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(rcCx, rcCz) == null
                        && level.getChunkSource().getChunkNow(rcCx, rcCz - 1) == null,
                "Expected isolated far chunks (reconnect rail) to start unloaded");
        var rcChunk = level.getChunk(rcCx, rcCz);
        h.assertTrue(rcChunk != null && level.getChunkSource().getChunkNow(rcCx, rcCz - 1) == null,
                "Expected (rcCx, rcCz-1) strictly unloaded");
        int rcBaseX = rcCx * 16;
        int rcBaseZ = rcCz * 16;
        var rcSec63 = rcChunk.getSection(rcChunk.getSectionIndex(63));
        var rcSec64 = rcChunk.getSection(rcChunk.getSectionIndex(64));
        var rcSec65 = rcChunk.getSection(rcChunk.getSectionIndex(65));
        rcSec63.setBlockState(9, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        rcSec64.setBlockState(8, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        rcSec64.setBlockState(9, 64 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                .setValue(PoweredRailBlock.SHAPE, RailShape.ASCENDING_WEST)
                .setValue(PoweredRailBlock.POWERED, false), false);
        rcSec64.setBlockState(10, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        rcSec65.setBlockState(10, 65 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                .setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST)
                .setValue(PoweredRailBlock.POWERED, false), false);
        for (int lz = 0; lz <= 7; lz++) {
            rcSec64.setBlockState(10, 64 & 15, lz, Blocks.STONE.defaultBlockState(), false);
            rcSec65.setBlockState(10, 65 & 15, lz, Blocks.POWERED_RAIL.defaultBlockState()
                    .setValue(PoweredRailBlock.SHAPE, RailShape.NORTH_SOUTH)
                    .setValue(PoweredRailBlock.POWERED, false), false);
        }
        BlockPos rcTankPos = new BlockPos(rcBaseX + 9, 64, rcBaseZ + 10);
        BlockPos rcMonPos = new BlockPos(rcBaseX + 9, 64, rcBaseZ + 9);
        level.setBlock(rcTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 18);
        var rcTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(rcTankPos);
        h.assertTrue(rcTankBe != null, "Reconnect rail tank missing");
        rcTankBe.placedBy(owner, ItemStack.EMPTY);
        var rcTankCap = level.getCapability(Capabilities.Fluid.BLOCK, rcTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(rcTankCap != null && rcTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Reconnect rail tank fill failed");
            tx.commit();
        }
        level.setBlock(rcMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 18);
        var rcMon = (MatterMonitorBlockEntity) level.getBlockEntity(rcMonPos);
        h.assertTrue(rcMon != null, "Reconnect rail monitor missing");
        rcMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(rcCx, rcCz - 1) == null,
                "Reconnect rail setup must not have loaded (rcCx, rcCz-1)");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(rcBaseX + 9, 64, rcBaseZ + 8)),
                "P1 Pass 10: ASCENDING_WEST (9,64,8) -> (10,65,8) reconnecting onto slope -> N/S (10,65,7..0) MUST reject before z=-1!");
        rcMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(rcMon.alarmSignal() == 15 && level.getChunkSource().getChunkNow(rcCx, rcCz - 1) == null,
                "P1 Pass 10: Reconnected PoweredRail side cascade synchronously loaded unloaded chunk z=-1!");

        // Scenario 16b (Self-audit Pass 11): BFS-order-independent railWatchers promotion!
        // W0 (10,65,11) reaches R_0 (10,65,10..9) at depth 1 -> R_B (10,65,8) via MODE_NEIGHBOR at depth 2 BEFORE
        // the 8-block wire W0..W7 reaches R_A ASCENDING_WEST (9,64,8) via MODE_SIGNAL at depth 8 -> railWatchers
        // must wake R_B with MODE_RAIL_FLIP and catch N/S (10,65,7..0) before strictly unloaded z=-1!
        int rwCx = 7120, rwCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(rwCx, rwCz) == null
                        && level.getChunkSource().getChunkNow(rwCx, rwCz - 1) == null,
                "Expected isolated far chunks (railWatchers order) to start unloaded");
        var rwChunk = level.getChunk(rwCx, rwCz);
        h.assertTrue(rwChunk != null && level.getChunkSource().getChunkNow(rwCx, rwCz - 1) == null,
                "Expected (rwCx, rwCz-1) strictly unloaded");
        int rwBaseX = rwCx * 16;
        int rwBaseZ = rwCz * 16;
        var rwSec63 = rwChunk.getSection(rwChunk.getSectionIndex(63));
        var rwSec64 = rwChunk.getSection(rwChunk.getSectionIndex(64));
        var rwSec65 = rwChunk.getSection(rwChunk.getSectionIndex(65));
        // Support & slope R_A (9,64,8) ASCENDING_WEST
        rwSec63.setBlockState(9, 63 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        rwSec64.setBlockState(8, 64 & 15, 8, Blocks.STONE.defaultBlockState(), false);
        rwSec64.setBlockState(9, 64 & 15, 8, Blocks.POWERED_RAIL.defaultBlockState()
                .setValue(PoweredRailBlock.SHAPE, RailShape.ASCENDING_WEST)
                .setValue(PoweredRailBlock.POWERED, false), false);
        // R_0 (10,65,10..9) NORTH_SOUTH + R_B (10,65,8) EAST_WEST + N/S line (10,65,7..0)
        for (int lz = 0; lz <= 10; lz++) {
            rwSec64.setBlockState(10, 64 & 15, lz, Blocks.STONE.defaultBlockState(), false);
            RailShape rs = (lz == 8) ? RailShape.EAST_WEST : RailShape.NORTH_SOUTH;
            rwSec65.setBlockState(10, 65 & 15, lz, Blocks.POWERED_RAIL.defaultBlockState()
                    .setValue(PoweredRailBlock.SHAPE, rs)
                    .setValue(PoweredRailBlock.POWERED, false), false);
        }
        // Wire W0..W3 on y=65 (10..7, 65, 11) and W4..W7 on y=64 (7,64,10 -> 7,64,9 -> 8,64,9 -> 9,64,9)
        for (int lx = 7; lx <= 10; lx++) {
            rwSec64.setBlockState(lx, 64 & 15, 11, Blocks.STONE.defaultBlockState(), false);
            rwSec65.setBlockState(lx, 65 & 15, 11, Blocks.REDSTONE_WIRE.defaultBlockState(), false);
        }
        int[][] lowWire = {{7, 10}, {7, 9}, {8, 9}, {9, 9}};
        for (int[] xz : lowWire) {
            rwSec63.setBlockState(xz[0], 63 & 15, xz[1], Blocks.STONE.defaultBlockState(), false);
            rwSec64.setBlockState(xz[0], 64 & 15, xz[1], Blocks.REDSTONE_WIRE.defaultBlockState(), false);
        }
        BlockPos rwTankPos = new BlockPos(rwBaseX + 10, 65, rwBaseZ + 13);
        BlockPos rwMonPos = new BlockPos(rwBaseX + 10, 65, rwBaseZ + 12);
        level.setBlock(rwTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH), 18);
        var rwTankBe = (ChemicalTankBlockEntity) level.getBlockEntity(rwTankPos);
        h.assertTrue(rwTankBe != null, "RailWatchers tank missing");
        rwTankBe.placedBy(owner, ItemStack.EMPTY);
        var rwTankCap = level.getCapability(Capabilities.Fluid.BLOCK, rwTankPos, Direction.UP);
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(rwTankCap != null && rwTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "RailWatchers tank fill failed");
            tx.commit();
        }
        level.setBlock(rwMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 18);
        var rwMon = (MatterMonitorBlockEntity) level.getBlockEntity(rwMonPos);
        h.assertTrue(rwMon != null, "RailWatchers monitor missing");
        rwMon.placedBy(owner, ItemStack.EMPTY);
        h.assertTrue(level.getChunkSource().getChunkNow(rwCx, rwCz - 1) == null,
                "RailWatchers setup must not have loaded (rwCx, rwCz-1)");
        h.assertTrue(!MatterMonitorBlock.isRedstonePropagationLoaded(level, new BlockPos(rwBaseX + 10, 65, rwBaseZ + 11)),
                "BFS-order railWatchers: late signal on ASCENDING_WEST (9,64,8) must wake R_B (10,65,8) and reject before z=-1!");
        rwMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(rwMon.alarmSignal() == 15 && level.getChunkSource().getChunkNow(rwCx, rwCz - 1) == null,
                "BFS-order railWatchers: alarm synchronously loaded unloaded chunk z=-1!");

        // Scenario 17 (P2 Pass 10): Remote Double Chest across chunks 7151 (x=31) & 7152 (x=32) with Solo Monitor at x=8
        // and LIT Lamp at x=9 in chunk 7150; chunk 7152 loads 1 tick AFTER chunks 7150 & 7151 -> lamp stays LIT!
        int rdCx = 7150, rdCz = 6250;
        h.assertTrue(level.getChunkSource().getChunkNow(rdCx, rdCz) == null
                        && level.getChunkSource().getChunkNow(rdCx + 1, rdCz) == null
                        && level.getChunkSource().getChunkNow(rdCx + 2, rdCz) == null,
                "Expected isolated remote-double-chest chunks to start unloaded");
        var rdChunk0 = level.getChunk(rdCx, rdCz);
        level.getChunk(rdCx + 1, rdCz);
        int rdBaseX = rdCx * 16;
        int rdBaseZ = rdCz * 16 + 8;
        BlockPos rdMonPos = new BlockPos(rdBaseX + 8, 64, rdBaseZ);
        BlockPos rdLampPos = new BlockPos(rdBaseX + 9, 64, rdBaseZ);
        BlockPos rdChestLeftPos = new BlockPos(rdBaseX + 31, 64, rdBaseZ);
        BlockPos rdChestRightPos = new BlockPos(rdBaseX + 32, 64, rdBaseZ);
        level.setBlock(rdLampPos, Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, true), 18);
        // Facing NORTH: LEFT connects EAST (+X) to RIGHT at x=32!
        level.setBlock(rdChestLeftPos, Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.LEFT), 18);
        var rdLeftBe = (ChestBlockEntity) level.getBlockEntity(rdChestLeftPos);
        h.assertTrue(rdLeftBe != null, "Remote double chest left half missing");
        for (int s = 0; s < 27; s++) {
            rdLeftBe.setItem(s, new ItemStack(Items.DIAMOND, 64));
        }
        level.setBlock(rdMonPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH), 18);
        var rdMon = (MatterMonitorBlockEntity) level.getBlockEntity(rdMonPos);
        h.assertTrue(rdMon != null, "Remote double chest monitor missing");
        boolean prevShiftRd = owner.isShiftKeyDown();
        owner.setShiftKeyDown(true);
        try {
            rdMon.placedBy(owner, ItemStack.EMPTY);
        } finally {
            owner.setShiftKeyDown(prevShiftRd);
        }
        // Apply valid remote target via saved NBT (chunk 7152 is unloaded so bindRemoteTarget rejects while half-unloaded).
        rdMon.applyCardPaste(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 20, 40,
                true, true, MatterMonitorBlockEntity.StorageFilter.ITEMS, 0, List.of(),
                true, rdChestLeftPos, Direction.UP, "chest",
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(Blocks.CHEST));
        h.assertTrue(!rdMon.networkReady() && rdMon.alarmSignal() == 0
                        && level.getChunkSource().getChunkNow(rdCx + 2, rdCz) == null,
                "Remote double chest tick 0 must stay offline while chunk 7152 (x=32) is unloaded");
        MatterMonitorBlock.onChunkLoad(new net.neoforged.neoforge.event.level.ChunkEvent.Load(rdChunk0, false));

        h.runAfterDelay(1, () -> {
            // Tick 1: load chunk 7051 with the full backing tank at x=16 and notify chunk load!
            var stChunk1 = level.getChunk(stCx + 1, stCz);
            level.setBlock(stTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                    .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.WEST), 18);
            var stTank = (ChemicalTankBlockEntity) level.getBlockEntity(stTankPos);
            h.assertTrue(stTank != null, "Staggered-reload tank missing");
            stTank.placedBy(owner, ItemStack.EMPTY);
            var stCap = level.getCapability(Capabilities.Fluid.BLOCK, stTankPos, Direction.UP);
            try (var tx = Transaction.openRoot()) {
                h.assertTrue(stCap != null && stCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Staggered tank fill failed");
                tx.commit();
            }
            MatterMonitorBlock.onChunkLoad(new net.neoforged.neoforge.event.level.ChunkEvent.Load(stChunk1, false));

            // Tick 1 (Scenario 17): load chunk 7152 with the matching RIGHT chest half at x=32 and notify chunk load!
            var rdChunk2 = level.getChunk(rdCx + 2, rdCz);
            level.setBlock(rdChestRightPos, Blocks.CHEST.defaultBlockState()
                    .setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.RIGHT), 18);
            MatterMonitorBlock.onChunkLoad(new net.neoforged.neoforge.event.level.ChunkEvent.Load(rdChunk2, false));
        });

        h.runAfterDelay(7, () -> {
            h.assertTrue(rlMon.alarmSignal() == 15 && level.getBlockState(absRlLamp).getValue(RedstoneLampBlock.LIT),
                    "P2-03 Pass 8: Solo monitor must refresh telemetry before alarm flush/4-tick lamp off-delay! alarm="
                            + rlMon.alarmSignal() + " lit=" + level.getBlockState(absRlLamp).getValue(RedstoneLampBlock.LIT));
            h.assertTrue(level.getBlockEntity(absRlComp) == null,
                    "P1-02 Pass 9: TrapDoor opened cleanly during chunk-load refresh without CME, popping comparator BE");
            h.assertTrue(stMon.alarmSignal() == 15 && level.getBlockState(stLampPos).getValue(RedstoneLampBlock.LIT),
                    "P2-02 Pass 9: Solo monitor whose backing tank chunk loads 1 tick later must re-sample before flush so lamp stays LIT! alarm="
                            + stMon.alarmSignal() + " lit=" + level.getBlockState(stLampPos).getValue(RedstoneLampBlock.LIT));
            h.assertTrue(rdMon.networkReady() && rdMon.alarmSignal() == 15
                            && level.getBlockState(rdLampPos).getValue(RedstoneLampBlock.LIT),
                    "P2 Pass 10: Remote double chest whose second half x=32 loads 1 tick later must re-sample before 4-tick lamp off-delay! alarm="
                            + rdMon.alarmSignal() + " lit=" + level.getBlockState(rdLampPos).getValue(RedstoneLampBlock.LIT));
            h.succeed();
        });
    }

    /**
     * Regressions for P1-03 (Double Chest chunk-safety helper) and P2-06 (unopened Loot Chest must never unpack loot;
     * Vanilla locked container must not be readable).
     */
    private static void doubleChestLootAndLockedContainer(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Unopened Loot Chest behind Monitor -> monitor stays offline AND lootTable stays strictly unpacked (P2-06)!
        BlockPos lootChestPos = new BlockPos(2, 2, 3);
        h.setBlock(lootChestPos, Blocks.CHEST.defaultBlockState());
        var lootChest = h.getBlockEntity(lootChestPos, ChestBlockEntity.class);
        lootChest.setLootTable(BuiltInLootTables.SIMPLE_DUNGEON);
        lootChest.setLootTableSeed(12345L);
        h.assertTrue(lootChest.getLootTable() != null, "Loot table setup failed");

        var lootMon = placeMonitor(h, new BlockPos(2, 2, 2), Direction.NORTH, owner, true);
        lootMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        h.assertTrue(!lootMon.networkReady(), "P2-06: Monitor must NOT read an unopened Loot Chest");
        h.assertTrue(lootChest.getLootTable() != null, "P2-06: Passive monitor read unpacked the Loot Chest's loot table!");
        h.assertTrue(!MatterMonitorBlockEntity.hasAnyExternalReadableCap(level, h.absolutePos(lootChestPos), Direction.NORTH),
                "P2-06: hasAnyExternalReadableCap must reject unopened Loot Chest");
        h.assertTrue(lootChest.getLootTable() != null, "P2-06: hasAnyExternalReadableCap unpacked the Loot Chest!");

        // 2. Vanilla Locked Chest behind Monitor -> rejected (P2-06)!
        BlockPos lockedPos = new BlockPos(5, 2, 3);
        h.setBlock(lockedPos, Blocks.CHEST.defaultBlockState());
        var lockedChest = h.getBlockEntity(lockedPos, ChestBlockEntity.class);
        lockedChest.setItem(0, new ItemStack(Items.DIAMOND, 10));
        CompoundTag lockTag = new CompoundTag();
        CompoundTag pred = new CompoundTag();
        pred.putString("items", "minecraft:tripwire_hook");
        lockTag.put("lock", pred);
        lockedChest.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), lockTag));
        h.assertTrue(lockedChest.isLocked(), "Expected lockedChest.isLocked() == true");

        var lockMon = placeMonitor(h, new BlockPos(5, 2, 2), Direction.NORTH, owner, true);
        lockMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        h.assertTrue(!lockMon.networkReady(), "P2-06: Monitor must NOT bypass Vanilla container lock");
        h.assertTrue(!MatterMonitorBlockEntity.hasAnyExternalReadableCap(level, h.absolutePos(lockedPos), Direction.NORTH),
                "P2-06: hasAnyExternalReadableCap must reject Vanilla locked container");

        // 3. Loaded Double Chest reads cleanly across both halves (54 slots = 3456 capacity, P1-03).
        // Facing NORTH: LEFT connects EAST (+X) to RIGHT which connects WEST (-X).
        BlockPos leftChestPos = new BlockPos(8, 2, 3);
        BlockPos rightChestPos = new BlockPos(9, 2, 3);
        h.setBlock(leftChestPos, Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.LEFT));
        h.setBlock(rightChestPos, Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, Direction.NORTH).setValue(ChestBlock.TYPE, ChestType.RIGHT));
        h.getBlockEntity(leftChestPos, ChestBlockEntity.class).setItem(0, new ItemStack(Items.EMERALD, 32));
        h.assertTrue(MatterMonitorBlockEntity.isExternalTargetChunkSafe(level, h.absolutePos(leftChestPos)),
                "Loaded double chest must pass chunk-safety check");
        var dblMon = placeMonitor(h, new BlockPos(8, 2, 2), Direction.NORTH, owner, true);
        dblMon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null);
        h.assertTrue(dblMon.networkReady() && dblMon.primaryValue() == 32L && dblMon.secondaryValue() == 54L * 64L,
                "Loaded double chest expected 32/3456, got " + dblMon.primaryValue() + "/" + dblMon.secondaryValue());
        h.succeed();
    }

    /**
     * Regressions for P2-05 (Solo-Paste on Slave configures ONLY clicked Slave; unowned wall claim keeps slave/master consistent),
     * P2-07 (Remote target goes offline when bound block is replaced with a different block type),
     * P2-08 (Single pinned Watchlist substance renders Watchlist & drives primary/alarm),
     * and P2-11 (Corrupt security tag or unknown schema fails closed and preserves raw NBT unchanged).
     */
    private static void cardSoloSlaveBlockIdentitySinglePinAndCorruptNbt(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. P2-05: 2x1 wall with OVERVIEW -> paste Solo NETWORK_ENERGY card onto the SLAVE!
        var w1 = placeMonitor(h, new BlockPos(2, 2, 2), Direction.NORTH, owner, false);
        var w2 = placeMonitor(h, new BlockPos(3, 2, 2), Direction.NORTH, owner, false);
        var wallMaster = w1.wallMaster();
        var wallSlave = wallMaster == w1 ? w2 : w1;
        wallMaster.configure(MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null);
        h.assertTrue(wallMaster.wallWidth() == 2 && wallSlave.findLoadedWallMaster() == wallMaster, "Expected 2x1 wall");

        var soloSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PUBLIC,
                false, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                null, null, Direction.UP, "");
        ItemStack soloCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        soloCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(soloSetup));
        BlockPos absSlave = wallSlave.getBlockPos();
        owner.setPos(Vec3.atCenterOf(absSlave));
        var pasteRes = ConfigurationCardInteractions.interact(owner, level, absSlave, soloCard,
                new BlockHitResult(Vec3.atCenterOf(absSlave), Direction.NORTH, absSlave, false));
        h.assertTrue(pasteRes == InteractionResult.SUCCESS, "Solo paste onto slave failed: " + pasteRes);
        h.assertTrue(!wallSlave.wallLinked() && wallSlave.isWallMaster()
                        && wallSlave.displayMode() == MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY,
                "P2-05: Clicked slave must become 1x1 Solo with NETWORK_ENERGY, got linked=" + wallSlave.wallLinked()
                        + " mode=" + wallSlave.displayMode());
        h.assertTrue(wallMaster.wallWidth() == 1 && wallMaster.displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW,
                "P2-05: Remaining original master must keep OVERVIEW untouched, got " + wallMaster.displayMode());

        // 2. P2-05 unowned wall claim: claiming an unowned 2x1 wall assigns owner to ALL tiles cleanly!
        BlockPos u1Pos = new BlockPos(5, 2, 2);
        BlockPos u2Pos = new BlockPos(6, 2, 2);
        h.setBlock(u1Pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        h.setBlock(u2Pos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        MatterMonitorWall.recomputeAround(level, h.absolutePos(u1Pos), Direction.NORTH);
        var u1 = h.getBlockEntity(u1Pos, MatterMonitorBlockEntity.class);
        var u2 = h.getBlockEntity(u2Pos, MatterMonitorBlockEntity.class);
        var uMaster = u1.wallMaster();
        var uSlave = uMaster == u1 ? u2 : u1;
        h.assertTrue(uMaster.owner() == null && uMaster.wallWidth() == 2, "Expected unowned 2x1 wall");
        h.assertTrue(uMaster.interact(owner), "Claiming unowned wall failed");
        h.assertTrue(owner.getUUID().equals(uMaster.owner()) && owner.getUUID().equals(uSlave.owner())
                        && uSlave.findLoadedWallMaster() == uMaster,
                "P2-05: Claiming unowned wall must keep slave owner and findLoadedWallMaster consistent");

        // 3. P2-07: Remote target block identity -> replacing bound Chest with Barrel makes monitor go offline!
        BlockPos boxPos = new BlockPos(8, 2, 5);
        h.setBlock(boxPos, Blocks.CHEST.defaultBlockState());
        h.getBlockEntity(boxPos, ChestBlockEntity.class).setItem(0, new ItemStack(Items.GOLD_INGOT, 12));
        var idMon = placeMonitor(h, new BlockPos(8, 2, 2), Direction.NORTH, owner, true);
        h.assertTrue(idMon.bindRemoteTarget(level, owner, h.absolutePos(boxPos), Direction.UP, "chest", true),
                "Failed to bind remote chest");
        h.assertTrue(idMon.networkReady() && idMon.primaryValue() == 12L, "Remote chest expected 12 gold");
        h.setBlock(boxPos, Blocks.BARREL.defaultBlockState());
        idMon.refreshTelemetryNow();
        h.assertTrue(!idMon.networkReady(), "P2-07: Replacing bound Chest with Barrel must make remote monitor go offline!");

        // 4. P2-08: Single pinned Watchlist substance overrides selected target on a 2x1 wall!
        BlockPos pDrivePos = new BlockPos(2, 4, 3);
        h.setBlock(pDrivePos, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.SOUTH));
        var pDrive = h.getBlockEntity(pDrivePos, MachineBlockEntity.class);
        pDrive.placedBy(owner, ItemStack.EMPTY);
        pDrive.setItem(MachineCellAccess.slotForBay(MachineKind.DRIVE, 0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var copper = SubstanceKey.of("rematter:copper", Phase.SOLID);
        h.assertTrue(pDrive.matterNetwork(true).inventory().apply(Map.of(), Map.of(iron, 4000L, copper, 750L)), "Seed failed");
        var pm1 = placeMonitor(h, new BlockPos(2, 4, 2), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(3, 4, 2), Direction.NORTH, owner, false);
        var pMaster = pm1.wallMaster();
        pMaster.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, iron,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10,
                true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(copper));
        h.assertTrue(pMaster.watchlistActive() && pMaster.wallRows().size() == 1
                        && pMaster.wallRows().get(0).label().contains("COPPER")
                        && copper.equals(pMaster.effectiveSubstanceTarget())
                        && pMaster.primaryValue() == 750L,
                "P2-08/P2-05: Single pinned Watchlist must set watchlistActive=true, effectiveTarget=COPPER, 1 COPPER row, and primary=750, got "
                        + pMaster.watchlistActive() + " eff=" + pMaster.effectiveSubstanceTarget() + " rows=" + pMaster.wallRows() + " p=" + pMaster.primaryValue());
        CompoundTag watchTag = pMaster.getUpdateTag(level.registryAccess());
        h.assertTrue(watchTag.getBooleanOr("wl_act", false), "P2-08: PUBLIC update tag must carry wl_act=true");

        // 4b. P2-03 Pass 2: Merging Solo panel into adjacent wall shifts master from 32 -> 33 blocks away from remote target -> MUST FAIL cleanly!
        BlockPos shiftWallPos = new BlockPos(3, 5, 2); // NORTH facing: left (+X) is (3,5,2) master, right (-X) is (2,5,2)
        BlockPos shiftSoloPos = new BlockPos(2, 5, 2);
        var existingWall = placeMonitor(h, shiftWallPos, Direction.NORTH, owner, false);
        var soloRight = placeMonitor(h, shiftSoloPos, Direction.NORTH, owner, true);
        // Remote chest 32 blocks west of soloRight (-X: soloRight is x=2, chest at x=-30 -> dist(soloRight)=32, dist(existingWall x=3)=33!)
        BlockPos absSoloRight = h.absolutePos(shiftSoloPos);
        BlockPos absFarChest = absSoloRight.west(32);
        level.setBlock(absFarChest, Blocks.CHEST.defaultBlockState(), 3);
        var linkedFarSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PUBLIC,
                true, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                level.dimension(), absFarChest, Direction.UP, "chest");
        ItemStack linkedFarCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        linkedFarCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(linkedFarSetup));
        owner.setPos(Vec3.atCenterOf(absSoloRight));
        var shiftRes = ConfigurationCardInteractions.interact(owner, level, absSoloRight, linkedFarCard,
                new BlockHitResult(Vec3.atCenterOf(absSoloRight), Direction.NORTH, absSoloRight, false));
        level.setBlock(absFarChest, Blocks.AIR.defaultBlockState(), 3);
        h.assertTrue(shiftRes == InteractionResult.FAIL && !soloRight.wallLinked() && existingWall.wallWidth() == 1,
                "P2-03 Pass 2: Linking paste that pushes master from 32 to 33 blocks away must FAIL atomically without dropping link or merging! res=" + shiftRes);

        // 4c. P2-04 Pass 3: monitor_target card on UNOWNED Linked monitor at distance 32 beside owned Linked neighbor at distance 33 ->
        // claiming would merge with neighbor and move master to 33 -> MUST FAIL without claiming ownership!
        BlockPos tgtOwnedPos = new BlockPos(3, 6, 4);
        BlockPos tgtUnownedPos = new BlockPos(2, 6, 4);
        placeMonitor(h, tgtOwnedPos, Direction.NORTH, owner, false);
        h.setBlock(tgtUnownedPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var tgtUnowned = h.getBlockEntity(tgtUnownedPos, MatterMonitorBlockEntity.class);
        BlockPos absTgtUnowned = h.absolutePos(tgtUnownedPos);
        BlockPos absTgtChest = absTgtUnowned.west(32);
        level.setBlock(absTgtChest, Blocks.CHEST.defaultBlockState(), 3);
        ItemStack targetOnlyCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        targetOnlyCard.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(level.dimension(), absTgtChest, Direction.UP, "chest"));
        owner.setPos(Vec3.atCenterOf(absTgtUnowned));
        var tgtRes = ConfigurationCardInteractions.interact(owner, level, absTgtUnowned, targetOnlyCard,
                new BlockHitResult(Vec3.atCenterOf(absTgtUnowned), Direction.NORTH, absTgtUnowned, false));
        level.setBlock(absTgtChest, Blocks.AIR.defaultBlockState(), 3);
        h.assertTrue(tgtRes == InteractionResult.FAIL && tgtUnowned.owner() == null && tgtUnowned.remoteTargetPos() == null,
                "P2-04 Pass 3: monitor_target onto unowned monitor that would merge to dist 33 must FAIL without claiming owner! res=" + tgtRes + " owner=" + tgtUnowned.owner());

        // 4d. P2-04 Pass 3: matter_monitor paste with BOTH wallLinked=true AND securityMode=PRIVATE onto Solo PUBLIC monitor at dist 32
        // beside PUBLIC Linked neighbor at dist 33 -> security switches to PRIVATE BEFORE linking so NO merge occurs and paste SUCCEEDS!
        BlockPos secNeighborPos = new BlockPos(3, 6, 6);
        BlockPos secSoloPos = new BlockPos(2, 6, 6);
        var secNeighbor = placeMonitor(h, secNeighborPos, Direction.NORTH, owner, false);
        var secSolo = placeMonitor(h, secSoloPos, Direction.NORTH, owner, true);
        BlockPos absSecSolo = h.absolutePos(secSoloPos);
        BlockPos absSecChest = absSecSolo.west(32);
        level.setBlock(absSecChest, Blocks.CHEST.defaultBlockState(), 3);
        var privateLinkedSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PRIVATE,
                true, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                level.dimension(), absSecChest, Direction.UP, "chest");
        ItemStack privateLinkedCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        privateLinkedCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(privateLinkedSetup));
        owner.setPos(Vec3.atCenterOf(absSecSolo));
        var secLinkRes = ConfigurationCardInteractions.interact(owner, level, absSecSolo, privateLinkedCard,
                new BlockHitResult(Vec3.atCenterOf(absSecSolo), Direction.NORTH, absSecSolo, false));
        level.setBlock(absSecChest, Blocks.AIR.defaultBlockState(), 3);
        h.assertTrue(secLinkRes == InteractionResult.SUCCESS
                        && secSolo.wallLinked()
                        && secSolo.securityMode() == SecurityMode.PRIVATE
                        && secSolo.wallWidth() == 1
                        && absSecChest.equals(secSolo.remoteTargetPos())
                        && secNeighbor.securityMode() == SecurityMode.PUBLIC
                        && secNeighbor.wallWidth() == 1,
                "P2-04 Pass 3: Linking + PRIVATE paste on Solo monitor must apply PRIVATE before linking so it stays 1x1 at dist 32 and SUCCEEDS! res="
                        + secLinkRes + " sec=" + secSolo.securityMode() + " w=" + secSolo.wallWidth() + " remote=" + secSolo.remoteTargetPos());

        // 4e. P2-03 Pass 4: Link-paste across a mayInteract protection boundary (WorldBorder) where clicked Solo panel is interactable
        // but adjacent PUBLIC neighbor (predicted wall master!) is protected -> MUST FAIL without merging or mutating protected master!
        BlockPos wbMasterPos = new BlockPos(3, 6, 8);
        BlockPos wbSoloPos = new BlockPos(2, 6, 8);
        var wbMaster = placeMonitor(h, wbMasterPos, Direction.NORTH, owner, false);
        var wbSolo = placeMonitor(h, wbSoloPos, Direction.NORTH, owner, true);
        BlockPos absWbMaster = h.absolutePos(wbMasterPos);
        BlockPos absWbSolo = h.absolutePos(wbSoloPos);
        var wbLinkSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PUBLIC,
                true, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                null, null, Direction.UP, "");
        ItemStack wbLinkCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        wbLinkCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(wbLinkSetup));
        var border = level.getWorldBorder();
        double origCenterX = border.getCenterX();
        double origCenterZ = border.getCenterZ();
        double origSize = border.getSize();
        InteractionResult wbRes;
        try {
            // Put absWbSolo (x) strictly INSIDE [center-5, center+5) and absWbMaster (x+1) strictly OUTSIDE!
            border.setCenter(absWbSolo.getX() - 4.0, absWbSolo.getZ() + 0.5);
            border.setSize(10.0);
            h.assertTrue(level.mayInteract(owner, absWbSolo) && !level.mayInteract(owner, absWbMaster),
                    "WorldBorder setup failed: solo must be inside and neighbor outside mayInteract");
            owner.setPos(Vec3.atCenterOf(absWbSolo));
            wbRes = ConfigurationCardInteractions.interact(owner, level, absWbSolo, wbLinkCard,
                    new BlockHitResult(Vec3.atCenterOf(absWbSolo), Direction.NORTH, absWbSolo, false));
        } finally {
            border.setCenter(origCenterX, origCenterZ);
            border.setSize(origSize);
        }
        h.assertTrue(wbRes == InteractionResult.FAIL
                        && !wbSolo.wallLinked()
                        && wbMaster.wallWidth() == 1
                        && wbMaster.displayMode() == MatterMonitorBlockEntity.DisplayMode.SUBSTANCE,
                "P2-03 Pass 4: Link-paste merging into a protected neighbor master must FAIL without merging or mutating it! res="
                        + wbRes + " soloLinked=" + wbSolo.wallLinked() + " masterMode=" + wbMaster.displayMode());

        // 4f. P2-03 Pass 5: Unowned 5x1 North wall x=6..10 beside owned x=11 where x=6 is protected (outside mayInteract)
        // while x=7..11 (the post-claim preview 5x1 wall!) are inside mayInteract -> BOTH monitor_target paste AND Shift-Copy
        // on x=10 MUST FAIL without claiming protected x=6!
        var unownedFive = new java.util.ArrayList<MatterMonitorBlockEntity>(5);
        for (int lx = 6; lx <= 10; lx++) {
            BlockPos up = new BlockPos(lx, 6, 10);
            h.setBlock(up, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
            unownedFive.add(h.getBlockEntity(up, MatterMonitorBlockEntity.class));
        }
        MatterMonitorWall.recomputeAround(level, h.absolutePos(new BlockPos(10, 6, 10)), Direction.NORTH);
        placeMonitor(h, new BlockPos(11, 6, 10), Direction.NORTH, owner, false);
        h.assertTrue(unownedFive.get(4).wallWidth() == 5 && unownedFive.get(0).owner() == null,
                "Expected 5x1 unowned wall at x=6..10 before claim test, w=" + unownedFive.get(4).wallWidth());
        BlockPos absProtectedEnd = h.absolutePos(new BlockPos(6, 6, 10));
        BlockPos absClickedEnd = h.absolutePos(new BlockPos(10, 6, 10));
        BlockPos absNearChest = absClickedEnd.south(2);
        level.setBlock(absNearChest, Blocks.CHEST.defaultBlockState(), 3);
        ItemStack nearTargetCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        nearTargetCard.set(ConfigurationCardData.TYPE.get(),
                ConfigurationCardData.fromMonitorTarget(level.dimension(), absNearChest, Direction.UP, "chest"));
        ItemStack copyCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        InteractionResult oldWallTgtRes;
        InteractionResult oldWallCopyRes;
        try {
            // Put x=7..11 inside [center-5, center+5) and x=6 strictly OUTSIDE!
            border.setCenter(absProtectedEnd.getX() + 6.0, absProtectedEnd.getZ() + 0.5);
            border.setSize(10.0);
            h.assertTrue(!level.mayInteract(owner, absProtectedEnd)
                            && level.mayInteract(owner, absClickedEnd)
                            && level.mayInteract(owner, h.absolutePos(new BlockPos(11, 6, 10))),
                    "WorldBorder setup for 5x1 unowned claim test failed");
            owner.setPos(Vec3.atCenterOf(absClickedEnd));
            oldWallTgtRes = ConfigurationCardInteractions.interact(owner, level, absClickedEnd, nearTargetCard,
                    new BlockHitResult(Vec3.atCenterOf(absClickedEnd), Direction.NORTH, absClickedEnd, false));
            owner.setShiftKeyDown(true);
            try {
                oldWallCopyRes = ConfigurationCardInteractions.interact(owner, level, absClickedEnd, copyCard,
                        new BlockHitResult(Vec3.atCenterOf(absClickedEnd), Direction.NORTH, absClickedEnd, false));
            } finally {
                owner.setShiftKeyDown(false);
            }
        } finally {
            border.setCenter(origCenterX, origCenterZ);
            border.setSize(origSize);
            level.setBlock(absNearChest, Blocks.AIR.defaultBlockState(), 3);
        }
        h.assertTrue(oldWallTgtRes == InteractionResult.FAIL && oldWallCopyRes == InteractionResult.FAIL,
                "P2-03 Pass 5: monitor_target and Shift-Copy must FAIL when old unowned wall includes protected tile! tgt="
                        + oldWallTgtRes + " copy=" + oldWallCopyRes);
        for (int i = 0; i < unownedFive.size(); i++) {
            h.assertTrue(unownedFive.get(i).owner() == null,
                    "P2-03 Pass 5: Unowned tile " + i + " must remain unowned after rejected claim!");
        }

        // 4g. P2-02 Pass 6: Owned 6x1 North row x=6..11 (wall 5x1 at x=7..11 + protected 1x1 OVERVIEW master at x=6).
        // Detaching x=11 to Solo would recompute x=6..10 into a 5x1 wall, turning protected x=6 into a slave and wiping its config ->
        // MUST FAIL before any mutation so protected x=6 keeps 1x1 OVERVIEW!
        var ownedSix = new java.util.ArrayList<MatterMonitorBlockEntity>(6);
        for (int lx = 6; lx <= 11; lx++) {
            ownedSix.add(placeMonitor(h, new BlockPos(lx, 6, 12), Direction.NORTH, owner, false));
        }
        MatterMonitorBlockEntity protectedEnd = ownedSix.get(0); // x=6 (1x1 master)
        MatterMonitorBlockEntity detachEnd = ownedSix.get(5);    // x=11 (5x1 master of x=7..11)
        h.assertTrue(protectedEnd.isWallMaster() && protectedEnd.wallWidth() == 1
                        && detachEnd.isWallMaster() && detachEnd.wallWidth() == 5,
                "Expected 1x1 at x=6 and 5x1 at x=7..11, got w0=" + protectedEnd.wallWidth() + " w5=" + detachEnd.wallWidth());
        protectedEnd.configure(MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null);
        BlockPos absProtSix = h.absolutePos(new BlockPos(6, 6, 12));
        BlockPos absDetachEnd = h.absolutePos(new BlockPos(11, 6, 12));
        InteractionResult detachProtRes;
        try {
            // Put x=7..11 strictly inside [center-5, center+5) and x=6 strictly OUTSIDE!
            border.setCenter(absProtSix.getX() + 6.0, absProtSix.getZ() + 0.5);
            border.setSize(10.0);
            h.assertTrue(!level.mayInteract(owner, absProtSix) && level.mayInteract(owner, absDetachEnd),
                    "WorldBorder setup for 6x1 solo-detach test failed");
            owner.setPos(Vec3.atCenterOf(absDetachEnd));
            detachProtRes = ConfigurationCardInteractions.interact(owner, level, absDetachEnd, soloCard,
                    new BlockHitResult(Vec3.atCenterOf(absDetachEnd), Direction.NORTH, absDetachEnd, false));
        } finally {
            border.setCenter(origCenterX, origCenterZ);
            border.setSize(origSize);
        }
        h.assertTrue(detachProtRes == InteractionResult.FAIL
                        && detachEnd.wallLinked()
                        && detachEnd.wallWidth() == 5
                        && protectedEnd.isWallMaster()
                        && protectedEnd.wallWidth() == 1
                        && protectedEnd.displayMode() == MatterMonitorBlockEntity.DisplayMode.OVERVIEW,
                "P2-02 Pass 6: Solo-paste on x=11 that would merge protected x=6 into x=6..10 and wipe its config must FAIL! res="
                        + detachProtRes + " protMode=" + protectedEnd.displayMode() + " protW=" + protectedEnd.wallWidth());

        // 4h. P2-02 Pass 7: Solo -> Solo security switch on interactable Solo panel beside a protected PUBLIC neighbor master
        // must NOT trigger recomputeAround / premature refreshTelemetryNow() on the protected neighbor!
        BlockPos ssTankPos = new BlockPos(3, 6, 15);
        h.setBlock(ssTankPos, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.NORTH));
        var ssTank = h.getBlockEntity(ssTankPos, ChemicalTankBlockEntity.class);
        ssTank.placedBy(owner, ItemStack.EMPTY);
        var ssTankCap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(ssTankPos), Direction.UP);
        h.assertTrue(ssTankCap != null, "Solo-solo test tank cap missing");
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(ssTankCap.insert(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Solo-solo tank fill failed");
            tx.commit();
        }
        var ssProtected = placeMonitor(h, new BlockPos(3, 6, 14), Direction.NORTH, owner, false);
        var ssSolo = placeMonitor(h, new BlockPos(2, 6, 14), Direction.NORTH, owner, true);
        ssProtected.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.HIGH_ALERT, 50, 75,
                true, true, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of());
        h.assertTrue(ssProtected.alarmSignal() == 15, "Protected neighbor expected initial alarm 15");
        // Drain tank without refreshing ssProtected yet: if Solo->Solo security switch called recomputeAround,
        // ssProtected would prematurely refresh and drop alarmSignal from 15 to 0!
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(ssTankCap.extract(FluidResource.of(Fluids.WATER), 51_200, tx) == 51_200, "Solo-solo tank drain failed");
            tx.commit();
        }
        h.assertTrue(ssProtected.alarmSignal() == 15, "Protected neighbor cached alarm should still be 15 before tick");
        BlockPos absSsProt = h.absolutePos(new BlockPos(3, 6, 14));
        BlockPos absSsSolo = h.absolutePos(new BlockPos(2, 6, 14));
        var soloPrivateSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PRIVATE,
                false, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                null, null, Direction.UP, "");
        ItemStack soloPrivateCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        soloPrivateCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(soloPrivateSetup));
        InteractionResult ssRes;
        try {
            border.setCenter(absSsSolo.getX() - 4.0, absSsSolo.getZ() + 0.5);
            border.setSize(10.0);
            h.assertTrue(level.mayInteract(owner, absSsSolo) && !level.mayInteract(owner, absSsProt),
                    "WorldBorder setup for Solo->Solo security test failed");
            owner.setPos(Vec3.atCenterOf(absSsSolo));
            ssRes = ConfigurationCardInteractions.interact(owner, level, absSsSolo, soloPrivateCard,
                    new BlockHitResult(Vec3.atCenterOf(absSsSolo), Direction.NORTH, absSsSolo, false));
        } finally {
            border.setCenter(origCenterX, origCenterZ);
            border.setSize(origSize);
        }
        h.assertTrue(ssRes == InteractionResult.SUCCESS
                        && !ssSolo.wallLinked()
                        && ssSolo.securityMode() == SecurityMode.PRIVATE
                        && ssProtected.alarmSignal() == 15,
                "P2-02 Pass 7: Solo->Solo security switch must succeed without recomputing or refreshing protected neighbor! res="
                        + ssRes + " sec=" + ssSolo.securityMode() + " protAlarm=" + ssProtected.alarmSignal());

        // 5. P2-11 / P2-06 Pass 2: Corrupt security value preserves valid owner for owner-only break, rejects strangers & explosions!
        var stranger = h.makeMockPlayer(GameType.SURVIVAL);
        BlockPos corruptPos = new BlockPos(6, 4, 2);
        h.setBlock(corruptPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var corrupt = h.getBlockEntity(corruptPos, MatterMonitorBlockEntity.class);
        CompoundTag badNbt = new CompoundTag();
        badNbt.putInt("schema", 1);
        badNbt.putString("security", "corrupt_mode");
        badNbt.putString("custom_name", "Secret Vault");
        badNbt.putString("owner", owner.getUUID().toString());
        corrupt.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badNbt));
        h.assertTrue(corrupt.locked() && corrupt.securityMode() == SecurityMode.PRIVATE
                        && owner.getUUID().equals(corrupt.owner()),
                "P2-11/P2-06: Corrupt security tag must fail closed (locked=true, PRIVATE, preserving valid owner)");
        h.assertTrue(corrupt.canRemove(owner) && !corrupt.canRemove(stranger),
                "P2-06 Pass 2: Locked monitor with valid owner must block stranger break while allowing owner");
        BlockPos absCorrupt = h.absolutePos(corruptPos);
        h.assertTrue(MachineProtection.withstandsExplosion(level, absCorrupt),
                "P2-06 Pass 2: Locked monitor must withstand explosions");
        CompoundTag corruptUpdate = corrupt.getUpdateTag(level.registryAccess());
        h.assertTrue(corruptUpdate.getBooleanOr("locked", false) && !corruptUpdate.contains("cn"),
                "P2-11: Locked monitor must never expose customName in update tag");
        TagValueOutput savedOut = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        corrupt.saveWithoutMetadata(savedOut);
        CompoundTag savedTag = savedOut.buildResult();
        h.assertTrue("corrupt_mode".equals(savedTag.getStringOr("security", ""))
                        && "Secret Vault".equals(savedTag.getStringOr("custom_name", "")),
                "P2-11: Locked monitor must preserve original raw NBT unchanged on save: " + savedTag);
        owner.setPos(Vec3.atCenterOf(absCorrupt));
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, absCorrupt, soloCard,
                        new BlockHitResult(Vec3.atCenterOf(absCorrupt), Direction.NORTH, absCorrupt, false)) == InteractionResult.FAIL,
                "P2-11: Configuration Card must reject locked monitor");

        // 5b. P2-06 Pass 2: Locked monitor with corrupt/unparseable owner (schema 91) blocks ALL non-operator breaks & explosions!
        BlockPos corruptNoOwnerPos = new BlockPos(7, 4, 2);
        h.setBlock(corruptNoOwnerPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.NORTH));
        var corruptNoOwner = h.getBlockEntity(corruptNoOwnerPos, MatterMonitorBlockEntity.class);
        CompoundTag badSchemaNbt = new CompoundTag();
        badSchemaNbt.putInt("schema", 91);
        badSchemaNbt.putString("owner", "not-a-uuid");
        corruptNoOwner.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), badSchemaNbt));
        h.assertTrue(corruptNoOwner.locked() && corruptNoOwner.owner() == null
                        && !corruptNoOwner.canRemove(stranger) && !corruptNoOwner.canRemove(owner)
                        && MachineProtection.withstandsExplosion(level, h.absolutePos(corruptNoOwnerPos)),
                "P2-06 Pass 2: Locked monitor without parseable owner must block non-operator removal & explosions!");
        h.succeed();
    }
}
