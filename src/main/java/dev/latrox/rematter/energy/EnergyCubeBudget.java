package dev.latrox.rematter.energy;

import java.util.function.IntUnaryOperator;
import net.neoforged.neoforge.transfer.TransferPreconditions;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;

/** One rollback-aware allowance is shared by every face, callback and item slot of a physical cube. */
public final class EnergyCubeBudget extends SnapshotJournal<EnergyCubeBudget.State> {
    record State(long tick,int spent){}
    private final int rate;
    private State state=new State(Long.MIN_VALUE,0);
    EnergyCubeBudget(int rate){if(rate<=0)throw new IllegalArgumentException("Positive energy rate required");this.rate=rate;}
    int remaining(long tick){return rate-(state.tick==tick?state.spent:0);}
    int transfer(long tick,int requested,TransactionContext transaction,IntUnaryOperator operation){
        TransferPreconditions.checkNonNegative(requested);
        int allowed=Math.min(requested,remaining(tick));
        if(allowed==0)return 0;
        int previous=state.tick==tick?state.spent:0;
        updateSnapshots(transaction);
        // Reserve before calling external code, so re-entry cannot borrow this same allowance again.
        state=new State(tick,previous+allowed);
        int moved=operation.applyAsInt(allowed);
        if(moved<0||moved>allowed)throw new IllegalStateException("Energy handler violated its offered amount");
        // Nested calls may have spent the unreserved part while the operation ran.
        state=new State(tick,state.spent-(allowed-moved));
        return moved;
    }
    @Override protected State createSnapshot(){return state;}
    @Override protected void revertToSnapshot(State saved){state=saved;}

    /**
     * Pure exact water-filling allocator across multiple Charge Slots so a nearly full slot
     * never causes internally usable FE to spill out to external cables (P2-02).
     */
    public static int[] allocateFairly(int totalAvailable, int[] capacities) {
        int n = capacities.length;
        int[] alloc = new int[n];
        boolean[] done = new boolean[n];
        int remaining = Math.max(0, totalAvailable);
        int active = 0;
        for (int i = 0; i < n; i++) {
            if (capacities[i] > 0) active++;
            else done[i] = true;
        }
        // Saturate every slot whose full capacity is at or below the current equal share.
        boolean progressed = true;
        while (progressed && remaining > 0 && active > 0) {
            progressed = false;
            int share = remaining / active;
            for (int i = 0; i < n; i++) {
                if (!done[i] && capacities[i] <= share) {
                    alloc[i] = capacities[i];
                    remaining -= capacities[i];
                    done[i] = true;
                    active--;
                    progressed = true;
                }
            }
        }
        // Every remaining active slot satisfies capacities[i] >= share + 1, so one pass divides remaining evenly.
        if (remaining > 0 && active > 0) {
            int share = remaining / active;
            int extra = remaining % active;
            for (int i = 0; i < n && remaining > 0; i++) {
                if (done[i]) continue;
                int take = share + (extra > 0 ? 1 : 0);
                if (extra > 0) extra--;
                alloc[i] = take;
                remaining -= take;
            }
        }
        return alloc;
    }
}
