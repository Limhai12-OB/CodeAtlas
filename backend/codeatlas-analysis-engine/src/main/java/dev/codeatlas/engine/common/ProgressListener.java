package dev.codeatlas.engine.common;

/**
 * Receives progress from engine stages. Implementations must be cheap and thread-safe; callers may
 * report very frequently, so throttling is the listener's job.
 */
@FunctionalInterface
public interface ProgressListener {

    ProgressListener NONE = (done, total, message) -> { };

    /**
     * @param done    units completed so far
     * @param total   total units, or {@code -1} when unknown (e.g. while walking a file tree)
     * @param message short human-readable status, may be {@code null}
     */
    void onProgress(long done, long total, String message);
}
