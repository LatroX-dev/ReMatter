package dev.latrox.rematter.content;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MachineRunStateTest {
    @Test void newManualMachineCannotRunWithoutARequest() {
        var state = MachineRunState.manual();
        assertFalse(state.running());
        assertEquals(state, state.toggleRunning());
        assertFalse(state.repeat());
    }
    @Test void twoRequestsStopOnlyAfterExactlyTwoSuccessfulCompletions() {
        var state = MachineRunState.manual().requestBatch().requestBatch();
        assertEquals(2, state.queuedBatches());
        state = state.completed();
        assertTrue(state.running());
        assertEquals(1, state.queuedBatches());
        state = state.completed();
        assertEquals(MachineRunState.manual(), state);
        var finished = state;
        assertThrows(IllegalStateException.class, finished::completed);
    }
    @Test void pauseAndDiskRestoreRetainFiniteWorkWithoutConsumingIt() {
        var state = MachineRunState.manual().requestBatch().requestBatch().pause();
        var restored = MachineRunState.restore(state.running(), state.repeat(), state.queuedBatches());
        assertEquals(state, restored);
        assertFalse(restored.running());
        assertEquals(2, restored.queuedBatches());
        assertEquals(1, restored.toggleRunning().completed().queuedBatches());
    }
    @Test void storedContinuousModeIsRestoredExactly() {
        assertEquals(MachineRunState.automatic(), MachineRunState.restore(true, true, 0));
        assertEquals(new MachineRunState(true, false, 0), MachineRunState.restore(false, true, 0));
    }
    @Test void repeatExplicitlyReplacesQueueAndMakeOneBoundsRepeat() {
        var repeated = MachineRunState.manual().requestBatch().requestBatch().toggleRepeat();
        assertEquals(MachineRunState.automatic(), repeated);
        assertEquals(MachineRunState.manual(), repeated.toggleRepeat());
        assertEquals(new MachineRunState(false, true, 1), repeated.requestBatch());
        assertEquals(MachineRunState.manual(), repeated.requestBatch().completed());
    }
    @Test void queueIsBoundedEvenAfterRepeatedRequests() {
        var state = MachineRunState.manual();
        for (int i = 0; i < 5_000; i++) state = state.requestBatch();
        assertEquals(4_096, state.queuedBatches());
        assertEquals(state, MachineRunState.restore(true, false, 4_096));
        for (int i = 0; i < 4_096; i++) state = state.completed();
        assertEquals(MachineRunState.manual(), state);
    }
    @Test void inconsistentControlMetadataFailsClosed() {
        assertEquals(MachineRunState.manual(), MachineRunState.restore(true, false, -1));
        assertEquals(MachineRunState.manual(), MachineRunState.restore(true, false, 4_097));
        assertEquals(MachineRunState.manual(), MachineRunState.restore(true, true, 1));
        assertEquals(MachineRunState.manual(), MachineRunState.restore(true, false, 0));
    }
    @Test void completedLanesClampsMultiLaneDrainWithoutThrowingAfterLoopOffAndMakeOne() {
        // Loop off + Make 1 leaves queuedBatches=1 while 2 already-paid lanes finish in the same tick.
        var state = MachineRunState.automatic().requestBatch();
        assertEquals(1, state.queuedBatches());
        assertEquals(MachineRunState.manual(), state.completedLanes(2));
        // When queuedBatches exceeds finished lanes, exact remaining count stays running.
        var multi = MachineRunState.manual().requestBatch().requestBatch().requestBatch();
        assertEquals(new MachineRunState(false, true, 1), multi.completedLanes(2));
    }
}
