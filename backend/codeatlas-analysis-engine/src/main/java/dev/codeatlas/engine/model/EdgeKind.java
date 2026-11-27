package dev.codeatlas.engine.model;

/**
 * Relationship kinds produced by the engine. CONTAINS is implicit in {@link CodeNode#parentKey()}.
 *
 * <ul>
 *   <li>{@link #INJECTS}: a Spring bean receives another bean (field, constructor, setter, {@code @Bean} parameter)</li>
 *   <li>{@link #EXPOSES}: a handler method serves an HTTP endpoint</li>
 *   <li>{@link #MAPS_TO}: a JPA entity is stored in a table</li>
 *   <li>{@link #ASSOCIATES}: a JPA association between entities ({@code @OneToMany}, ...)</li>
 * </ul>
 */
public enum EdgeKind {
    IMPORTS, EXTENDS, IMPLEMENTS, CALLS, REFERENCES, INJECTS, EXPOSES, MAPS_TO, ASSOCIATES;

    /** Kinds that express a code dependency (used for dependency views and cycle detection). */
    public boolean isDependency() {
        return this != EXPOSES && this != MAPS_TO;
    }
}
