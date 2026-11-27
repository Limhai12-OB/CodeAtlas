package dev.codeatlas.engine.model;

/**
 * Outcome counts for one kind of reference (call sites or type references).
 *
 * @param jdk references into the Java platform ({@code java.*}); counted but not turned into edges
 */
public record ResolutionStats(long total, long resolved, long inferred, long external, long jdk, long unresolved) {

    public static final ResolutionStats EMPTY = new ResolutionStats(0, 0, 0, 0, 0, 0);

    /** Share of references that were classified (anything but unresolved), 1.0 when there are none. */
    public double classifiedRatio() {
        return total == 0 ? 1.0 : (double) (total - unresolved) / total;
    }
}
