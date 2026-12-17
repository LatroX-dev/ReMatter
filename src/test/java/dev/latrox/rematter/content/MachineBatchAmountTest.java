package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class MachineBatchAmountTest {
    @Test void allFiniteAmountsAreAtomicAndPreservePause() {
        int max = MachineRunState.MAX_QUEUED_BATCHES;
        for (int queued = 0; queued <= max; queued++) {
            for (boolean running : new boolean[]{true, false}) {
                if (running && queued == 0) continue;
                var before = new MachineRunState(false, running, queued);
                int space = max - queued;
                for (int count : new int[]{0, 1, 64, 65, 128, space - 1, space, space + 1, max, max + 1}) {
                    var result = before.appendBatches(count);
                    if (count < 1 || queued + count > max) assertTrue(result.isEmpty());
                    else assertEquals(new MachineRunState(false, running || queued == 0, queued + count), result.orElseThrow());
                }
            }
        }
    }

    @Test void repeatAndOverflowNeverChangeTheQueue() {
        for (var state : new MachineRunState[]{MachineRunState.automatic(), MachineRunState.automatic().pause()}) {
            assertTrue(state.appendBatches(1).isEmpty());
        }
        for (long invalid : new long[]{Long.MIN_VALUE, -1, 0, 4_097, 1L << 32, Long.MAX_VALUE}) {
            assertTrue(MachineRunState.manual().appendBatches(invalid).isEmpty());
            assertTrue(MachineRunState.manual().requestBatch().appendBatches(invalid).isEmpty());
        }
    }
}
