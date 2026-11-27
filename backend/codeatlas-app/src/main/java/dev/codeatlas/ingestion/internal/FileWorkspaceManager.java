package dev.codeatlas.ingestion.internal;

import dev.codeatlas.ingestion.api.WorkspaceManager;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class FileWorkspaceManager implements WorkspaceManager {

    private static final Logger log = LoggerFactory.getLogger(FileWorkspaceManager.class);

    private final Path workspaces;

    FileWorkspaceManager(IngestionProperties properties) {
        this.workspaces = properties.storage().root().toAbsolutePath().normalize().resolve("workspaces");
    }

    @Override
    public Path create(UUID jobId) {
        Path dir = workspaces.resolve(jobId.toString());
        try {
            FileTrees.deleteRecursively(dir);
            return Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not create workspace", e);
        }
    }

    @Override
    public void delete(UUID jobId) {
        try {
            FileTrees.deleteRecursively(workspaces.resolve(jobId.toString()));
        } catch (IOException e) {
            log.warn("Could not delete workspace for job {}", jobId, e);
        }
    }

    @Override
    public int sweep(Set<UUID> activeJobIds) {
        if (!Files.isDirectory(workspaces)) {
            return 0;
        }
        int removed = 0;
        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(workspaces)) {
            for (Path dir : dirs) {
                UUID id;
                try {
                    id = UUID.fromString(dir.getFileName().toString());
                } catch (IllegalArgumentException notOurs) {
                    continue;
                }
                if (!activeJobIds.contains(id)) {
                    FileTrees.deleteRecursively(dir);
                    removed++;
                }
            }
        } catch (IOException e) {
            log.warn("Workspace sweep failed", e);
        }
        return removed;
    }
}
