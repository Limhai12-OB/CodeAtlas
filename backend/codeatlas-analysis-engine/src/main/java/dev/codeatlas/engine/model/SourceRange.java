package dev.codeatlas.engine.model;

/** 1-based, inclusive line/column range in a repository file. */
public record SourceRange(int startLine, int startColumn, int endLine, int endColumn) {
}
