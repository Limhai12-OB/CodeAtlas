package dev.codeatlas.graph.api;

import java.util.UUID;

/**
 * Authorises reads of a snapshot's graph. Implemented by the analysis module (which owns snapshots and
 * depends on this module), so the graph module stays free of a dependency cycle.
 */
public interface SnapshotAccess {

    /** @throws dev.codeatlas.shared.error.ApiException 404 when the snapshot is missing or not owned */
    void requireReadable(UUID ownerId, UUID snapshotId);
}
