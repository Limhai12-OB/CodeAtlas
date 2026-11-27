package dev.codeatlas.projects.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** Most recent analysis of a project, as shown in project lists. */
public record LatestAnalysis(
        UUID snapshotId,
        String status,
        @Schema(nullable = true) String commitSha,
        Instant createdAt,
        @Schema(nullable = true) Instant finishedAt) {
}
