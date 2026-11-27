package dev.codeatlas.graph.api;

import dev.codeatlas.engine.model.CodeGraph;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Persists an analysed snapshot: source files, nodes, edges and diagnostics. Must be called inside the
 * transaction that completes the snapshot, so a snapshot is never visible half-stored.
 */
public interface GraphStore {

    /**
     * @param root  directory the sources were analysed from (still present while this runs)
     * @param files text files to store for previews and evidence, in priority order
     */
    PersistResult persist(UUID snapshotId, Path root, List<SourceFile> files, CodeGraph graph);

    record SourceFile(String path, String language, long sizeBytes) {
    }

    /**
     * @param skippedFiles files not stored because the per-snapshot source budget was reached
     */
    record PersistResult(int files, int skippedFiles, long storedBytes, int nodes, int edges, int diagnostics,
            long elapsedMs) {
    }
}
