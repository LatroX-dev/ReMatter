package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.MatterInventory;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/**
 * Single shared NeoForge {@link SnapshotJournal} per physical Matter storage block (Drive).
 * Used across EVERY transactional entry point (Gas Pipes, direct Mekanism chemical handlers, etc.)
 * so nested/mixed transactions always snapshot the physical cell set once per depth and restore
 * in-place on abort — eliminating void-cell loss, cell shifting, and multi-journal desync.
 */
public final class MatterStoreJournal extends SnapshotJournal<MatterStoreJournal.State> {
    private final Supplier<? extends @Nullable MatterStore> inventory;
    private final Runnable onCommit;
    private @Nullable List<MatterInventory> transactionMembers;

    public MatterStoreJournal(Supplier<? extends @Nullable MatterStore> inventory, Runnable onCommit) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.onCommit = Objects.requireNonNull(onCommit, "onCommit");
    }

    /**
     * Returns the live {@link MatterStore} if it is still bound to the same physical cell set as when
     * the outermost transaction began; returns {@code null} if unavailable or rebound mid-transaction.
     */
    public @Nullable MatterStore currentInventory() {
        MatterStore current = inventory.get();
        if (current == null) return null;
        if (isInTransaction() && (transactionMembers == null || !current.members().equals(transactionMembers))) {
            return null;
        }
        return current;
    }

    /** Captures a full in-place snapshot of all bound cells at the current transaction depth before mutation. */
    public @Nullable MatterStore prepareForMutation(TransactionContext tx) {
        Objects.requireNonNull(tx, "transaction");
        MatterStore current = currentInventory();
        if (current == null) return null;
        updateSnapshots(tx);
        return currentInventory();
    }

    /** Computes how much of {@code key} fits into {@code store}'s finite members without overflowing. */
    public static long insertable(MatterStore store, SubstanceKey key, long maximum) {
        if (maximum <= 0L) return 0L;
        long capacity = 0L;
        var members = store.members();
        for (int i = 0; i < members.size(); i++) {
            var member = members.get(i);
            if (!store.canDepositMember(i, key) || !member.hasTypeSpace(Map.of(), Map.of(key, 1L))) continue;
            long add = Math.min(maximum - capacity, member.freeSpace());
            capacity += add;
            if (capacity == maximum) break;
        }
        return capacity;
    }

    /** Transactionally inserts {@code key} into the live store, respecting overflow void cells safely. */
    public long insert(SubstanceKey key, long amount, TransactionContext tx) {
        Objects.requireNonNull(tx, "transaction");
        if (key == null || amount <= 0L) return 0L;
        MatterStore target = currentInventory();
        if (target == null) return 0L;
        long accepted = target.voidsOverflow(key) ? amount : insertable(target, key, amount);
        if (accepted <= 0L) return 0L;
        target = prepareForMutation(tx);
        if (target == null) return 0L;
        return target.apply(Map.of(), Map.of(key, accepted)) ? accepted : 0L;
    }

    /** Transactionally extracts {@code key} from the live store. */
    public long extract(SubstanceKey key, long amount, TransactionContext tx) {
        Objects.requireNonNull(tx, "transaction");
        if (key == null || amount <= 0L) return 0L;
        MatterStore source = currentInventory();
        if (source == null) return 0L;
        long available = Math.min(amount, source.amount(key));
        if (available <= 0L) return 0L;
        source = prepareForMutation(tx);
        if (source == null) return 0L;
        return source.apply(Map.of(key, available), Map.of()) ? available : 0L;
    }

    @Override
    protected State createSnapshot() {
        MatterStore current = Objects.requireNonNull(inventory.get(), "Storage is unavailable");
        transactionMembers = List.copyOf(current.members());
        if (transactionMembers.isEmpty()) {
            return new State(null, null, null);
        }
        long[] revisions = new long[transactionMembers.size()];
        for (int i = 0; i < transactionMembers.size(); i++) {
            revisions[i] = transactionMembers.get(i).storageRevision();
        }
        var owners = new MatterNetworkInventory(transactionMembers);
        return new State(owners, owners.snapshot(), revisions);
    }

    @Override
    protected void revertToSnapshot(State state) {
        if (state.inventory() != null && state.snapshot() != null) {
            state.inventory().restoreInPlace(state.snapshot(), state.revisions());
        }
    }

    @Override
    protected void onRootCommit(State originalState) {
        onCommit.run();
    }

    public record State(@Nullable MatterNetworkInventory inventory,
                        MatterNetworkInventory.@Nullable Snapshot snapshot,
                        long @Nullable [] revisions) {}
}
