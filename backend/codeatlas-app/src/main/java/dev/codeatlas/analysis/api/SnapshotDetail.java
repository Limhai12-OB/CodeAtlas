package dev.codeatlas.analysis.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** A snapshot with its results. {@code summary}/{@code metrics} are present once COMPLETED. */
public record SnapshotDetail(
        SnapshotView snapshot,
        @Schema(nullable = true) InventorySummary summary,
        @Schema(nullable = true) AnalysisMetrics metrics) {
}
