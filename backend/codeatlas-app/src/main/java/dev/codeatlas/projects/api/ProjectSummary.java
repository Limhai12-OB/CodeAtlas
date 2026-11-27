package dev.codeatlas.projects.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/** List-view representation of a project. Latest-snapshot status is added in M2. */
public record ProjectSummary(
        UUID id,
        String name,
        @Schema(nullable = true) String description,
        SourceType sourceType,
        @Schema(nullable = true) String repositoryUrl,
        @Schema(nullable = true) String defaultBranch,
        Instant createdAt,
        Instant updatedAt) {
}
