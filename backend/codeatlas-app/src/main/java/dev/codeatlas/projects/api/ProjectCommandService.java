package dev.codeatlas.projects.api;

import java.util.UUID;

public interface ProjectCommandService {

    /** Creates a GITHUB or LOCAL project. Source details are validated before anything is stored. */
    ProjectRef create(UUID ownerId, CreateProject command);

    /** Creates a ZIP project; its sources arrive as an upload handled by the analysis module. */
    ProjectRef createZip(UUID ownerId, String name, String description);

    ProjectSummary update(UUID ownerId, UUID projectId, UpdateProject command);

    void delete(UUID ownerId, UUID projectId);

    record CreateProject(String name, String description, SourceType sourceType, String repositoryUrl,
            String branch, String localPath) {
    }

    /** Null fields are left unchanged; an empty description or branch clears it. */
    record UpdateProject(String name, String description, String defaultBranch, Boolean aiExternalConsent) {

        public UpdateProject(String name, String description, String defaultBranch) {
            this(name, description, defaultBranch, null);
        }
    }
}
