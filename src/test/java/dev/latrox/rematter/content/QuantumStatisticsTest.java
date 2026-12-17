package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import dev.latrox.rematter.content.QuantumStatistics.Second;
import org.junit.jupiter.api.Test;

class QuantumStatisticsTest {
    @Test void exactTwentyTickTotalsKeepBurstsBelowOneFePerTick() {
        var stats = new QuantumStatistics();
        stats.record(1, 0, 0);
        for (int i = 1; i < 19; i++) stats.record(0, 8, 0);
        assertTrue(stats.history().isEmpty());
        stats.record(0, 0, 342);
        assertEquals(new Second(1, 144, 342), stats.history().getFirst());
    }

    @Test void aRollingMinuteHasNoPhantomStartupOrDroppedFirstPointAfterWraparound() {
        var stats = new QuantumStatistics();
        for (int i = 1; i <= 121; i++) for (int t = 0; t < 20; t++) stats.record(i, 2 * i, 3 * i);
        var history = stats.history();
        assertEquals(60, history.size());
        for (int i = 0; i < 60; i++) {
            long x = 20 * (62 + i);
            assertEquals(new Second(x, 2 * x, 3 * x), history.get(i));
        }
        for (int t = 0; t < 20; t++) stats.record(0, 0, 0);
        assertEquals(new Second(0, 0, 0), stats.history().getLast());
        assertEquals(2420, history.getLast().input());
    }

    @Test void extremeInputsNeverWrapAndThereIsNoCarryIntoAnotherSecond() {
        var stats = new QuantumStatistics();
        for (int t = 0; t < 20; t++) stats.record(Long.MAX_VALUE, Integer.MAX_VALUE, 0);
        for (int t = 0; t < 20; t++) stats.record(0, 0, 0);
        assertEquals(new Second(Long.MAX_VALUE, 20L * Integer.MAX_VALUE, 0), stats.history().getFirst());
        assertEquals(new Second(0, 0, 0), stats.history().getLast());
    }
}
