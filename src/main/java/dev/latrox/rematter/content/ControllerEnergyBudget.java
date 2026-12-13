package dev.latrox.rematter.content;

import java.util.function.IntUnaryOperator;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** All sides and ports share this journal, including simulated and nested transfers. */
final class ControllerEnergyBudget extends SnapshotJournal<ControllerEnergyBudget.State> {
    static final int MAX_INPUT = 524_288;
    static final int TRANSMUTATION_MAX_INPUT = 1_048_576;
    static final int PRIMAL_MAX_INPUT = 4_194_304;

    static int maxInput(MachineKind kind) {
        return switch (kind) {
            case PRIMAL_REACTOR -> PRIMAL_MAX_INPUT;
            case TRANSMUTATION_REACTOR -> TRANSMUTATION_MAX_INPUT;
            default -> MAX_INPUT;
        };
    }

    record State(long tick,int total,int nativeSpent,int nativeRate){}
    private final int maxInput;
    private State state=new State(Long.MIN_VALUE,0,0,0);

    ControllerEnergyBudget() { this(MAX_INPUT); }
    ControllerEnergyBudget(int maxInput) {
        if (maxInput < 1) throw new IllegalArgumentException("Invalid controller energy limit");
        this.maxInput = maxInput;
    }

    int maxInput() { return maxInput; }

    int remaining(long tick, int nativeRate) {
        State before = state.tick() == tick ? state : new State(tick, 0, 0, 0);
        int best = Math.max(before.nativeRate(), nativeRate);
        int limit = Math.max(0, maxInput - before.total());
        if (nativeRate > 0) limit = Math.min(limit, Math.max(0, best - before.nativeSpent()));
        return limit;
    }

    int insert(long tick,int requested,int nativeRate,TransactionContext tx,IntUnaryOperator delegate) {
        if(requested<=0)return 0;
        State before=state.tick()==tick?state:new State(tick,0,0,0);
        int best=Math.max(before.nativeRate(),nativeRate);
        int limit=Math.max(0,maxInput-before.total());
        if(nativeRate>0)limit=Math.min(limit,Math.max(0,best-before.nativeSpent()));
        int allowed=Math.min(requested,limit);if(allowed==0)return 0;
        updateSnapshots(tx);
        // Reserve before calling another handler. The same controller cannot re-enter with a fresh allowance.
        state=new State(tick,before.total()+allowed,before.nativeSpent()+(nativeRate>0?allowed:0),best);
        int moved=delegate.applyAsInt(allowed);
        if(moved<0||moved>allowed)throw new IllegalStateException("Invalid energy transfer result");
        int unused=allowed-moved;
        State current=state.tick()==tick?state:new State(tick,0,0,0);
        int nextTotal=Math.max(0,current.total()-unused);
        int nextNative=Math.max(0,current.nativeSpent()-(nativeRate>0?unused:0));
        int nextRate=nextNative>0?current.nativeRate():(moved>0?best:before.nativeRate());
        state=new State(tick,nextTotal,nextNative,nextRate);
        return moved;
    }
    @Override protected State createSnapshot(){return state;}
    @Override protected void revertToSnapshot(State saved){state=saved;}
}
