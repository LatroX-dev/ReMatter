package dev.latrox.rematter.client;

import dev.latrox.rematter.content.PipeTier;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies continuous hop-synchronized Item Pipe travel geometry across straight runs, corners, and vertical shafts. */
class TransportPipeRendererTest {
    private static final float EPS = 1e-4F;

    @Test
    void straightRunHandsOffContinuouslyAcrossBlockBoundaryInRealDirection() {
        float speed = TransportPipeRenderer.itemSpeed(PipeTier.BASIC);
        double tBefore = 0.999 / speed;
        double tAfter = 1.001 / speed;
        float[] exit0 = TransportPipeRenderer.computeFlowPosition(Direction.WEST, Direction.EAST, 0, tBefore, speed);
        float[] enter1 = TransportPipeRenderer.computeFlowPosition(Direction.WEST, Direction.EAST, 1, tAfter, speed);
        assertNotNull(exit0);
        assertNotNull(enter1);
        assertEquals(1.0F, exit0[0], 0.005F);
        assertEquals(0.0F, enter1[0], 0.005F);
        assertEquals(0.5F, exit0[1], EPS);
        assertEquals(0.5F, enter1[1], EPS);
        assertEquals(0.5F, exit0[2], EPS);
        assertEquals(0.5F, enter1[2], EPS);

        float[] revStart = TransportPipeRenderer.computeFlowPosition(Direction.EAST, Direction.WEST, 0, 0.1 / speed, speed);
        float[] revEnd = TransportPipeRenderer.computeFlowPosition(Direction.EAST, Direction.WEST, 0, 0.9 / speed, speed);
        assertNotNull(revStart);
        assertNotNull(revEnd);
        assertTrue(revStart[0] > revEnd[0], "EAST->WEST flow must decrease X");
    }

    @Test
    void ninetyDegreeCornerAndVerticalTurnPassThroughCenterAndHandOffContinuously() {
        float speed = TransportPipeRenderer.itemSpeed(PipeTier.RESONANT);
        float[] mid = TransportPipeRenderer.computeFlowPosition(Direction.WEST, Direction.NORTH, 0, 0.5 / speed, speed);
        assertNotNull(mid);
        assertEquals(0.5F, mid[0], EPS);
        assertEquals(0.5F, mid[1], EPS);
        assertEquals(0.5F, mid[2], EPS);

        float[] exitCorner = TransportPipeRenderer.computeFlowPosition(Direction.WEST, Direction.NORTH, 0, 0.999 / speed, speed);
        float[] enterNext = TransportPipeRenderer.computeFlowPosition(Direction.SOUTH, Direction.UP, 1, 1.001 / speed, speed);
        assertNotNull(exitCorner);
        assertNotNull(enterNext);
        assertEquals(0.0F, exitCorner[2], 0.005F);
        assertEquals(1.0F, enterNext[2], 0.005F);
        assertEquals(0.5F, exitCorner[0], EPS);
        assertEquals(0.5F, enterNext[0], EPS);

        float[] climbing = TransportPipeRenderer.computeFlowPosition(Direction.SOUTH, Direction.UP, 1, 1.9 / speed, speed);
        assertNotNull(climbing);
        assertTrue(climbing[1] > 0.85F && climbing[1] <= 1.0F, "SOUTH->UP must climb toward y=1, got " + climbing[1]);
    }

    @Test
    void interItemWaveGapHidesDuplicateItemBetweenHops() {
        float speed = TransportPipeRenderer.itemSpeed(PipeTier.PRIMAL);
        // At wrapped phase 1.25 (between 1.0 and ITEM_WAVE_SPACING=1.5), computeFlowPosition returns null.
        assertNull(TransportPipeRenderer.computeFlowPosition(Direction.NORTH, Direction.SOUTH, 0, 1.25 / speed, speed));
        // Fallback when both directions are null stays cleanly centered at (0.5, 0.5, 0.5).
        float[] fallback = TransportPipeRenderer.computeFlowPosition(null, null, 0, 10.0, speed);
        assertNotNull(fallback);
        assertArrayEquals(new float[]{0.5F, 0.5F, 0.5F}, fallback, EPS);
    }
}
