package dev.codeatlas.ingestion.api;

import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import java.nio.file.Path;

/** Turns a {@link SourceSpec} into a directory the analysis engine can read. */
public interface IngestionService {

    /**
     * @param workspace empty job-private directory; downloads and extracted files go here
     * @throws IngestionException for expected, user-explainable failures
     */
    PreparedSource prepare(SourceSpec spec, Path workspace, Listener listener, CancellationToken cancel);

    /** Ingestion stages: {@code FETCH} (download/resolve) and {@code EXTRACT} (archive extraction). */
    interface Listener extends ProgressListener {
        void stage(String stage);
    }

    /**
     * @param root           directory to analyse
     * @param commitSha      exact commit for GitHub sources, otherwise null
     * @param ref            branch/tag that was resolved, otherwise null
     * @param defaultBranch  repository default branch for GitHub sources, otherwise null
     * @param skippedLinks   symbolic/hard links in the archive that were not extracted
     */
    record PreparedSource(Path root, String commitSha, String ref, String defaultBranch, long skippedLinks,
            long archiveEntries, long extractedBytes) {
    }
}
