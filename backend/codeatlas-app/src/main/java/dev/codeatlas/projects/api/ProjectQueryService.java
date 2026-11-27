package dev.codeatlas.projects.api;

import java.util.List;
import java.util.UUID;

/** Read access to projects. Every method is scoped to the requesting user. */
public interface ProjectQueryService {

    List<ProjectSummary> listForOwner(UUID ownerId);
}
