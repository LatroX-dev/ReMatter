package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.content.MatterMonitorOptions.AccentTheme;
import dev.latrox.rematter.content.MatterMonitorOptions.GraphScale;
import dev.latrox.rematter.content.MatterMonitorOptions.GraphWindow;
import dev.latrox.rematter.content.MatterMonitorOptions.ListSort;
import dev.latrox.rematter.content.MatterMonitorOptions.RedstoneAlertRule;
import dev.latrox.rematter.content.MatterMonitorOptions.TextDensity;
import dev.latrox.rematter.content.MatterMonitorOptions.ValueFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

/**
 * Live server GameTests for ReMatter Rev 7 Matter Monitor upgrades:
 * conflict-free monitor placement onto existing monitors without Sneak, co-planar facing inheritance,
 * Solo preservation, custom WxH grid size partitioning & Configuration Card round-trip,
 * Ore-Gen graph toggle/window, ListSort/maxListRows, Lock In-World Cycle, and Redstone Alert Rules.
 */
@EventBusSubscriber(modid = "rematter")
public final class Rev7MonitorGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.ofEntries(
            Map.entry("rev7_monitor_placement_without_sneak_and_cycle_lock", Rev7MonitorGameTests::placementWithoutSneakAndCycleLock),
            Map.entry("rev7_monitor_custom_grid_size_and_card_paste", Rev7MonitorGameTests::customGridSizeAndCardPaste),
            Map.entry("rev7_monitor_graph_sort_redstone_rules_and_privacy", Rev7MonitorGameTests::graphSortRedstoneRulesAndPrivacy));

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent
    public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent
    public static void tests(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(id("rev7_monitor_environment"));
        TESTS.forEach((name, test) -> event.registerTest(id(name), new FunctionGameTestInstance(
                ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                new TestData<>(env, id("empty"), 160, 0, true, Rotation.NONE, false, 1, 1, true, 2))));
    }

    private static MatterMonitorBlockEntity placeMonitor(GameTestHelper h, BlockPos relPos, Direction facing, Player owner, boolean solo) {
        h.setBlock(relPos, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, facing));
        var m = h.getBlockEntity(relPos, MatterMonitorBlockEntity.class);
        boolean prev = owner.isShiftKeyDown();
        owner.setShiftKeyDown(solo);
        try {
            m.placedBy(owner, ItemStack.EMPTY);
        } finally {
            owner.setShiftKeyDown(prev);
        }
        if (!solo) {
            MatterMonitorWall.recomputeAround(h.getLevel(), h.absolutePos(relPos), facing);
        }
        return m;
    }

    private static void placementWithoutSneakAndCycleLock(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var player = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Place base linked NORTH monitor at (3, 2, 3), then right-click its WEST (wallRight for NORTH) face
        // while holding a Matter Monitor item WITHOUT Sneak -> must NOT open GUI, must place linked NORTH monitor at (2, 2, 3)!
        BlockPos baseRel = new BlockPos(3, 2, 3);
        BlockPos rightRel = new BlockPos(2, 2, 3); // wallRight(NORTH) = WEST (-X)
        BlockPos topRel = new BlockPos(3, 3, 3);
        placeMonitor(h, baseRel, Direction.NORTH, player, false);

        ItemStack stack = new ItemStack(ModContent.MATTER_MONITOR_ITEM.get(), 8);
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        player.setShiftKeyDown(false);
        // Simulate standing sideways (facing EAST) while clicking WEST face of NORTH monitor -> must inherit NORTH facing!
        player.setYRot(-90.0F);
        BlockPos baseAbs = h.absolutePos(baseRel);
        BlockHitResult hitWest = new BlockHitResult(Vec3.atCenterOf(baseAbs), Direction.WEST, baseAbs, false);
        InteractionResult useRes = level.getBlockState(baseAbs).useItemOn(stack, level, player, InteractionHand.MAIN_HAND, hitWest);
        h.assertTrue(useRes == InteractionResult.PASS,
                "Holding Matter Monitor on existing Matter Monitor must return PASS to skip GUI and place directly; got " + useRes);
        InteractionResult placeRes = stack.useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hitWest));
        h.assertTrue(placeRes.consumesAction(), "Expected BlockItem.useOn to place adjacent monitor");
        var placedState = h.getBlockState(rightRel);
        h.assertTrue(placedState.getBlock() instanceof MatterMonitorBlock
                        && placedState.getValue(MatterMonitorBlock.FACING) == Direction.NORTH,
                "Placed monitor on co-planar edge must inherit NORTH facing, got " + placedState);
        var placedBe = h.getBlockEntity(rightRel, MatterMonitorBlockEntity.class);
        var baseBe = h.getBlockEntity(baseRel, MatterMonitorBlockEntity.class);
        h.assertTrue(placedBe.wallLinked() && baseBe.wallLinked(), "Normal right-click placement must stay wallLinked=true");
        var wallMaster = baseBe.findLoadedWallMaster();
        h.assertTrue(wallMaster != null && wallMaster.wallWidth() == 2 && wallMaster.wallHeight() == 1,
                "Expected seamless 2x1 wall after no-sneak placement, got "
                        + (wallMaster == null ? "null" : wallMaster.wallWidth() + "x" + wallMaster.wallHeight()));

        // 2. Sneak + Place on TOP face of existing monitor still places an independent Solo 1x1 panel!
        player.setShiftKeyDown(true);
        BlockHitResult hitTop = new BlockHitResult(Vec3.atCenterOf(baseAbs), Direction.UP, baseAbs, false);
        InteractionResult soloPlace = stack.useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hitTop));
        h.assertTrue(soloPlace.consumesAction(), "Expected Sneak+Place on top of monitor to succeed");
        var soloBe = h.getBlockEntity(topRel, MatterMonitorBlockEntity.class);
        h.assertTrue(!soloBe.wallLinked() && soloBe.wallWidth() == 1 && soloBe.wallHeight() == 1,
                "Sneak+Place must still produce an independent Solo 1x1 monitor");

        // 3. Normal right-click onto a Solo monitor places a linked neighbor WITHOUT overwriting the Solo monitor's status!
        BlockPos nextToSoloRel = new BlockPos(2, 3, 3);
        BlockPos topAbs = h.absolutePos(topRel);
        player.setShiftKeyDown(false);
        BlockHitResult hitSoloWest = new BlockHitResult(Vec3.atCenterOf(topAbs), Direction.WEST, topAbs, false);
        h.assertTrue(level.getBlockState(topAbs).useItemOn(stack, level, player, InteractionHand.MAIN_HAND, hitSoloWest) == InteractionResult.PASS,
                "Monitor-on-Solo must also pass directly to placement");
        h.assertTrue(stack.useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hitSoloWest)).consumesAction(),
                "Expected placing onto Solo monitor to succeed");
        var nextToSoloBe = h.getBlockEntity(nextToSoloRel, MatterMonitorBlockEntity.class);
        h.assertTrue(!soloBe.wallLinked() && soloBe.wallWidth() == 1 && soloBe.wallHeight() == 1,
                "Existing Solo monitor must remain Solo 1x1 when a linked monitor is placed beside it");
        h.assertTrue(nextToSoloBe.wallLinked(), "Newly placed no-sneak monitor beside Solo must start wallLinked=true");

        // 4. Lock In-World Cycle protects configured monitor against accidental Sneak+Right-Click with empty hand
        BlockPos lockRel = new BlockPos(6, 2, 3);
        var lockBe = placeMonitor(h, lockRel, Direction.NORTH, player, true);
        lockBe.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withLockInWorldCycle(true));
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setShiftKeyDown(true);
        BlockPos lockAbs = h.absolutePos(lockRel);
        BlockHitResult hitLock = new BlockHitResult(Vec3.atCenterOf(lockAbs), Direction.NORTH, lockAbs, false);
        level.getBlockState(lockAbs).useWithoutItem(level, player, hitLock);
        h.assertTrue(lockBe.displayMode() == MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY,
                "lockInWorldCycle=true must prevent Sneak+Right-Click mode cycling");
        // Unlocking restores normal cycling
        lockBe.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withLockInWorldCycle(false));
        // Note: mock player isn't ServerPlayer, so verify direct mode check + NBT preservation of lock flag
        TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        lockBe.configure(MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withLockInWorldCycle(true));
        lockBe.saveWithoutMetadata(out);
        lockBe.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        h.assertTrue(lockBe.options().lockInWorldCycle(), "lockInWorldCycle must persist across NBT reload");

        h.succeed();
    }

    private static void customGridSizeAndCardPaste(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // Build a 5x2 linked wall facing NORTH (wallRight = WEST -> x decreases from 6 down to 2)
        // worldCol(NORTH): x * (-1), so col min is x=6, col max is x=2!
        for (int dx = 0; dx < 5; dx++) {
            for (int dy = 0; dy < 2; dy++) {
                placeMonitor(h, new BlockPos(6 - dx, 2 + dy, 4), Direction.NORTH, owner, false);
            }
        }
        var masterA = h.getBlockEntity(new BlockPos(6, 2, 4), MatterMonitorBlockEntity.class);
        h.assertTrue(masterA.isWallMaster() && masterA.wallWidth() == 5 && masterA.wallHeight() == 2,
                "Expected initial Auto wall 5x2, got " + masterA.wallWidth() + "x" + masterA.wallHeight());

        // Set explicit Grid Size 2x2 on masterA -> splits cleanly into 2x2 [x=6..5] and 3x2 [x=4..2]!
        masterA.configure(masterA.displayMode(), null, masterA.thresholdMode(), 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withGrid(2, 2));
        var masterB = h.getBlockEntity(new BlockPos(4, 2, 4), MatterMonitorBlockEntity.class);
        h.assertTrue(masterA.isWallMaster() && masterA.wallWidth() == 2 && masterA.wallHeight() == 2,
                "Expected Wall A resized to 2x2, got " + masterA.wallWidth() + "x" + masterA.wallHeight());
        h.assertTrue(masterB.isWallMaster() && masterB.wallWidth() == 3 && masterB.wallHeight() == 2,
                "Expected remaining Wall B auto-partitioned as 3x2, got " + masterB.wallWidth() + "x" + masterB.wallHeight());

        // Place a new Auto panel to the LEFT (x=7, col < Wall A) and ABOVE (y=4) -> Wall A MUST stay 2x2 untouched!
        placeMonitor(h, new BlockPos(7, 2, 4), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(6, 4, 4), Direction.NORTH, owner, false);
        var leftPanel = h.getBlockEntity(new BlockPos(7, 2, 4), MatterMonitorBlockEntity.class);
        var abovePanel = h.getBlockEntity(new BlockPos(6, 4, 4), MatterMonitorBlockEntity.class);
        h.assertTrue(masterA.isWallMaster() && masterA.wallWidth() == 2 && masterA.wallHeight() == 2,
                "New Auto panels to left/above must NEVER steal tiles from fixed 2x2 Wall A");
        h.assertTrue(leftPanel.isWallMaster() && leftPanel.wallWidth() == 1 && leftPanel.wallHeight() == 1,
                "Left Auto panel must stay separate 1x1");
        h.assertTrue(abovePanel.isWallMaster() && abovePanel.wallWidth() == 1 && abovePanel.wallHeight() == 1,
                "Above Auto panel must stay separate 1x1");

        // Configuration Card copy & paste preserves ALL Rev 7 options including custom Grid 2x2, Ore-Gen Graph, RedstoneRule, AlertPulse!
        var richOpts = new MatterMonitorOptions(
                false, AccentTheme.CYAN, ValueFormat.AMOUNT_ONLY, false, TextDensity.COMPACT,
                false, GraphScale.AUTO_ZOOM, GraphWindow.FAST,
                2, 2, true, ListSort.LOWEST, 4, RedstoneAlertRule.CRIT_ONLY, true);
        masterA.configure(MatterMonitorBlockEntity.DisplayMode.OVERVIEW, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 40, 20, false, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(), richOpts);

        ItemStack card = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        owner.setItemInHand(InteractionHand.MAIN_HAND, card);
        owner.setShiftKeyDown(true);
        BlockPos aAbs = h.absolutePos(new BlockPos(6, 2, 4));
        owner.setPos(Vec3.atCenterOf(aAbs));
        BlockHitResult aHit = new BlockHitResult(Vec3.atCenterOf(aAbs), Direction.NORTH, aAbs, false);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, aAbs, card, aHit) == InteractionResult.SUCCESS,
                "Expected Shift+Right-Click card copy from Wall A to succeed");
        var copiedSetup = card.get(ConfigurationCardData.TYPE.get()).matterMonitorSetup().orElseThrow();
        h.assertTrue(copiedSetup.options().equals(richOpts), "Copied card must hold exact Rev 7 options");

        // Paste onto Wall B (currently 3x2 Auto) -> Wall B shrinks to 2x2 [x=4..3], col x=2 detaches as 1x2!
        owner.setShiftKeyDown(false);
        BlockPos bAbs = h.absolutePos(new BlockPos(4, 2, 4));
        BlockHitResult bHit = new BlockHitResult(Vec3.atCenterOf(bAbs), Direction.NORTH, bAbs, false);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, bAbs, card, bHit) == InteractionResult.SUCCESS,
                "Expected card paste onto Wall B to succeed");
        var col2Panel = h.getBlockEntity(new BlockPos(2, 2, 4), MatterMonitorBlockEntity.class);
        h.assertTrue(masterB.isWallMaster() && masterB.wallWidth() == 2 && masterB.wallHeight() == 2,
                "Pasting 2x2 card onto 3x2 Wall B must resize Wall B to 2x2, got " + masterB.wallWidth() + "x" + masterB.wallHeight());
        h.assertTrue(col2Panel.isWallMaster() && col2Panel.wallWidth() == 1 && col2Panel.wallHeight() == 2,
                "Detached column of Wall B must cleanly become 1x2");
        h.assertTrue(masterB.options().equals(richOpts), "Pasted Wall B must receive exact Rev 7 options");

        // NBT save & reload preserves all Rev 7 options
        TagValueOutput out = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        masterB.saveWithoutMetadata(out);
        masterB.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), out.buildResult()));
        h.assertTrue(masterB.options().equals(richOpts), "All Rev 7 options must survive NBT save/reload");

        // P2-1 regression: Auto card pasted onto fixed 1x1 anchor B right of fixed 2x1 anchor A (with Auto C right of B):
        // A absorbs B -> finalMaster becomes A -> A MUST keep its 2x1 grid (never wiped to Auto or swallowing C!).
        // NORTH facing: wallRight is -X, so A=(6,6,4), B=(5,6,4), C=(4,6,4).
        var fixA = placeMonitor(h, new BlockPos(6, 6, 4), Direction.NORTH, owner, false);
        var fixB = placeMonitor(h, new BlockPos(5, 6, 4), Direction.NORTH, owner, false);
        var autoC = placeMonitor(h, new BlockPos(4, 6, 4), Direction.NORTH, owner, false);
        fixA.configure(fixA.displayMode(), null, MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(), MatterMonitorOptions.DEFAULT.withGrid(2, 1));
        fixB.configure(fixB.displayMode(), null, MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(), MatterMonitorOptions.DEFAULT.withGrid(1, 1));
        h.assertTrue(fixA.wallWidth() == 1 && fixB.wallWidth() == 1 && autoC.wallWidth() == 1,
                "Expected A(1x1 capped by B), B(1x1 fixed), C(1x1 auto) before paste");
        ItemStack autoCard = new ItemStack(ModContent.CONFIGURATION_CARD.get());
        autoCard.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromMatterMonitor(
                new ConfigurationCardData.MatterMonitorSetup(
                        MatterMonitorBlockEntity.DisplayMode.NETWORK_ENERGY, null,
                        MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, SecurityMode.PUBLIC,
                        true, true, false, MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                        null, null, Direction.UP, "", MatterMonitorOptions.DEFAULT)));
        BlockPos bFixAbs = h.absolutePos(new BlockPos(5, 6, 4));
        owner.setPos(Vec3.atCenterOf(bFixAbs));
        owner.setShiftKeyDown(false);
        owner.setItemInHand(InteractionHand.MAIN_HAND, autoCard);
        h.assertTrue(ConfigurationCardInteractions.interact(owner, level, bFixAbs, autoCard,
                new BlockHitResult(Vec3.atCenterOf(bFixAbs), Direction.NORTH, bFixAbs, false)) == InteractionResult.SUCCESS,
                "Expected Auto card paste onto fixed B to succeed");
        h.assertTrue(fixA.isWallMaster() && fixA.wallWidth() == 2 && fixA.wallHeight() == 1,
                "A must absorb B to form 2x1 wall");
        h.assertTrue(fixA.options().gridWidth() == 2 && fixA.options().gridHeight() == 1,
                "P2-1: A must preserve its fixed 2x1 grid after absorbing B (not wiped to Auto)");
        h.assertTrue(autoC.isWallMaster() && autoC.wallWidth() == 1,
                "P2-1: C must stay separate 1x1 because A kept its 2x1 grid");
        // Verify subsequent recomputeAround still keeps A=2x1 and C=1x1
        MatterMonitorWall.recomputeAround(level, h.absolutePos(new BlockPos(6, 6, 4)), Direction.NORTH);
        h.assertTrue(fixA.wallWidth() == 2 && autoC.wallWidth() == 1,
                "P2-1: Reload/recompute must keep A=2x1 and C=1x1");

        // P1 regression: Oversized >64-node row (100 panels) resizing via slave 54 of master 50 — preview MUST cover
        // the exact same recomputed range as recomputeAround(master=50) including col 15..19!
        int baseX = 7200 * 16;
        int baseZ = 6300 * 16 + 8;
        for (int cx = 7200; cx <= 7207; cx++) {
            level.getChunk(cx, 6300);
        }
        // SOUTH facing: wallRight = EAST (+X), so worldCol == x! Place cols 0..99 at baseX + 0..99.
        for (int col = 0; col < 100; col++) {
            BlockPos p = new BlockPos(baseX + col, 64, baseZ);
            level.setBlock(p, ModContent.MATTER_MONITOR.get().defaultBlockState().setValue(MatterMonitorBlock.FACING, Direction.SOUTH), 18);
            var m = (MatterMonitorBlockEntity) level.getBlockEntity(p);
            m.placedBy(owner, ItemStack.EMPTY);
        }
        // Partition once from col 50 so 50..54 forms a 5x1 wall with master=50 and slave=54
        BlockPos pos50 = new BlockPos(baseX + 50, 64, baseZ);
        BlockPos pos54 = new BlockPos(baseX + 54, 64, baseZ);
        MatterMonitorWall.recomputeAround(level, pos50, Direction.SOUTH);
        var mon50 = (MatterMonitorBlockEntity) level.getBlockEntity(pos50);
        var mon54 = (MatterMonitorBlockEntity) level.getBlockEntity(pos54);
        h.assertTrue(mon50 != null && mon54 != null && mon50.isWallMaster() && mon54.findLoadedWallMaster() == mon50,
                "Expected bucket-aligned master 50 and slave 54");
        var preview = MatterMonitorWall.previewWallAfterPaste(
                level, mon54, mon50, true, owner.getUUID(), SecurityMode.PUBLIC, false, 2, 1, true);
        var affectedSet = java.util.Set.copyOf(preview.affectedComponent());
        for (int col = 15; col <= 84; col++) {
            BlockPos check = new BlockPos(baseX + col, 64, baseZ);
            h.assertTrue(affectedSet.contains(check),
                    "P1: previewWallAfterPaste via slave 54 must include col " + col + " (same origin 50 as real mutation)");
        }

        h.succeed();
    }

    private static void graphSortRedstoneRulesAndPrivacy(GameTestHelper h) {
        ServerLevel level = h.getLevel();
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. 2x2 Tank monitor testing showGraph toggle in getUpdateTag + RedstoneAlertRule (WARN_AND_CRIT, CRIT_ONLY, INVERTED) + PRIVATE gate
        BlockPos tankRel = new BlockPos(3, 2, 5);
        h.setBlock(tankRel, ModContent.PRESSURIZED_TANKS.get(PressurizedTankTier.BASIC).get()
                .defaultBlockState().setValue(ChemicalTankBlock.FACING, Direction.SOUTH));
        var tank = h.getBlockEntity(tankRel, ChemicalTankBlockEntity.class);
        tank.placedBy(owner, ItemStack.EMPTY);
        var cap = level.getCapability(Capabilities.Fluid.BLOCK, h.absolutePos(tankRel), Direction.UP);
        // Basic tank cap = 64,000 mB -> fill 50% (32,000 mB): with LOW_ALERT warn=60 crit=25 -> WARN!
        try (var tx = Transaction.openRoot()) {
            h.assertTrue(cap != null && cap.insert(FluidResource.of(Fluids.WATER), 32_000, tx) == 32_000, "Tank 50% fill failed");
            tx.commit();
        }
        placeMonitor(h, new BlockPos(3, 2, 4), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(2, 2, 4), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(3, 3, 4), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(2, 3, 4), Direction.NORTH, owner, false);
        var mon = h.getBlockEntity(new BlockPos(3, 2, 4), MatterMonitorBlockEntity.class);
        h.assertTrue(mon.isWallMaster() && mon.wallWidth() == 2 && mon.wallHeight() == 2, "Expected 2x2 tank monitor");

        // WARN_AND_CRIT at 50% (LOW warn=60, crit=25 -> WARN): signal == 7, and showGraph=true syncs "hist"
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 60, 25, true, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withShowGraph(true).withRedstoneRule(RedstoneAlertRule.WARN_AND_CRIT));
        h.assertTrue(mon.alarmSignal() == 7, "WARN_AND_CRIT at WARN expected 7, got " + mon.alarmSignal());
        CompoundTag syncWithGraph = mon.getUpdateTag(level.registryAccess());
        h.assertTrue(syncWithGraph.contains("hist"), "showGraph=true on 2x2 wall must sync Ore-Gen history in getUpdateTag");

        // showGraph=false hides "hist" from sync tag while preserving server history when turned back ON
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 60, 25, true, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withShowGraph(false).withRedstoneRule(RedstoneAlertRule.CRIT_ONLY));
        h.assertTrue(mon.alarmSignal() == 0, "CRIT_ONLY at WARN must emit 0, got " + mon.alarmSignal());
        h.assertTrue(!mon.getUpdateTag(level.registryAccess()).contains("hist"),
                "showGraph=false must omit history from client update tag");

        // INVERTED at WARN -> 8; at GOOD (warn=40, crit=20 -> 50% is GOOD) -> 15; at CRIT (warn=80, crit=60 -> 50% is CRIT) -> 0
        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 60, 25, true, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withShowGraph(true).withRedstoneRule(RedstoneAlertRule.INVERTED));
        h.assertTrue(mon.alarmSignal() == 8, "INVERTED at WARN expected 8, got " + mon.alarmSignal());
        h.assertTrue(mon.getUpdateTag(level.registryAccess()).contains("hist"),
                "Toggling showGraph back ON must immediately restore synced history");

        mon.configure(MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL, null,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT, 40, 20, true, true,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, List.of(),
                MatterMonitorOptions.DEFAULT.withRedstoneRule(RedstoneAlertRule.INVERTED));
        h.assertTrue(mon.alarmSignal() == 15, "INVERTED at GOOD on PUBLIC monitor expected 15, got " + mon.alarmSignal());

        // Switching to PRIVATE must ALWAYS force alarmSignal == 0 even under INVERTED fail-safe!
        h.assertTrue(mon.setSecurityMode(owner, SecurityMode.PRIVATE), "Expected security switch to PRIVATE");
        h.assertTrue(mon.alarmSignal() == 0, "PRIVATE monitor must NEVER emit Redstone even with INVERTED rule");
        h.assertTrue(!mon.getUpdateTag(level.registryAccess()).contains("hist"),
                "PRIVATE monitor must never leak history or options in getUpdateTag");

        // 2. Multi-panel Watchlist ListSort (LOWEST / NAME) + maxListRows=3
        BlockPos driveRel = new BlockPos(7, 2, 5);
        h.setBlock(driveRel, ModContent.MACHINES.get(MachineKind.DRIVE).get().defaultBlockState()
                .setValue(MachineBlock.FACING, Direction.SOUTH));
        var drive = h.getBlockEntity(driveRel, MachineBlockEntity.class);
        drive.placedBy(owner, ItemStack.EMPTY);
        drive.setItem(MachineCellAccess.slotForBay(MachineKind.DRIVE, 0), new ItemStack(ModContent.MATTER_CELL_4M.get()));
        SubstanceKey iron = new SubstanceKey(SubstanceId.parse("rematter:iron"), Phase.SOLID);
        SubstanceKey copper = new SubstanceKey(SubstanceId.parse("rematter:copper"), Phase.SOLID);
        SubstanceKey gold = new SubstanceKey(SubstanceId.parse("rematter:gold"), Phase.SOLID);
        SubstanceKey water = new SubstanceKey(SubstanceId.parse("rematter:water"), Phase.LIQUID);
        var driveInv = drive.matterNetwork(true).inventory();
        h.assertTrue(driveInv != null && driveInv.apply(Map.of(), Map.of(iron, 4_000L, copper, 500L, gold, 2_000L, water, 100L)),
                "Failed to seed drive inventory for ListSort test");

        placeMonitor(h, new BlockPos(7, 2, 4), Direction.NORTH, owner, false);
        placeMonitor(h, new BlockPos(6, 2, 4), Direction.NORTH, owner, false);
        var listMon = h.getBlockEntity(new BlockPos(7, 2, 4), MatterMonitorBlockEntity.class);
        List<SubstanceKey> watch = List.of(iron, copper, gold, water);

        listMon.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, watch,
                MatterMonitorOptions.DEFAULT.withListSort(ListSort.LOWEST).withMaxListRows(3));
        h.assertTrue(listMon.wallRows().size() == 3, "maxListRows=3 expected 3 rows, got " + listMon.wallRows().size());
        h.assertTrue(listMon.wallRows().get(0).label().startsWith("WATER"),
                "ListSort.LOWEST must put lowest stock (WATER 100) first, got " + listMon.wallRows().get(0).label());

        listMon.configure(MatterMonitorBlockEntity.DisplayMode.SUBSTANCE, null,
                MatterMonitorBlockEntity.ThresholdMode.OFF, 30, 10, true, false,
                MatterMonitorBlockEntity.StorageFilter.AUTO, 0, watch,
                MatterMonitorOptions.DEFAULT.withListSort(ListSort.NAME).withMaxListRows(3));
        h.assertTrue(listMon.wallRows().get(0).label().startsWith("COPPER"),
                "ListSort.NAME must put COPPER first alphabetically, got " + listMon.wallRows().get(0).label());

        h.succeed();
    }
}
