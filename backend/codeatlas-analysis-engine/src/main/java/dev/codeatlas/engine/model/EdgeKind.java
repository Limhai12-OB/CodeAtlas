package dev.codeatlas.engine.model;

/** Relationship kinds produced by the engine. CONTAINS is implicit in {@link CodeNode#parentKey()}. */
public enum EdgeKind {
    IMPORTS, EXTENDS, IMPLEMENTS, CALLS, REFERENCES
}
