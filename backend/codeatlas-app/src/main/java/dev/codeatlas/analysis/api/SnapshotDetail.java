package dev.codeatlas.analysis.api;

import io.swagger.v3.oas.annotations.media.Schema;

/** A snapshot with its results. {@code summary}, {@code code} and {@code metrics} are present once COMPLETED. */
public record SnapshotDetail(
        SnapshotView snapshot,
        @Schema(nullable = true) InventorySummary summary,
        @Schema(nullable = true) CodeSummary code,
        @Schema(nullable = true) AnalysisMetrics metrics) {
}
