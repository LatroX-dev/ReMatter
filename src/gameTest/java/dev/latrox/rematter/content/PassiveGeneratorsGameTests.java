package dev.latrox.rematter.content;

import dev.latrox.rematter.content.generation.PassiveGenerators;
import dev.latrox.rematter.energy.EnergyCubeBlockEntity;
import dev.latrox.rematter.energy.EnergyCubeTier;
import dev.latrox.rematter.network.MachineActionPayload;
import dev.latrox.rematter.primal.PrimalContent;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.gamerules.GameRuleMap;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

/** Runtime GameTests for passive generators and reactor PULSE: exact FE balance, sky/slab/stacking, all facings, atomic rollback, protection, real drops, and PULSE mode switch. */
@EventBusSubscriber(modid = "rematter")
public final class PassiveGeneratorsGameTests {
    private static final Map<String, Consumer<GameTestHelper>> TESTS = Map.of(
            "passive_thermal_balance_pulse_and_card", PassiveGeneratorsGameTests::thermalBalancePulseAndCard,
            "passive_fair_share_push_two_large_sinks", PassiveGeneratorsGameTests::fairSharePushTwoLargeSinks,
            "passive_solar_sky_glass_slab_and_stacking", PassiveGeneratorsGameTests::solarSkyGlassSlabAndStacking,
            "passive_wind_all_facings_spacing_and_collision", PassiveGeneratorsGameTests::windAllFacingsSpacingAndCollision,
            "passive_orphan_mutation_and_rollback", PassiveGeneratorsGameTests::orphanMutationAndRollback,
            "passive_strict_orphan_and_reload_preservation", PassiveGeneratorsGameTests::strictOrphanAndReloadPreservation,
            "passive_resonance_protection_drops_and_wrench", PassiveGeneratorsGameTests::resonanceProtectionDropsAndWrench,
            "energy_reactor_pulse_single_batch_and_mode_switch", PassiveGeneratorsGameTests::energyReactorPulseSingleBatchAndModeSwitch);

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("rematter_tests", path);
    }

    @SubscribeEvent public static void functions(net.neoforged.neoforge.registries.RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, helper -> TESTS.forEach((name, test) -> helper.register(id(name), test)));
    }

    @SubscribeEvent public static void tests(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(id("passive_generators_environment"));
        var isolatedEnv = event.registerEnvironment(
                id("passive_strict_audit_environment"),
                new TestEnvironmentDefinition.SetGameRules(new GameRuleMap.Builder().set(GameRules.RANDOM_TICK_SPEED, 0).build()));
        TESTS.forEach((name, test) -> {
            var env = "passive_strict_orphan_and_reload_preservation".equals(name) ? isolatedEnv : environment;
            event.registerTest(id(name), new FunctionGameTestInstance(
                    ResourceKey.create(Registries.TEST_FUNCTION, id(name)),
                    new TestData<>(env, id("empty"), 200, 0, true, Rotation.NONE, false, 1, 1, true, 2)));
        });
    }

    private static MachineBlockEntity placeMachine(GameTestHelper h, BlockPos pos, MachineKind kind, Direction facing, Player owner) {
        h.setBlock(pos, ModContent.MACHINES.get(kind).get().defaultBlockState().setValue(MachineBlock.FACING, facing));
        var be = h.getBlockEntity(pos, MachineBlockEntity.class);
        be.placedBy(owner, ItemStack.EMPTY);
        return be;
    }

    private static void thermalBalancePulseAndCard(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(4, 4, 4);
        h.setBlock(pos.below(), Blocks.LAVA.defaultBlockState());
        h.setBlock(pos.above(), Blocks.BLUE_ICE.defaultBlockState());
        var gen = placeMachine(h, pos, MachineKind.THERMAL_GRADIENT_GENERATOR, Direction.NORTH, owner);

        // Verify Thermal Gradient Generator blocks direct Lava light through its core onto the cold side.
        h.assertTrue(h.getBlockState(pos).getLightDampening() == 15, "Thermal exchanger must shield light from below");

        // Measure exact delta over 5 consecutive real server ticks (5 * 192 FE/t = 960 FE).
        h.runAfterDelay(1, () -> {
            long baseline = gen.energy().getAmountAsLong();
            h.runAfterDelay(5, () -> {
                long afterFive = gen.energy().getAmountAsLong();
                long delta = afterFive - baseline;
                h.assertTrue(delta == 192L * 5,
                        "Expected exact 5-tick balance of 960 FE (5 * 192), got " + delta);

                // Pasting a Configuration Card must NEVER trigger an extra FE generation tick.
                var setup = new ConfigurationCardData.MachineSetup(
                        MachineKind.THERMAL_GRADIENT_GENERATOR,
                        PortSides.pack(gen::portMode),
                        RedstoneMode.IGNORED, true, false, false, false, "",
                        MachineSettings.DEFAULT, gen.soundLevel(), null, false, false, gen.leachingMode());
                h.assertTrue(gen.applyCopiedSetup(owner, setup), "Config card paste should succeed");
                h.assertTrue(gen.energy().getAmountAsLong() == afterFive,
                        "Config card paste must not produce extra FE: before=" + afterFive + ", after=" + gen.energy().getAmountAsLong());

                // PULSE mode must consume the rising edge after one productive tick and pause again.
                gen.setRedstoneMode(RedstoneMode.PULSE);
                long pulseStart = gen.energy().getAmountAsLong();
                h.setBlock(pos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                h.runAfterDelay(4, () -> {
                    long gained = gen.energy().getAmountAsLong() - pulseStart;
                    h.assertTrue(gained == 192L, "Expected exactly 1 PULSE tick (192 FE), gained " + gained);
                    h.assertTrue("redstone_paused".equals(gen.work().status),
                            "Expected redstone_paused after pulse, got " + gen.work().status);
                    h.succeed();
                });
            });
        });
    }

    private static void fairSharePushTwoLargeSinks(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(4, 4, 4);
        h.setBlock(pos.below(), Blocks.LAVA.defaultBlockState());
        h.setBlock(pos.above(), Blocks.BLUE_ICE.defaultBlockState());
        var gen = placeMachine(h, pos, MachineKind.THERMAL_GRADIENT_GENERATOR, Direction.NORTH, owner);
        // Pre-fill buffer so push runs at full 2048 FE/t rate across both open sides (east + west).
        gen.energy().set(50_000);

        h.setBlock(pos.east(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState());
        var eastCube = h.getBlockEntity(pos.east(), EnergyCubeBlockEntity.class);
        eastCube.placedBy(owner);

        h.setBlock(pos.west(), ModContent.ENERGY_CUBES.get(EnergyCubeTier.BASIC).get().defaultBlockState());
        var westCube = h.getBlockEntity(pos.west(), EnergyCubeBlockEntity.class);
        westCube.placedBy(owner);

        h.runAfterDelay(6, () -> {
            long e = eastCube.energy();
            long w = westCube.energy();
            h.assertTrue(e >= 4_000L && w >= 4_000L, "Both large sinks must receive substantial FE without starvation: E=" + e + " W=" + w);
            h.assertTrue(Math.abs(e - w) <= 2L, "Expected balanced 50/50 split between two huge sinks, got E=" + e + " W=" + w);
            h.succeed();
        });
    }

    private static void solarSkyGlassSlabAndStacking(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(4, 3, 4);
        var clockOpt = h.getLevel().dimensionType().defaultClock();
        long savedClock = clockOpt.map(c -> h.getLevel().clockManager().getTotalTicks(c)).orElse(0L);
        try {
            clockOpt.ifPresent(c -> h.getLevel().clockManager().setTotalTicks(c, 6000L));
            placeMachine(h, pos, MachineKind.PHOTOVOLTAIC_GENERATOR, Direction.NORTH, owner);

            // 1. Open sunlit noon -> 192 FE/t
            var clearEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.PHOTOVOLTAIC_GENERATOR);
            h.assertTrue(clearEval.rate() == PassiveGenerators.SOLAR_PEAK, "Expected 192 FE/t under open sky, got " + clearEval.rate());

            // 2. Clear glass directly above -> still 192 FE/t
            h.setBlock(pos.above(), Blocks.GLASS.defaultBlockState());
            var glassEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.PHOTOVOLTAIC_GENERATOR);
            h.assertTrue(glassEval.rate() == PassiveGenerators.SOLAR_PEAK, "Clear glass must allow full solar output, got " + glassEval.rate());

            // 3. Bottom stone slab directly above -> blocked (0 FE/t)
            h.setBlock(pos.above(), Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.BOTTOM));
            var slabEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.PHOTOVOLTAIC_GENERATOR);
            h.assertTrue(slabEval.rate() == 0 && "requires_open_sky".equals(slabEval.status()),
                    "Bottom stone slab directly above must shade solar panel, got " + slabEval);

            // 4. Stacked Photovoltaic Collector directly above -> lower panel shaded (0 FE/t)
            h.setBlock(pos.above(), ModContent.MACHINES.get(MachineKind.PHOTOVOLTAIC_GENERATOR).get().defaultBlockState());
            var stackedEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.PHOTOVOLTAIC_GENERATOR);
            h.assertTrue(stackedEval.rate() == 0 && "requires_open_sky".equals(stackedEval.status()),
                    "Stacked Photovoltaic Collector must shade lower collector, got " + stackedEval);

            // 5. Remove obstruction and check midnight -> 0 FE/t (requires_daylight)
            h.setBlock(pos.above(), Blocks.AIR.defaultBlockState());
            clockOpt.ifPresent(c -> h.getLevel().clockManager().setTotalTicks(c, 18000L));
            var nightEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(pos), Direction.NORTH, MachineKind.PHOTOVOLTAIC_GENERATOR);
            h.assertTrue(nightEval.rate() == 0 && "requires_daylight".equals(nightEval.status()),
                    "Expected requires_daylight at night, got " + nightEval);
            h.succeed();
        } finally {
            clockOpt.ifPresent(c -> h.getLevel().clockManager().setTotalTicks(c, savedClock));
        }
    }

    private static void windAllFacingsSpacingAndCollision(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        var pos = new BlockPos(4, 3, 4);

        // Entity standing at nacelle height must fail canPlaceParts obstruction check.
        BlockPos absPos = h.absolutePos(pos);
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, h.getLevel());
        stand.setPos(absPos.getX() + 0.5, absPos.getY() + 2.0, absPos.getZ() + 0.5);
        h.getLevel().addFreshEntity(stand);
        h.assertFalse(PassiveGeneratorPartBlock.canPlaceParts(h.getLevel(), absPos, MachineKind.WIND_GENERATOR, Direction.NORTH, null),
                "Entity at nacelle position must block Wind Turbine placement");
        stand.discard();

        // Verify all 4 facings place upper segments, pass clear airflow, and detect obstruction on their exact front plane.
        for (Direction facing : Direction.Plane.HORIZONTAL) {
            placeMachine(h, pos, MachineKind.WIND_GENERATOR, facing, owner);
            h.assertTrue(PassiveGeneratorPartBlock.matches(h.getBlockState(pos.above()), PassiveGeneratorPartBlock.Part.WIND_MID, facing),
                    "Missing WIND_MID for " + facing);
            h.assertTrue(PassiveGeneratorPartBlock.matches(h.getBlockState(pos.above(2)), PassiveGeneratorPartBlock.Part.WIND_TOP, facing),
                    "Missing WIND_TOP for " + facing);
            var clear = PassiveGenerators.evaluate(h.getLevel(), absPos, facing, MachineKind.WIND_GENERATOR);
            h.assertTrue(clear.rate() >= PassiveGenerators.WIND_BASE_MIN, "Expected open wind for " + facing + ", got " + clear);

            BlockPos frontEdge = pos.above(2).relative(facing).relative(facing.getClockWise());
            h.setBlock(frontEdge, Blocks.STONE.defaultBlockState());
            var blocked = PassiveGenerators.evaluate(h.getLevel(), absPos, facing, MachineKind.WIND_GENERATOR);
            h.assertTrue(blocked.rate() == 0 && "airflow_obstructed".equals(blocked.status()),
                    "Front 3x3 edge obstacle must block wind for " + facing + ", got " + blocked);
            h.setBlock(frontEdge, Blocks.AIR.defaultBlockState());
            h.setBlock(pos, Blocks.AIR.defaultBlockState());
        }

        // Verify symmetric spacing: two turbines at horizontal distance 2 and vertical offset 3 both detect each other.
        var lowerPos = new BlockPos(2, 2, 4);
        var upperPos = new BlockPos(4, 5, 4);
        placeMachine(h, lowerPos, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);
        placeMachine(h, upperPos, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);
        var lowerEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(lowerPos), Direction.NORTH, MachineKind.WIND_GENERATOR);
        var upperEval = PassiveGenerators.evaluate(h.getLevel(), h.absolutePos(upperPos), Direction.NORTH, MachineKind.WIND_GENERATOR);
        h.assertTrue("airflow_obstructed".equals(lowerEval.status()), "Lower turbine must see nearby upper turbine");
        h.assertTrue("airflow_obstructed".equals(upperEval.status()), "Upper turbine must symmetrically see nearby lower turbine");
        h.succeed();
    }

    private static void orphanMutationAndRollback(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);

        // 1. Type-specific part properties forbid mismatched states at registration level.
        h.assertTrue(ModContent.WIND_GENERATOR_PART.get().partProperty() != null
                        && ModContent.WIND_GENERATOR_PART.get().partProperty().getPossibleValues().size() == 2,
                "WIND_GENERATOR_PART must only allow wind_mid and wind_top");
        h.assertTrue(ModContent.RESONANCE_GENERATOR_PART.get().partProperty() == null,
                "RESONANCE_GENERATOR_PART has a single structural segment and no ambiguous part property");

        // 2. Switching between two obstructed multi-block bases under the same stone must not recurse or emit drops; deferred tick clears cleanly.
        var blockedBase = new BlockPos(1, 2, 1);
        BlockPos absBlocked = h.absolutePos(blockedBase);
        h.setBlock(blockedBase.above(), Blocks.STONE.defaultBlockState());
        h.setBlock(blockedBase, ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get().defaultBlockState());
        h.setBlock(blockedBase, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState());

        // 2b. Direct /setblock swap (SetBlockCommand flags=258 + updateNeighboursOnBlockSet) in BOTH directions:
        // Wind Turbine -> Resonance Harvester and Resonance Harvester -> Wind Turbine must each form complete upper segments on tick 1!
        var directSwapA = new BlockPos(3, 2, 1);
        var directSwapB = new BlockPos(3, 2, 5);
        BlockPos absSwapA = h.absolutePos(directSwapA);
        BlockPos absSwapB = h.absolutePos(directSwapB);
        placeMachine(h, directSwapA, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);
        placeMachine(h, directSwapB, MachineKind.RESONANCE_GENERATOR, Direction.NORTH, owner);
        BlockState oldWindA = h.getLevel().getBlockState(absSwapA);
        h.getLevel().setBlock(absSwapA, ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH), 258);
        h.getLevel().updateNeighboursOnBlockSet(absSwapA, oldWindA);
        BlockState oldResB = h.getLevel().getBlockState(absSwapB);
        h.getLevel().setBlock(absSwapB, ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH), 258);
        h.getLevel().updateNeighboursOnBlockSet(absSwapB, oldResB);

        // 3. True mid-placement rollback: clear upper segments silently, write WIND_MID, then force WIND_TOP failure -> WIND_MID rolls back with zero drops and base intact!
        var rbBase = new BlockPos(1, 2, 5);
        BlockPos absRb = h.absolutePos(rbBase);
        h.setBlock(rbBase, ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get().defaultBlockState());
        PassiveGeneratorPartBlock.removeParts(h.getLevel(), absRb, MachineKind.WIND_GENERATOR);
        h.assertTrue(h.getBlockState(rbBase.above()).isAir() && h.getBlockState(rbBase.above(2)).isAir(),
                "Upper segments must be cleared before forcing mid-placement rollback");
        boolean placed = PassiveGeneratorPartBlock.placeParts(h.getLevel(), absRb, MachineKind.WIND_GENERATOR, Direction.NORTH, false,
                part -> part != PassiveGeneratorPartBlock.Part.WIND_TOP);
        h.assertFalse(placed, "Forced second-segment failure must return false");
        h.assertTrue(h.getBlockState(rbBase.above()).isAir(), "Mid-placement rollback must revert written WIND_MID back to AIR");
        h.assertTrue(h.getBlockState(rbBase.above(2)).isAir(), "Second segment must remain AIR");
        h.assertTrue(h.getBlockState(rbBase).is(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get()),
                "Mid-placement rollback must NOT trigger base teardown");
        h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(absRb).inflate(3.0)).isEmpty(),
                "Mid-placement rollback must produce zero drops");
        h.setBlock(rbBase, Blocks.AIR.defaultBlockState());

        // 4. Standalone strict-placed orphan (SetBlockCommand strict flags = 818 bypasses onPlace/updateShape) is tracked via onBlockStateChange & caught by chunk audit.
        var strictOrphan = new BlockPos(7, 5, 1);
        BlockPos absStrict = h.absolutePos(strictOrphan);
        h.getLevel().setBlock(absStrict, PassiveGeneratorPartBlock.stateFor(PassiveGeneratorPartBlock.Part.WIND_TOP, Direction.NORTH, false), 818);
        h.assertTrue(PassiveGeneratorPartBlock.isChunkTracked(h.getLevel(), absStrict),
                "onBlockStateChange must track chunk even for flag-818 strict placements");
        h.assertTrue(PassiveGeneratorPartBlock.auditChunk(h.getLevel(), h.getLevel().getChunkAt(absStrict)),
                "Chunk audit must detect strict-placed orphan");

        // 5. Place two normal Wind Turbines and wait until AFTER placement ticks finish before mutating PART values!
        var mutTopBase = new BlockPos(5, 2, 2);
        var mutMidBase = new BlockPos(5, 2, 6);
        BlockPos absMutMid = h.absolutePos(mutMidBase);
        placeMachine(h, mutTopBase, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);
        placeMachine(h, mutMidBase, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);

        h.runAfterDelay(2, () -> {
            // Obstructed switch case & strict orphan must already be cleared cleanly with zero drops.
            h.assertTrue(h.getBlockState(blockedBase).isAir(), "Obstructed base must clear on deferred tick");
            h.assertTrue(h.getBlockState(blockedBase.above()).is(Blocks.STONE), "Overhead stone must remain untouched");
            h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(absBlocked).inflate(3.0)).isEmpty(),
                    "Deferred obstructed clear must drop zero items");
            h.assertTrue(h.getBlockState(strictOrphan).isAir(), "Chunk-audited strict orphan must self-clean on tick");
            h.assertTrue(PassiveGeneratorPartBlock.matches(h.getBlockState(directSwapA.above()), PassiveGeneratorPartBlock.Part.RESONANCE_TOP, Direction.NORTH)
                            && h.getBlockState(directSwapA.above(2)).isAir(),
                    "Flag-258 Wind->Resonance direct swap must cleanly form RESONANCE_TOP and clear old WIND_TOP");
            h.assertTrue(PassiveGeneratorPartBlock.matches(h.getBlockState(directSwapB.above()), PassiveGeneratorPartBlock.Part.WIND_MID, Direction.NORTH)
                            && PassiveGeneratorPartBlock.matches(h.getBlockState(directSwapB.above(2)), PassiveGeneratorPartBlock.Part.WIND_TOP, Direction.NORTH),
                    "Flag-258 Resonance->Wind direct swap must cleanly form WIND_MID and WIND_TOP");

            // Now (AFTER placement ticks!) mutate base+2 wind_top->wind_mid AND base+1 wind_mid->wind_top on separate turbines.
            h.setBlock(mutTopBase.above(2), PassiveGeneratorPartBlock.stateFor(PassiveGeneratorPartBlock.Part.WIND_MID, Direction.NORTH, false));
            h.setBlock(mutMidBase.above(1), PassiveGeneratorPartBlock.stateFor(PassiveGeneratorPartBlock.Part.WIND_TOP, Direction.NORTH, false));

            h.runAfterDelay(2, () -> {
                h.assertTrue(h.getBlockState(mutTopBase.above(2)).isAir(), "Post-placement mutated wind_mid at base+2 must self-clean");
                h.assertTrue(h.getBlockState(mutTopBase).is(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get()),
                        "Cleaning mutated top segment must preserve owning base");
                h.assertTrue(h.getBlockState(mutMidBase.above(1)).isAir() && h.getBlockState(mutMidBase.above(2)).isAir(),
                        "Mutating WIND_MID to WIND_TOP must silently clear both invalid segments");
                h.assertTrue(h.getBlockState(mutMidBase).is(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get()),
                        "updateShape on WIND_TOP after WIND_MID mutation must NOT destroy owning base");
                h.assertTrue(h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(absMutMid).inflate(3.0)).isEmpty(),
                        "Silent cleanup after WIND_MID mutation must produce zero drops");
                h.succeed();
            });
        });
    }

    private static void strictOrphanAndReloadPreservation(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        owner.setUUID(java.util.UUID.randomUUID());
        // GameRules.RANDOM_TICK_SPEED == 0 is managed declaratively by TestEnvironmentDefinition.SetGameRules (safe on failure/timeout).
        h.assertTrue(h.getLevel().getGameRules().get(GameRules.RANDOM_TICK_SPEED) == 0,
                "Isolated strict audit environment must run with RANDOM_TICK_SPEED=0");

        // 1. Place a real strict orphan (flag 818 = SetBlockCommand strict) in this previously untracked chunk with RANDOM_TICK_SPEED=0
        // and NO manual auditChunk call: onBlockStateChange + 100-tick periodic audit must clean it automatically!
        var strictOrphan = new BlockPos(2, 5, 2);
        BlockPos absStrict = h.absolutePos(strictOrphan);
        h.assertFalse(PassiveGeneratorPartBlock.isChunkTracked(h.getLevel(), absStrict),
                "Fresh test chunk must start untracked before strict orphan placement");
        h.getLevel().setBlock(absStrict, PassiveGeneratorPartBlock.stateFor(PassiveGeneratorPartBlock.Part.WIND_TOP, Direction.NORTH, false), 818);
        h.assertTrue(PassiveGeneratorPartBlock.isChunkTracked(h.getLevel(), absStrict),
                "onBlockStateChange must track previously untracked chunk under strict flag 818");

        // 2. Stale failed-placement marker check: obstructed Wind Turbine removed via flag 818 BEFORE its tick must clear its marker
        // so a Resonance Harvester restored via flag 818 at the SAME position with saved FE is NEVER deleted!
        var swapPos = new BlockPos(2, 2, 6);
        BlockPos absSwap = h.absolutePos(swapPos);
        h.setBlock(swapPos.above(), Blocks.STONE.defaultBlockState());
        h.setBlock(swapPos, ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get().defaultBlockState());
        // Remove failed Wind Turbine strictly BEFORE tick 1 (triggers MachineBlockEntity.setRemoved -> clears failed marker).
        h.getLevel().setBlock(absSwap, Blocks.AIR.defaultBlockState(), 818);
        // Now restore a saved Resonance Harvester with 88,888 FE & owner at the exact same obstructed position via flag 818.
        BlockState resState = ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().defaultBlockState().setValue(MachineBlock.FACING, Direction.NORTH);
        h.getLevel().setBlock(absSwap, resState, 818);
        var restoredRes = h.getBlockEntity(swapPos, MachineBlockEntity.class);
        restoredRes.placedBy(owner, ItemStack.EMPTY);
        restoredRes.energy().set(88_888);
        var resTag = restoredRes.saveWithFullMetadata(h.getLevel().registryAccess());
        BlockEntity reloadedRes = BlockEntity.loadStatic(absSwap, resState, resTag, h.getLevel().registryAccess());
        h.assertTrue(reloadedRes instanceof MachineBlockEntity, "Reloaded Resonance Harvester BE must deserialize");
        h.getLevel().setBlockEntity(reloadedRes);

        // 3. True NBT deserialization reload test: serialize an existing obstructed Wind Turbine (with 99,999 FE & owner),
        // replace with a freshly deserialized BlockEntity instance (loadStatic + setBlockEntity), and verify full preservation!
        var savedBase = new BlockPos(6, 2, 6);
        BlockPos absSaved = h.absolutePos(savedBase);
        var savedGen = placeMachine(h, savedBase, MachineKind.WIND_GENERATOR, Direction.NORTH, owner);
        h.runAfterDelay(2, () -> {
            BlockState baseState = h.getLevel().getBlockState(absSaved);
            h.getLevel().setBlock(h.absolutePos(savedBase.above(2)), Blocks.STONE.defaultBlockState(), 818);
            savedGen.extensions().invalidatePassiveEval();
            savedGen.energy().set(99_999);
            var savedTag = savedGen.saveWithFullMetadata(h.getLevel().registryAccess());
            // Replace with a brand-new deserialized BlockEntity instance (true save/reload roundtrip, not same object).
            BlockEntity fresh = BlockEntity.loadStatic(absSaved, baseState, savedTag, h.getLevel().registryAccess());
            h.assertTrue(fresh instanceof MachineBlockEntity && fresh != savedGen, "Expected brand-new deserialized MachineBlockEntity");
            h.getLevel().setBlockEntity(fresh);

            h.runAfterDelay(105, () -> {
                h.assertTrue(h.getBlockState(strictOrphan).isAir(),
                        "Strict flag-818 orphan in previously untracked chunk with random_tick_speed=0 must self-clean automatically within 105 ticks");
                // Verify stale marker did NOT delete the Resonance Harvester restored at the same obstructed coordinates!
                h.assertTrue(h.getBlockState(swapPos).is(ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get()),
                        "Stale Wind Turbine placement marker must NEVER delete a Resonance Harvester later restored at the same position");
                var liveRes = h.getBlockEntity(swapPos, MachineBlockEntity.class);
                h.assertTrue(liveRes.energy().getAmountAsLong() == 88_888L && owner.getUUID().equals(liveRes.networkOwner()),
                        "Restored Resonance Harvester must preserve exact FE and owner");
                // Verify genuinely deserialized Wind Turbine survived reload with all FE, owner, and structure_incomplete!
                h.assertTrue(h.getBlockState(savedBase).is(ModContent.MACHINES.get(MachineKind.WIND_GENERATOR).get()),
                        "Reloading an existing obstructed turbine must NEVER delete the saved base");
                var liveWind = h.getBlockEntity(savedBase, MachineBlockEntity.class);
                h.assertTrue(liveWind == fresh, "Reloaded MachineBlockEntity instance must remain live");
                h.assertTrue(liveWind.energy().getAmountAsLong() == 99_999L,
                        "Reloading an existing obstructed turbine must preserve exact stored FE");
                h.assertTrue(owner.getUUID().equals(liveWind.networkOwner()),
                        "Reloading an existing obstructed turbine must preserve owner");
                var eval = PassiveGenerators.evaluate(h.getLevel(), absSaved, Direction.NORTH, MachineKind.WIND_GENERATOR);
                h.assertTrue("structure_incomplete".equals(eval.status()),
                        "Obstructed existing turbine must report structure_incomplete, got " + eval.status());
                h.succeed();
            });
        });
    }

    private static void resonanceProtectionDropsAndWrench(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        owner.setUUID(java.util.UUID.randomUUID());
        var stranger = h.makeMockPlayer(GameType.SURVIVAL);
        stranger.setUUID(java.util.UUID.randomUUID());
        var pos = new BlockPos(4, 3, 4);
        var gen = placeMachine(h, pos, MachineKind.RESONANCE_GENERATOR, Direction.NORTH, owner);
        gen.setSecurityMode(owner, SecurityMode.PRIVATE);
        gen.energy().set(123_456);

        BlockPos absPos = h.absolutePos(pos);
        BlockPos absTop = h.absolutePos(pos.above());
        BlockState topState = h.getLevel().getBlockState(absTop);
        h.assertTrue(PassiveGeneratorPartBlock.matches(topState, PassiveGeneratorPartBlock.Part.RESONANCE_TOP, Direction.NORTH),
                "Missing RESONANCE_TOP segment");

        // Foreign player cannot break upper part; owned upper part withstands explosions.
        h.assertFalse(MachineProtection.canBreak(h.getLevel(), absTop, topState, null, stranger),
                "Stranger must not be allowed to break owned Resonance Harvester upper segment");
        h.assertTrue(MachineProtection.withstandsExplosion(h.getLevel(), absTop),
                "Owned Resonance Harvester upper segment must withstand explosions");

        // Ctrl-Pick on upper part returns empty for stranger and preserves stored energy for owner.
        h.assertTrue(topState.getBlock().getCloneItemStack(h.getLevel(), absTop, topState, true, stranger).isEmpty(),
                "Stranger must not Ctrl-Pick NBT data from upper segment");
        ItemStack ownerPick = topState.getBlock().getCloneItemStack(h.getLevel(), absTop, topState, true, owner);
        h.assertFalse(ownerPick.isEmpty(), "Owner Ctrl-Pick on upper segment must return stored item");
        var beData = ownerPick.get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        h.assertTrue(beData != null && beData.copyTagWithoutId().getCompoundOrEmpty("power").getIntOr("energy", 0) == 123_456,
                "Owner Ctrl-Pick on upper segment must preserve stored FE");

        // Surround with 3 Primal Ores -> 384 FE/t
        h.setBlock(pos.below(), PrimalContent.DEEPSLATE_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.above().east(), PrimalContent.NETHER_PRIMAL_ORE.get().defaultBlockState());
        h.setBlock(pos.above().west(), PrimalContent.END_PRIMAL_ORE.get().defaultBlockState());
        var oreEval = PassiveGenerators.evaluate(h.getLevel(), absPos, Direction.NORTH, MachineKind.RESONANCE_GENERATOR);
        h.assertTrue(oreEval.rate() == 3 * PassiveGenerators.RESONANCE_PER_ORE,
                "Expected 384 FE/t from 3 adjacent Primal Ores, got " + oreEval.rate());

        // Wrench dismantle on upper part must fail for stranger and succeed with preserved NBT drop for owner.
        ItemStack wrench = new ItemStack(ModContent.MATTER_WRENCH.get());
        wrench.set(WrenchMode.TYPE.get(), WrenchMode.DISMANTLE);
        var hit = new net.minecraft.world.phys.BlockHitResult(absTop.getCenter(), Direction.NORTH, absTop, false);
        h.assertTrue(WrenchInteractions.interact(stranger, h.getLevel(), absTop, wrench, hit) == net.minecraft.world.InteractionResult.FAIL,
                "Stranger wrench dismantle on upper part must fail");
        h.assertTrue(WrenchInteractions.interact(owner, h.getLevel(), absTop, wrench, hit) == net.minecraft.world.InteractionResult.SUCCESS,
                "Owner wrench dismantle on upper part must succeed");
        h.assertTrue(h.getBlockState(pos).isAir() && h.getBlockState(pos.above()).isAir(),
                "Owner wrench dismantle on upper part must cleanly remove both blocks");

        // Real Survival break of upper part via playerWillDestroy must drop exactly 1 item preserving stored FE NBT.
        var pos2 = new BlockPos(7, 3, 4);
        var gen2 = placeMachine(h, pos2, MachineKind.RESONANCE_GENERATOR, Direction.NORTH, owner);
        gen2.energy().set(77_777);
        BlockPos absPos2 = h.absolutePos(pos2);
        BlockPos absTop2 = h.absolutePos(pos2.above());
        BlockState topState2 = h.getLevel().getBlockState(absTop2);
        topState2.getBlock().playerWillDestroy(h.getLevel(), absTop2, topState2, owner);
        h.getLevel().setBlock(absTop2, Blocks.AIR.defaultBlockState(), 3);
        h.assertTrue(h.getBlockState(pos2).isAir() && h.getBlockState(pos2.above()).isAir(),
                "Survival break on upper part must clear both blocks");
        var drops = h.getLevel().getEntitiesOfClass(ItemEntity.class, new AABB(absPos2).inflate(3.0));
        var matching = drops.stream().filter(e -> e.getItem().is(ModContent.MACHINES.get(MachineKind.RESONANCE_GENERATOR).get().asItem())).toList();
        h.assertTrue(matching.size() == 1, "Expected exactly 1 dropped Resonance Harvester item, got " + matching.size());
        var dropData = matching.getFirst().getItem().get(net.minecraft.core.component.DataComponents.BLOCK_ENTITY_DATA);
        h.assertTrue(dropData != null && dropData.copyTagWithoutId().getCompoundOrEmpty("power").getIntOr("energy", 0) == 77_777,
                "Survival break drop from upper part must preserve stored FE NBT");
        h.succeed();
    }

    private static void energyReactorPulseSingleBatchAndModeSwitch(GameTestHelper h) {
        var owner = h.makeMockPlayer(GameType.SURVIVAL);
        owner.setUUID(java.util.UUID.randomUUID());
        BlockPos origin = new BlockPos(2, 2, 2);
        for (int dx = 0; dx < 5; dx++) {
            for (int dy = 0; dy < 5; dy++) {
                for (int dz = 0; dz < 5; dz++) {
                    boolean boundary = dx == 0 || dx == 4 || dy == 0 || dy == 4 || dz == 0 || dz == 4;
                    if (!boundary) continue;
                    boolean edge = (dy == 0 || dy == 4) || ((dx == 0 || dx == 4) && (dz == 0 || dz == 4));
                    h.setBlock(origin.offset(dx, dy, dz), edge ? ModContent.ENERGY_REACTOR_CASING.get() : ModContent.ENERGY_REACTOR_GLASS.get());
                }
            }
        }
        BlockPos ctrlPos = origin.offset(2, 1, 0);
        var ctrl = placeMachine(h, ctrlPos, MachineKind.ENERGY_REACTOR, Direction.NORTH, owner);
        h.setBlock(origin.offset(1, 1, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_FUEL_CORE).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, false));
        h.setBlock(origin.offset(1, 1, 2), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_FUEL_CORE).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, false));
        h.setBlock(origin.offset(1, 3, 1), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_INDUCTION_COIL).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, true));
        h.setBlock(origin.offset(1, 3, 2), ModContent.INDUSTRIAL_MODULES.get(IndustrialModuleKind.REACTOR_INDUCTION_COIL).get()
                .defaultBlockState().setValue(IndustrialModuleBlock.SUSPENDED, true));
        BlockPos westPortPos = origin.offset(0, 1, 2);
        BlockPos eastPortPos = origin.offset(4, 1, 2);
        BlockPos southPortPos = origin.offset(2, 1, 4);
        h.setBlock(westPortPos, ModContent.ENERGY_REACTOR_PORT.get());
        h.setBlock(eastPortPos, ModContent.ENERGY_REACTOR_PORT.get());
        h.setBlock(southPortPos, ModContent.ENERGY_REACTOR_PORT.get());
        h.getBlockEntity(westPortPos, MachinePortBlockEntity.class).refreshNow();
        h.getBlockEntity(eastPortPos, MachinePortBlockEntity.class).refreshNow();
        h.getBlockEntity(southPortPos, MachinePortBlockEntity.class).refreshNow();

        ctrl.setRedstoneMode(RedstoneMode.PULSE);
        // Standard Matrix Crystal (64,000 FE) with 2 Fuel Cores (8,192+ FE/t crystal demand) exhausts in <= 8 real ticks.
        ctrl.setItem(0, new ItemStack(ModContent.MATRIX_CRYSTAL.get(), 4));

        h.runAfterDelay(2, () -> {
            h.assertTrue(ctrl.industrialStructureReady(),
                    "Energy Reactor must form: " + IndustrialStructure.inspect(ctrl).diagnostic());
            h.assertTrue("redstone_paused".equals(ctrl.work().status) && ctrl.stack(0).getCount() == 4,
                    "PULSE reactor must wait before rising edge (status=" + ctrl.work().status + ", count=" + ctrl.stack(0).getCount() + ")");

            // Trigger 1st rising edge on formed west port -> must consume exactly 1 crystal (4 -> 3).
            h.setBlock(westPortPos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
            h.runAfterDelay(2, () -> {
                h.assertTrue(ctrl.stack(0).getCount() == 3 && "generating".equals(ctrl.work().status),
                        "Single PULSE must consume exactly 1 crystal and burn remainder (count=" + ctrl.stack(0).getCount() + ", status=" + ctrl.work().status + ")");
                // Clear signal and let real server ticks completely exhaust the 64,000 FE crystal batch!
                h.setBlock(westPortPos.west(), Blocks.AIR.defaultBlockState());
                h.runAfterDelay(12, () -> {
                    h.assertTrue(ctrl.stack(0).getCount() == 3 && "redstone_paused".equals(ctrl.work().status),
                            "After crystal #1 completely exhausts over real ticks, reactor must stop without consuming crystal #2 (count="
                                    + ctrl.stack(0).getCount() + ", status=" + ctrl.work().status + ")");

                    // Trigger 2nd rising edge -> consumes crystal #2 (3 -> 2), then switch to MATTER while remainder > 0!
                    h.setBlock(westPortPos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
                    h.runAfterDelay(2, () -> {
                        h.assertTrue(ctrl.stack(0).getCount() == 2 && "generating".equals(ctrl.work().status),
                                "Second PULSE must start crystal #2 (count=" + ctrl.stack(0).getCount() + ")");
                        h.setBlock(westPortPos.west(), Blocks.AIR.defaultBlockState());
                        h.assertTrue(ctrl.extensions().action(new MachineActionPayload(0, MachineActionPayload.Action.SET_REACTOR_FUEL_MODE, "matter", 0L)),
                                "Mode switch to MATTER should succeed");
                        h.runAfterDelay(2, () -> {
                            h.assertTrue("redstone_paused".equals(ctrl.work().status) && ctrl.stack(0).getCount() == 2,
                                    "Crystal remainder must not hold PULSE gate open after switching to MATTER over real ticks (status="
                                            + ctrl.work().status + ", count=" + ctrl.stack(0).getCount() + ")");
                            h.succeed();
                        });
                    });
                });
            });
        });
    }
}
