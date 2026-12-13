package dev.latrox.rematter.research;

/**
 * Expected persistence, I/O, or journal-capacity failure from the durable research authority.
 * Extends {@link IllegalStateException} for caller compatibility while allowing machine ticks
 * and actions to fail closed without crashing the server tick loop.
 */
public final class ResearchPersistenceException extends IllegalStateException {
    public ResearchPersistenceException(String message) {
        super(message);
    }

    public ResearchPersistenceException(String message, Throwable cause) {
        super(message, cause);
    }
}
