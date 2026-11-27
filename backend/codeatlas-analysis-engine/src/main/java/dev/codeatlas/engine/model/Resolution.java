package dev.codeatlas.engine.model;

/**
 * How a relationship's target was established. Ordered from strongest to weakest so merged edges keep
 * the strongest evidence.
 *
 * <ul>
 *   <li>{@link #RESOLVED}: exact resolution (symbol solver or an unambiguous import/declaration)</li>
 *   <li>{@link #INFERRED}: deterministic heuristic (e.g. receiver type inferred, method matched by name/arity)</li>
 *   <li>{@link #EXTERNAL}: target is outside the repository (a library type)</li>
 * </ul>
 * Unresolvable references never become edges; they are reported as diagnostics.
 */
public enum Resolution {
    RESOLVED, INFERRED, EXTERNAL;

    public Resolution strongest(Resolution other) {
        return compareTo(other) <= 0 ? this : other;
    }
}
