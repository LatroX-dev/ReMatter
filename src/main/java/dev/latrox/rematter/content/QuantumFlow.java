package dev.latrox.rematter.content;

import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** Per-tick FE counters shared by active transfers and external capability calls, including nested simulations. */
final class QuantumFlow extends SnapshotJournal<QuantumFlow.State> {
    record State(long tick, long input, long output) {}
    private State state = new State(Long.MIN_VALUE, 0, 0);

    long input(long tick) { return state.tick == tick ? state.input : 0; }
    long output(long tick) { return state.tick == tick ? state.output : 0; }

    int rate(long tick) {
        return Math.toIntExact(input(tick) - output(tick));
    }

    int allowance(long tick, int limit, boolean supply) {
        int used = rate(tick);
        if (used != 0 && (used > 0) != supply) return 0;
        return Math.max(0, (limit == 0 ? Integer.MAX_VALUE : limit) - Math.abs(used));
    }

    void record(long tick, int delta, TransactionContext tx) {
        if (delta == 0) return;
        updateSnapshots(tx);
        state = new State(tick, input(tick) + Math.max(0, delta), output(tick) + Math.max(0L, -(long) delta));
    }

    @Override protected State createSnapshot() { return state; }
    @Override protected void revertToSnapshot(State saved) { state = saved; }
}
