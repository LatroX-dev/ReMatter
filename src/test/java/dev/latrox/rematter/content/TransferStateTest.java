package dev.latrox.rematter.content;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import net.neoforged.neoforge.transfer.transaction.SnapshotJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.junit.jupiter.api.Test;

class TransferStateTest {
    @Test
    void nestedTransactionsBlockIndependentActionsUntilTheRootHasCommitted() {
        List<Transaction.Lifecycle> events = new ArrayList<>();
        var journal = new SnapshotJournal<Boolean>() {
            @Override protected Boolean createSnapshot() { return false; }
            @Override protected void revertToSnapshot(Boolean ignored) { fail("Unexpected rollback"); }
            @Override protected void onRootCommit(Boolean ignored) {
                events.add(Transaction.getLifecycle());
                assertFalse(TransferState.hasOpenTransaction());
            }
        };
        assertFalse(TransferState.hasOpenTransaction());
        try (var root = Transaction.openRoot()) {
            assertTrue(TransferState.hasOpenTransaction());
            try (var inner = Transaction.open(root)) {
                assertTrue(TransferState.hasOpenTransaction());
                journal.updateSnapshots(inner);
                inner.commit();
            }
            assertTrue(TransferState.hasOpenTransaction());
            assertTrue(events.isEmpty());
            root.commit();
        }
        assertEquals(List.of(Transaction.Lifecycle.ROOT_CLOSING), events);
        assertFalse(TransferState.hasOpenTransaction());
    }

    @Test
    void rollbackDoesNotPermitAReentrantTransactionQuery() {
        List<Transaction.Lifecycle> events = new ArrayList<>();
        var journal = new SnapshotJournal<Boolean>() {
            @Override protected Boolean createSnapshot() { return true; }
            @Override protected void revertToSnapshot(Boolean ignored) {
                events.add(Transaction.getLifecycle());
                assertThrows(IllegalStateException.class, TransferState::hasOpenTransaction);
            }
        };
        try (var tx = Transaction.openRoot()) {
            journal.updateSnapshots(tx);
        }
        assertEquals(List.of(Transaction.Lifecycle.CLOSING), events);
        assertFalse(TransferState.hasOpenTransaction());
    }
}
