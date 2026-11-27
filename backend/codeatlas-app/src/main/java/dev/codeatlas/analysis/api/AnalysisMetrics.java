package dev.codeatlas.analysis.api;

/** Stage timings (ms) and ingestion counters of a completed run. */
public record AnalysisMetrics(
        long fetchMs,
        long extractMs,
        long inventoryMs,
        long totalMs,
        long archiveEntries,
        long extractedBytes) {
}
