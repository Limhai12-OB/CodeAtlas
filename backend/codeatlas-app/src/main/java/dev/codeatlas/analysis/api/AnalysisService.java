package dev.codeatlas.analysis.api;

import java.io.InputStream;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Starts, inspects and cancels analyses. Every method is scoped to the requesting owner. */
public interface AnalysisService {

    /** Queues an analysis of a GITHUB or LOCAL project. {@code ref} overrides the default branch. */
    StartedAnalysis start(UUID ownerId, UUID projectId, String ref);

    /** Stores an uploaded ZIP for an existing ZIP project and queues its analysis. */
    StartedAnalysis startWithUpload(UUID ownerId, UUID projectId, InputStream archive, String fileName);

    /** Creates a ZIP project from an upload and queues its first analysis, atomically. */
    StartedAnalysis importZip(UUID ownerId, String name, String description, InputStream archive, String fileName);

    List<SnapshotView> list(UUID ownerId, UUID projectId);

    SnapshotDetail get(UUID ownerId, UUID snapshotId);

    SnapshotView cancel(UUID ownerId, UUID snapshotId);

    /** Ownership check for streaming endpoints; returns the current view. */
    SnapshotView requireOwned(UUID ownerId, UUID snapshotId);

    /** Unscoped bulk read for the event broadcaster (callers must have authorised each id). */
    List<SnapshotView> views(Collection<UUID> snapshotIds);
}
