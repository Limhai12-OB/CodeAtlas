package dev.codeatlas.projects.api;

import java.util.List;
import java.util.UUID;

/** Read access to projects. Every method is scoped to the requesting user. */
public interface ProjectQueryService {

    List<ProjectSummary> listForOwner(UUID ownerId);

    /** @throws dev.codeatlas.shared.error.ApiException 404 if missing or not owned by {@code ownerId} */
    ProjectSummary get(UUID ownerId, UUID projectId);

    /**
     * Authorisation gate for other modules.
     *
     * @throws dev.codeatlas.shared.error.ApiException 404 if missing or not owned by {@code ownerId}
     */
    ProjectRef requireOwned(UUID ownerId, UUID projectId);
}
