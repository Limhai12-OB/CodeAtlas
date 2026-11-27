package dev.codeatlas.ingestion.internal;

import dev.codeatlas.ingestion.api.IngestionException;
import dev.codeatlas.ingestion.api.UploadStore;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Stores uploads at {@code <storage>/uploads/<projectId>/<snapshotId>.zip}. File names come from
 * server-generated UUIDs only; the client's file name is never used as a path.
 */
@Component
class FileUploadStore implements UploadStore {

    private static final byte[] ZIP_LOCAL_HEADER = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] ZIP_EMPTY = {0x50, 0x4B, 0x05, 0x06};

    private final Path uploads;
    private final long maxBytes;

    FileUploadStore(IngestionProperties properties) {
        this.uploads = properties.storage().root().toAbsolutePath().normalize().resolve("uploads");
        this.maxBytes = properties.ingestion().maxArchiveBytes().toBytes();
    }

    @Override
    public Path store(UUID projectId, UUID snapshotId, InputStream content) {
        Path target = locate(projectId, snapshotId);
        Path dir = target.getParent();
        try (InputStream in = new BufferedInputStream(content)) {
            in.mark(4);
            byte[] magic = in.readNBytes(4);
            in.reset();
            if (!Arrays.equals(magic, ZIP_LOCAL_HEADER) && !Arrays.equals(magic, ZIP_EMPTY)) {
                throw new IngestionException("upload-not-zip", "Only .zip archives are supported");
            }
            Files.createDirectories(dir);
            long total = 0;
            byte[] buffer = new byte[64 * 1024];
            try (OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > maxBytes) {
                        throw new IngestionException("upload-too-large",
                                "Archive is larger than " + (maxBytes / (1024 * 1024)) + " MB");
                    }
                    out.write(buffer, 0, n);
                }
            }
            return target;
        } catch (IngestionException e) {
            delete(target);
            throw e;
        } catch (IOException e) {
            delete(target);
            throw new UncheckedIOException("Could not store upload", e);
        }
    }

    @Override
    public Path locate(UUID projectId, UUID snapshotId) {
        return uploads.resolve(projectId.toString()).resolve(snapshotId + ".zip");
    }

    @Override
    public void delete(Path archive) {
        try {
            Files.deleteIfExists(archive);
        } catch (IOException ignored) {
            // best effort; project deletion removes the directory
        }
    }

    @Override
    public void deleteProject(UUID projectId) {
        try {
            FileTrees.deleteRecursively(uploads.resolve(projectId.toString()));
        } catch (IOException ignored) {
            // best effort
        }
    }
}
