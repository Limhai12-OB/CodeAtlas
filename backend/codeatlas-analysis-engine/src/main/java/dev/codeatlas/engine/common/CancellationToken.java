package dev.codeatlas.engine.common;

/**
 * Cooperative cancellation. Long-running engine stages call {@link #throwIfCancelled()} between
 * units of work (files, stages) so a cancelled or timed-out analysis stops promptly.
 */
@FunctionalInterface
public interface CancellationToken {

    CancellationToken NONE = () -> false;

    boolean isCancelled();

    default void throwIfCancelled() {
        if (isCancelled()) {
            throw new AnalysisCancelledException();
        }
    }
}
