package dev.codeatlas.projects.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

public record ProjectSummary(
        UUID id,
        String name,
        @Schema(nullable = true) String description,
        SourceType sourceType,
        @Schema(nullable = true) String repositoryUrl,
        @Schema(nullable = true, description = "Branch analysed by default; null means the repository default")
        String defaultBranch,
        @Schema(nullable = true) String localPath,
        @Schema(nullable = true) LatestAnalysis latestAnalysis,
        @Schema(description = "Whether source excerpts of this project may be sent to an external AI provider")
        boolean aiExternalConsent,
        Instant createdAt,
        Instant updatedAt) {
}
