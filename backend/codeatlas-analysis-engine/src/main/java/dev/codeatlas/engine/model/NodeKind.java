package dev.codeatlas.engine.model;

/**
 * Kinds of code nodes (docs/02-analysis-engine.md §5). Spring roles (controller, service, ...) are
 * attributes of type nodes ({@code role}, {@code layer}), not kinds. ENDPOINT and TABLE come from the
 * Spring detector; like EXTERNAL they sit outside the containment tree.
 */
public enum NodeKind {
    MODULE, PACKAGE, CLASS, INTERFACE, ENUM, RECORD, ANNOTATION, METHOD, CONSTRUCTOR, FIELD, EXTERNAL, ENDPOINT, TABLE;

    public boolean isType() {
        return this == CLASS || this == INTERFACE || this == ENUM || this == RECORD || this == ANNOTATION;
    }

    public boolean isMember() {
        return this == METHOD || this == CONSTRUCTOR || this == FIELD;
    }
}
