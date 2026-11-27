package dev.codeatlas.engine.common;

/** Thrown when a {@link CancellationToken} reports cancellation. Not an error. */
public final class AnalysisCancelledException extends RuntimeException {

    public AnalysisCancelledException() {
        super("Analysis cancelled", null, false, false);
    }
}
