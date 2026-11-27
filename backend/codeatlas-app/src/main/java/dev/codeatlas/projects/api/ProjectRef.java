package dev.codeatlas.projects.api;

import java.util.UUID;

/** What other modules need to know about a project they have been authorised to act on. */
public record ProjectRef(UUID id, UUID ownerId, String name, SourceType sourceType, String repositoryUrl,
        String defaultBranch, String localPath) {
}
