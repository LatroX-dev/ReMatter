package dev.latrox.rematter.content;

import java.util.Optional;

/** Finite requests are consumed only after a complete authoritative resource commit. */
public record MachineRunState(boolean repeat, boolean running, int queuedBatches) {
    /** A scalar count of recipe executions. Every commit still has to fit the real output slots. */
    public static final int MAX_QUEUED_BATCHES = 4_096;

    public MachineRunState {
        if (queuedBatches < 0 || queuedBatches > MAX_QUEUED_BATCHES || (repeat && queuedBatches != 0)
                || (running && !repeat && queuedBatches == 0)) {
            throw new IllegalArgumentException("Invalid machine run state");
        }
    }

    public static MachineRunState manual() { return new MachineRunState(false, false, 0); }
    public static MachineRunState automatic() { return new MachineRunState(true, true, 0); }

    /** An inconsistent stored combination pauses the machine instead of guessing a mode. */
    public static MachineRunState restore(boolean running, boolean repeat, int queuedBatches) {
        try { return new MachineRunState(repeat, running, queuedBatches); }
        catch (IllegalArgumentException ignored) { return manual(); }
    }

    public MachineRunState requestBatch() {
        return new MachineRunState(false, true, repeat ? 1 : Math.min(MAX_QUEUED_BATCHES, queuedBatches + 1));
    }
    /** Adding to a finite queue preserves its pause state. Reject the entire request if it does not fit. */
    public Optional<MachineRunState> appendBatches(long count) {
        if (repeat || count < 1 || count > MAX_QUEUED_BATCHES - queuedBatches) return Optional.empty();
        return Optional.of(new MachineRunState(false, running || queuedBatches == 0, queuedBatches + (int) count));
    }
    public MachineRunState toggleRepeat() { return repeat ? manual() : automatic(); }
    public MachineRunState pause() { return new MachineRunState(repeat, false, queuedBatches); }
    public MachineRunState toggleRunning() {
        if (running) return pause();
        return repeat || queuedBatches > 0 ? new MachineRunState(repeat, true, queuedBatches) : this;
    }
    public MachineRunState completed() {
        if (!running) throw new IllegalStateException("Cannot complete a paused machine");
        if (repeat) return this;
        int remaining = queuedBatches - 1;
        return new MachineRunState(false, remaining > 0, remaining);
    }

    /** Consumes {@code lanes} committed parallel lanes atomically without crashing if queuedBatches < lanes. */
    public MachineRunState completedLanes(int lanes) {
        if (lanes <= 0) return this;
        if (!running) throw new IllegalStateException("Cannot complete a paused machine");
        if (repeat) return this;
        int remaining = Math.max(0, queuedBatches - lanes);
        return new MachineRunState(false, remaining > 0, remaining);
    }
}
