package dev.codeatlas.analysis.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** An analysis run: its status, live progress and origin. Sent in lists and over SSE. */
public record SnapshotView(
        UUID id,
        UUID projectId,
        SnapshotStatus status,
        @Schema(description = "Pipeline stages in execution order for this source type") List<String> stages,
        Progress progress,
        boolean cancelRequested,
        @Schema(nullable = true) String ref,
        @Schema(nullable = true) String commitSha,
        @Schema(nullable = true) String sourceLabel,
        String engineVersion,
        @Schema(nullable = true) String errorMessage,
        Instant createdAt,
        @Schema(nullable = true) Instant startedAt,
        @Schema(nullable = true) Instant finishedAt) {
}
