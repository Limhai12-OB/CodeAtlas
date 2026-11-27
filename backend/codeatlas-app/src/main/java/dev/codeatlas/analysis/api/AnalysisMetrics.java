package dev.codeatlas.analysis.api;

/** Stage timings (ms) and size counters of a completed run. */
public record AnalysisMetrics(
        long fetchMs,
        long extractMs,
        long inventoryMs,
        long parseMs,
        long resolveMs,
        long frameworksMs,
        long persistMs,
        long totalMs,
        long archiveEntries,
        long extractedBytes,
        long graphNodes,
        long graphEdges,
        long storedFiles,
        long storedSourceBytes) {
}
