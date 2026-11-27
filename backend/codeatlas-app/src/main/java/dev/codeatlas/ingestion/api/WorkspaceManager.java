package dev.codeatlas.ingestion.api;

import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

/** Job-private scratch directories. Always deleted when the job ends, whatever the outcome. */
public interface WorkspaceManager {

    Path create(UUID jobId);

    void delete(UUID jobId);

    /** Deletes workspaces left behind by crashed jobs (anything not in {@code activeJobIds}). */
    int sweep(Set<UUID> activeJobIds);
}
