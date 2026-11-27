package dev.codeatlas.projects.api;

import java.util.UUID;

/** Published after a project (and, by cascade, its snapshots) has been deleted. */
public record ProjectDeletedEvent(UUID projectId) {
}
