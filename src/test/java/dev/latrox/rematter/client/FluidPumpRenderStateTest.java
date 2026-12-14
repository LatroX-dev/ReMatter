package dev.latrox.rematter.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies FluidPumpRenderState emits valid, axis-aligned 6-face boxes for yoke & vertical intake pipe (no swapped west/east args). */
class FluidPumpRenderStateTest {
    private static final float EPS = 1e-4F;

    private static List<RecordedQuads.Quad> render(Direction facing, int intakeDepth, boolean active, float pistonPhase) {
        var recorded = new RecordedQuads();
        FluidPumpRenderState.emitGeometry(new PoseStack().last(), recorded,
                facing, intakeDepth, active, 0.5F, pistonPhase, 0.0F, 0.0F, 1.0F, 1.0F, 0x00F000F0);
        return recorded.quads();
    }

    private static void assertValidBox(List<RecordedQuads.Quad> quads, int boxIndex,
                                       float x0, float x1, float y0, float y1, float z0, float z1) {
        int base = boxIndex * 6;
        assertTrue(quads.size() >= base + 6, "Expected box " + boxIndex + " to have 6 quads");
        // Quad order in drawBox: north, south, west, east, up, down
        var north = quads.get(base);
        var south = quads.get(base + 1);
        var west = quads.get(base + 2);
        var east = quads.get(base + 3);
        var up = quads.get(base + 4);
        var down = quads.get(base + 5);

        for (var q : List.of(north, south, west, east, up, down)) {
            assertTrue(q.planar(), "Every box face must be planar");
            assertEquals(x0 / 16F, Math.min(q.min(0), x0 / 16F), EPS);
            assertTrue(q.min(0) >= x0 / 16F - EPS && q.max(0) <= x1 / 16F + EPS, "X out of box bounds");
            assertTrue(q.min(1) >= y0 / 16F - EPS && q.max(1) <= y1 / 16F + EPS, "Y out of box bounds");
            assertTrue(q.min(2) >= z0 / 16F - EPS && q.max(2) <= z1 / 16F + EPS, "Z out of box bounds");
        }
        // West and East quads must sit at x0 and x1 and span [y0..y1] x [z0..z1]!
        assertEquals(x0 / 16F, west.min(0), EPS);
        assertEquals(x0 / 16F, west.max(0), EPS);
        assertEquals(y0 / 16F, west.min(1), EPS);
        assertEquals(y1 / 16F, west.max(1), EPS);
        assertEquals(z0 / 16F, west.min(2), EPS);
        assertEquals(z1 / 16F, west.max(2), EPS);

        assertEquals(x1 / 16F, east.min(0), EPS);
        assertEquals(x1 / 16F, east.max(0), EPS);
        assertEquals(y0 / 16F, east.min(1), EPS);
        assertEquals(y1 / 16F, east.max(1), EPS);
        assertEquals(z0 / 16F, east.min(2), EPS);
        assertEquals(z1 / 16F, east.max(2), EPS);
    }

    @Test
    void intakePipeCollarsStrainerAndYokeHaveIntactSixFaceBoxesAcrossAllFacings() {
        for (Direction facing : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST)) {
            // Active with intakeDepth=2: 2 yoke boxes + 1 main shaft + 2 collars + 1 strainer + 1 mint pulse = 7 boxes (42 quads)
            var activeQuads = render(facing, 2, true, 0.25F);
            assertEquals(42, activeQuads.size(), "Active depth=2 must emit 7 boxes (42 quads) for " + facing);
            // Box 2 = main vertical intake shaft: [6..10] x [-34..0] x [6..10]
            assertValidBox(activeQuads, 2, 6.0F, 10.0F, -34.0F, 0.0F, 6.0F, 10.0F);
            // Box 3 & 4 = pipe coupling collars at y=-16 and y=-32
            assertValidBox(activeQuads, 3, 5.5F, 10.5F, -17.0F, -15.0F, 5.5F, 10.5F);
            assertValidBox(activeQuads, 4, 5.5F, 10.5F, -33.0F, -31.0F, 5.5F, 10.5F);
            // Box 5 = bottom strainer bell: [5..11] x [-35.5..-32.5] x [5..11]
            assertValidBox(activeQuads, 5, 5.0F, 11.0F, -35.5F, -32.5F, 5.0F, 11.0F);

            // Paused with intakeDepth=2: 2 yoke boxes + 1 main shaft + 2 collars + 1 strainer = 6 boxes (36 quads, no pulse)
            var pausedQuads = render(facing, 2, false, 0.25F);
            assertEquals(36, pausedQuads.size(), "Paused depth=2 must emit 6 intact boxes (36 quads) for " + facing);
            assertValidBox(pausedQuads, 2, 6.0F, 10.0F, -34.0F, 0.0F, 6.0F, 10.0F);
        }
    }

    @Test
    void zeroIntakeDepthEmitsOnlyIntactYokeBoxes() {
        var quads = render(Direction.NORTH, 0, false, 0.0F);
        assertEquals(12, quads.size());
        assertValidBox(quads, 0, 6.25F, 9.75F, 11.25F, 12.25F, 4.75F, 8.25F);
        assertValidBox(quads, 1, 6.0F, 10.0F, 11.50F, 12.00F, 4.5F, 8.5F);
    }
}
