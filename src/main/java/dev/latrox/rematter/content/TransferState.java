package dev.latrox.rematter.content;

import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Distinguish an open parent transaction from callbacks after the root has committed. */
public final class TransferState {
    private TransferState() {}

    public static boolean hasOpenTransaction() {
        return switch (Transaction.getLifecycle()) {
            case OPEN -> true;
            case NONE, ROOT_CLOSING -> false;
            case CLOSING -> throw new IllegalStateException("Cannot query a transaction while its journals are closing");
        };
    }

    /**
     * Vanilla slot predicates and ResourceHandler.isValid have no transaction parameter.
     * WorldlyContainerWrapper invokes them during a transfer and treats refusal as binding.
     * NeoForge documents this exact use for its legacy accessor. Never use it in a transfer
     * method that receives a context, and never open a second root inside a transfer.
     */
    public static @Nullable TransactionContext containerCallbackParent() {
        if (Transaction.getLifecycle() != Transaction.Lifecycle.OPEN) return null;
        @SuppressWarnings("deprecation")
        var parent = Transaction.getCurrentOpenedTransaction();
        return parent;
    }
}
