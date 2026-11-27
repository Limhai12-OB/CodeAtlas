package dev.codeatlas.engine.inventory;

/** The repository exceeds a configured inventory limit. The message is safe to show to users. */
public final class InventoryLimitExceededException extends RuntimeException {

    public InventoryLimitExceededException(String message) {
        super(message);
    }
}
