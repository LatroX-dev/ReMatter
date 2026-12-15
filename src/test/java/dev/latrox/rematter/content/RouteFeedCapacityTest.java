package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.latrox.rematter.content.RouteFeedCapacity.SlotCapacityTable;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class RouteFeedCapacityTest {
    @Test
    void optimalAllocationMatchesAllThreeFeedCombinationsIncludingLongOverflow() {
        // Column zero includes batches available in partially filled slots.
        int[][] caps = {{3, 5, 9, 10}, {0, 0, 4, 8}, {1, 4, 5, 9}};
        long[] weights = {0, 1, 2, Long.MAX_VALUE - 1, Long.MAX_VALUE};
        for (int slots = 3; slots <= 9; slots++) {
            var table = new SlotCapacityTable(caps, new int[] {3, 3, 3}, slots);
            for (long a : weights) for (long b : weights) for (long c : weights) {
                var allocation = RouteFeedCapacity.maxYield(table, new long[] {a, b, c});
                assertTrue(Arrays.stream(allocation).sum() <= slots);
                BigInteger best = BigInteger.ZERO;
                for (int i = 0; i <= 3; i++) {
                    for (int j = 0; j <= 3; j++) {
                        for (int k = 0; k <= 3 && i + j + k <= slots; k++) {
                            best = best.max(value(caps[0][i], a).add(value(caps[1][j], b)).add(value(caps[2][k], c)));
                        }
                    }
                }
                var actual = value(caps[0][allocation[0]], a)
                        .add(value(caps[1][allocation[1]], b))
                        .add(value(caps[2][allocation[2]], c));
                assertEquals(best, actual);
            }
        }
    }

    private static BigInteger value(int count, long weight) {
        return BigInteger.valueOf(count).multiply(BigInteger.valueOf(weight));
    }

    @Test
    void boundedEnumerationKeepsPriorityAndBalancedAllocationsWithoutDuplicates() {
        int[] first = {0, 0, 15, 17};
        var allocations = RouteFeedCapacity.enumerate(new int[] {32, 32, 32, 32}, 32, List.of(first, first));
        assertEquals(256, allocations.size());
        assertArrayEquals(first, allocations.getFirst());
        assertArrayEquals(new int[] {8, 8, 8, 8}, allocations.get(1));
        assertEquals(allocations.size(), allocations.stream().map(Arrays::toString).distinct().count());
        for (int[] allocation : allocations) {
            assertEquals(32, Arrays.stream(allocation).sum());
            assertTrue(Arrays.stream(allocation).allMatch(count -> count >= 0));
        }
    }
}
