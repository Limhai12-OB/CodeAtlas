package dev.codeatlas.ingestion.api;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.UUID;

/** Holds uploaded archives between upload and analysis. Files are deleted once the analysis ends. */
public interface UploadStore {

    /**
     * Validates (ZIP signature, size) and stores an uploaded archive.
     *
     * @throws IngestionException if the upload is not an acceptable archive
     */
    Path store(UUID projectId, UUID snapshotId, InputStream content);

    /** Where the archive for {@code snapshotId} is (or would be) stored. */
    Path locate(UUID projectId, UUID snapshotId);

    void delete(Path archive);

    void deleteProject(UUID projectId);
}
