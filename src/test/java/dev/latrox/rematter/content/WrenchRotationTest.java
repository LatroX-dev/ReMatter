package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class WrenchRotationTest {
    @Test
    void oneWayFlowVisitsEveryFaceExactlyOnceBeforeReturningToItsStart() {
        for (Direction start : Direction.values()) {
            var seen = EnumSet.noneOf(Direction.class);
            Direction current = start;
            do {
                assertTrue(seen.add(current));
                current = WrenchRotation.nextFlowDirection(current, true);
            } while (current != start);
            assertEquals(EnumSet.allOf(Direction.class), seen);
        }
    }

    @Test
    void twoWayFlowIgnoresPolarityAndCyclesTheThreeAxes() {
        for (Direction face : Direction.values()) {
            Direction expected = switch (face) {
                case NORTH, SOUTH -> Direction.EAST;
                case EAST, WEST -> Direction.UP;
                case UP, DOWN -> Direction.NORTH;
            };
            assertEquals(expected, WrenchRotation.nextFlowDirection(face, false));
        }
    }
}
