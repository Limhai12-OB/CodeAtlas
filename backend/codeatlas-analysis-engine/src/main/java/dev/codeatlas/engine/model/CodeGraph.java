package dev.codeatlas.engine.model;

import java.util.List;

/**
 * Output of the Java analyzer. Nodes are sorted by key, edges by (source, kind, target), diagnostics by
 * (file, line, category) so results are deterministic.
 *
 * @param diagnosticCounts total per category (the {@code diagnostics} list itself may be capped)
 */
public record CodeGraph(
        List<CodeNode> nodes,
        List<CodeEdge> edges,
        List<Diagnostic> diagnostics,
        java.util.Map<Diagnostic.Category, Long> diagnosticCounts,
        ResolutionStats calls,
        ResolutionStats typeReferences,
        int filesParsed,
        int filesWithErrors) {

    public CodeGraph {
        nodes = List.copyOf(nodes);
        edges = List.copyOf(edges);
        diagnostics = List.copyOf(diagnostics);
        var ordered = new java.util.EnumMap<Diagnostic.Category, Long>(Diagnostic.Category.class);
        ordered.putAll(diagnosticCounts);
        diagnosticCounts = java.util.Collections.unmodifiableMap(ordered);
    }
}
