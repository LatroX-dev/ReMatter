package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.client.MachineSoundManager;
import dev.latrox.rematter.client.UiPalette;
import dev.latrox.rematter.client.anim.MachineMotions;
import dev.latrox.rematter.energy.EnergyCubeBudget;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

/** Unit tests for Rev 6: Wind Generator anti-flanging, Monitor alarm/contrast, extended Monitor & MonitorTarget Configuration Cards. */
final class Rev6FeaturesTest {

    @Test
    void windGeneratorClusterLeaderAndPhaseOffsetPreventFlanging() {
        BlockPos a = new BlockPos(10, 64, 10);
        BlockPos b = new BlockPos(12, 64, 10);
        BlockPos c = new BlockPos(14, 64, 10);
        BlockPos far = new BlockPos(60, 64, 10);

        // Player closest to B (distSqr 9 vs 25 and 49) -> ONLY B leads its cluster; far turbine leads its own component.
        Set<BlockPos> leaders = MachineSoundManager.selectWindBedLeaders(Map.of(
                a, 25.0,
                b, 9.0,
                c, 49.0,
                far, 100.0));
        assertEquals(Set.of(b, far), leaders);

        // Connected-component chain cluster regression (P2-09):
        // (-9, 64, 0) -- (0, 64, 10) -- (9, 64, 0): outer pair is 18 apart (> 14), each √181 (~13.45 <= 14) from center.
        // All three form ONE connected component -> strictly ONE leader wins, never both outer turbines!
        BlockPos left = new BlockPos(-9, 64, 0);
        BlockPos mid = new BlockPos(0, 64, 10);
        BlockPos right = new BlockPos(9, 64, 0);
        Set<BlockPos> chainLeaders = MachineSoundManager.selectWindBedLeaders(Map.of(
                left, 81.0,
                mid, 100.0,
                right, 81.0));
        assertEquals(1, chainLeaders.size(), "Connected chain cluster must elect strictly one bed leader: " + chainLeaders);
        assertTrue(chainLeaders.contains(left) ^ chainLeaders.contains(right));

        // Deterministic tie-breaker when equidistant -> exactly one leader wins.
        Set<BlockPos> tied = MachineSoundManager.selectWindBedLeaders(Map.of(a, 16.0, b, 16.0));
        assertEquals(1, tied.size());

        // Rotor/cue phase offset is bounded in [0, 1) and differs across adjacent positions.
        double pa = MachineMotions.windPhaseOffset(a);
        double pb = MachineMotions.windPhaseOffset(b);
        double pc = MachineMotions.windPhaseOffset(c);
        assertTrue(pa >= 0.0 && pa < 1.0);
        assertTrue(pb >= 0.0 && pb < 1.0);
        assertTrue(pc >= 0.0 && pc < 1.0);
        assertNotEquals(pa, pb);
        assertNotEquals(pb, pc);
    }

    @Test
    void energyCubeWaterFillingAllocatorPreventsExternalSpillWhenSlotNearlyFull() {
        // P2-02: 400 FE with empty slot A (cap 100_000) and nearly-full slot B (1 FE room) -> [399, 1], 0 spilled!
        assertArrayEquals(new int[]{399, 1}, EnergyCubeBudget.allocateFairly(400, new int[]{100_000, 1}));
        // 3 slots with unequal capacities: 250 FE across [100, 100, 10] -> [100, 100, 10] (total 210, capped by capacities).
        assertArrayEquals(new int[]{100, 100, 10}, EnergyCubeBudget.allocateFairly(250, new int[]{100, 100, 10}));
        // 3 slots with surplus capacity: 250 FE across [1000, 1000, 10] -> [120, 120, 10] (sum 250).
        assertArrayEquals(new int[]{120, 120, 10}, EnergyCubeBudget.allocateFairly(250, new int[]{1000, 1000, 10}));
        // 0 available or all full -> all zeros.
        assertArrayEquals(new int[]{0, 0}, EnergyCubeBudget.allocateFairly(0, new int[]{500, 500}));
        assertArrayEquals(new int[]{0, 0}, EnergyCubeBudget.allocateFairly(500, new int[]{0, 0}));
    }

    @Test
    void monitorAlarmSignalAndScreenContrastHelpersMatchSpecification() {
        assertEquals(0, MatterMonitorWall.alarmStrengthFor(MatterMonitorBlockEntity.AlertLevel.NONE));
        assertEquals(0, MatterMonitorWall.alarmStrengthFor(MatterMonitorBlockEntity.AlertLevel.GOOD));
        assertEquals(7, MatterMonitorWall.alarmStrengthFor(MatterMonitorBlockEntity.AlertLevel.WARN));
        assertEquals(15, MatterMonitorWall.alarmStrengthFor(MatterMonitorBlockEntity.AlertLevel.CRIT));

        // Dark fluid/chemical color gets lifted to legible brightness on dark obsidian glass.
        int darkOil = 0xFF121418;
        int lifted = UiPalette.ensureScreenContrast(darkOil);
        int r = (lifted >> 16) & 255;
        int g = (lifted >> 8) & 255;
        int b = lifted & 255;
        int luma = (299 * r + 587 * g + 114 * b) / 1000;
        assertTrue(luma >= 100, "Expected dark color to be lifted for contrast, got luma=" + luma);

        // Already bright color stays unchanged (full alpha).
        assertEquals(UiPalette.ACCENT_BRIGHT, UiPalette.ensureScreenContrast(UiPalette.ACCENT_BRIGHT));

        // P2-07: Two Long.MAX_VALUE slots with 1 free space must NEVER round up to 100%!
        BigInteger twoMax = BigInteger.valueOf(Long.MAX_VALUE).multiply(BigInteger.TWO);
        BigInteger oneFree = twoMax.subtract(BigInteger.ONE);
        long[] scaledAlmostFull = MatterMonitorWall.scaleOverflowingRatio(oneFree, twoMax);
        assertTrue(scaledAlmostFull[0] < scaledAlmostFull[1], "Non-full scaled ratio must stay strictly < cap");
        assertEquals(99, MatterMonitorWall.safePercent(scaledAlmostFull[0], scaledAlmostFull[1]));

        // Exact full stays 100%, and 1 item in 2*Long.MAX_VALUE stays > 0 (not lost to 0) with 0% floor.
        long[] scaledFull = MatterMonitorWall.scaleOverflowingRatio(twoMax, twoMax);
        assertEquals(100, MatterMonitorWall.safePercent(scaledFull[0], scaledFull[1]));
        long[] scaledTiny = MatterMonitorWall.scaleOverflowingRatio(BigInteger.ONE, twoMax);
        assertTrue(scaledTiny[0] >= 1L && scaledTiny[0] < scaledTiny[1]);
        assertEquals(0, MatterMonitorWall.safePercent(scaledTiny[0], scaledTiny[1]));

        // P2-06 Pass 3: 2^62 / (2^63 + 1) is strictly < 50% (49.999...%) and must NEVER round up to 50%!
        BigInteger twoPow62 = BigInteger.ONE.shiftLeft(62);
        BigInteger twoPow63Plus1 = BigInteger.ONE.shiftLeft(63).add(BigInteger.ONE);
        long[] scaledJustUnder50 = MatterMonitorWall.scaleOverflowingRatio(twoPow62, twoPow63Plus1);
        assertEquals(49, MatterMonitorWall.safePercent(scaledJustUnder50[0], scaledJustUnder50[1]));

        BigInteger twoPow62Plus1 = twoPow62.add(BigInteger.ONE);
        BigInteger twoPow63Plus2 = BigInteger.ONE.shiftLeft(63).add(BigInteger.TWO);
        long[] scaledExact50 = MatterMonitorWall.scaleOverflowingRatio(twoPow62Plus1, twoPow63Plus2);
        assertEquals(50, MatterMonitorWall.safePercent(scaledExact50[0], scaledExact50[1]));

        BigInteger cap75 = BigInteger.ONE.shiftLeft(63).add(BigInteger.valueOf(3L));
        BigInteger justUnder75 = BigInteger.valueOf(3L).shiftLeft(61).subtract(BigInteger.ONE);
        long[] scaledJustUnder75 = MatterMonitorWall.scaleOverflowingRatio(justUnder75, cap75);
        assertEquals(74, MatterMonitorWall.safePercent(scaledJustUnder75[0], scaledJustUnder75[1]));

        // P2-04 Pass 4: Non-primary substance hover uses unknownAmount (amountKnown=false) rather than claiming 0 u.
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var copper = SubstanceKey.of("rematter:copper", Phase.SOLID);
        var unknownIron = dev.latrox.rematter.client.SubstanceDetails.Hover.unknownAmount(iron);
        var knownCopper = new dev.latrox.rematter.client.SubstanceDetails.Hover(copper, 750L);
        assertFalse(unknownIron.amountKnown());
        assertTrue(knownCopper.amountKnown());
        assertEquals(750L, knownCopper.amount());
    }

    @Test
    void configurationCardExtendedMonitorSetupAndMonitorTargetRoundTripStrictly() {
        int mask = ConfigurationCardData.applicableMaskForKind("matter_monitor");
        assertTrue((mask & ConfigurationCardData.MASK_MODE) != 0);
        assertTrue((mask & ConfigurationCardData.MASK_FILTER) != 0);
        assertTrue((mask & ConfigurationCardData.MASK_REDSTONE) != 0);
        assertTrue((mask & ConfigurationCardData.MASK_THRESHOLDS) != 0);
        assertTrue((mask & ConfigurationCardData.MASK_SECURITY) != 0);
        assertEquals(0, mask & ConfigurationCardData.MASK_SIDES);

        ResourceKey<Level> overworld = ResourceKey.create(Registries.DIMENSION, Identifier.fromNamespaceAndPath("minecraft", "overworld"));
        var iron = SubstanceKey.of("rematter:iron", Phase.SOLID);
        var copper = SubstanceKey.of("rematter:copper", Phase.SOLID);
        var fullSetup = new ConfigurationCardData.MatterMonitorSetup(
                MatterMonitorBlockEntity.DisplayMode.TANK_LEVEL,
                iron,
                MatterMonitorBlockEntity.ThresholdMode.LOW_ALERT,
                40,
                15,
                SecurityMode.TRUSTED,
                false,
                false,
                true,
                MatterMonitorBlockEntity.StorageFilter.ITEMS,
                3,
                List.of(iron, copper),
                overworld,
                new BlockPos(12, 70, -8),
                Direction.SOUTH,
                "chest");
        var card = ConfigurationCardData.fromMatterMonitor(fullSetup, ConfigurationCardData.MASK_MODE | ConfigurationCardData.MASK_REDSTONE);
        assertEquals("matter_monitor", card.kind());
        assertEquals(fullSetup, card.matterMonitorSetup().orElseThrow());

        // sanitizedForMenu preserves all valid Rev 6 fields while stripping injected bloat.
        CompoundTag bloated = card.copyTag();
        bloated.putString("evil_junk", "Z".repeat(4096));
        var clean = new ConfigurationCardData(bloated).sanitizedForMenu();
        assertNotNull(clean);
        assertFalse(clean.copyTag().contains("evil_junk"));
        assertEquals(fullSetup, clean.matterMonitorSetup().orElseThrow());

        // Partial remote target (missing remote_pos) is strictly rejected.
        CompoundTag partialRemote = card.copyTag();
        partialRemote.remove("remote_pos");
        assertTrue(new ConfigurationCardData(partialRemote).matterMonitorSetup().isEmpty());

        // Oversized watchlist (> 6 entries) is strictly rejected.
        CompoundTag bigWatch = card.copyTag();
        ListTag tooMany = new ListTag();
        for (int i = 0; i < 7; i++) {
            CompoundTag item = new CompoundTag();
            item.putString("id", "rematter:iron");
            item.putString("phase", "solid");
            tooMany.add(item);
        }
        bigWatch.put("watchlist", tooMany);
        assertTrue(new ConfigurationCardData(bigWatch).matterMonitorSetup().isEmpty());

        // Invalid storage_slot (> 8) or unknown storage_filter is strictly rejected.
        CompoundTag badSlot = card.copyTag();
        badSlot.putInt("storage_slot", 99);
        assertTrue(new ConfigurationCardData(badSlot).matterMonitorSetup().isEmpty());

        CompoundTag badFilter = card.copyTag();
        badFilter.putString("storage_filter", "plasma");
        assertTrue(new ConfigurationCardData(badFilter).matterMonitorSetup().isEmpty());

        // MonitorTarget card round-trips cleanly and rejects invalid face/dimension.
        var targetCard = ConfigurationCardData.fromMonitorTarget(overworld, new BlockPos(5, 65, 9), Direction.NORTH, "barrel");
        assertEquals("monitor_target", targetCard.kind());
        var parsedTarget = targetCard.monitorTarget().orElseThrow();
        assertEquals(overworld, parsedTarget.dimension());
        assertEquals(new BlockPos(5, 65, 9), parsedTarget.pos());
        assertEquals(Direction.NORTH, parsedTarget.face());
        assertEquals("barrel", parsedTarget.label());
        assertNotNull(targetCard.sanitizedForMenu());

        CompoundTag badFace = targetCard.copyTag();
        badFace.putString("face", "diagonal");
        assertTrue(new ConfigurationCardData(badFace).monitorTarget().isEmpty());
    }
}
