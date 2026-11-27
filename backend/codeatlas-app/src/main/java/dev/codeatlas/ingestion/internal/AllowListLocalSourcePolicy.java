package dev.codeatlas.ingestion.internal;

import dev.codeatlas.ingestion.api.IngestionException;
import dev.codeatlas.ingestion.api.LocalSourcePolicy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * LOCAL projects may only point inside {@code codeatlas.ingestion.local.allowed-roots}. Paths are
 * canonicalised with {@link Path#toRealPath} (resolving symlinks and {@code ..}) before the prefix
 * check, so neither symlinks nor traversal can escape an allowed root.
 */
@Component
class AllowListLocalSourcePolicy implements LocalSourcePolicy {

    private static final Logger log = LoggerFactory.getLogger(AllowListLocalSourcePolicy.class);

    private final List<Path> allowedRoots;

    AllowListLocalSourcePolicy(IngestionProperties properties) {
        List<Path> roots = new ArrayList<>();
        for (String root : properties.ingestion().local().allowedRoots()) {
            try {
                roots.add(Path.of(root).toRealPath());
            } catch (IOException | RuntimeException e) {
                log.warn("Ignoring local allowed root '{}': it does not exist or is not accessible", root);
            }
        }
        this.allowedRoots = List.copyOf(roots);
    }

    @Override
    public boolean enabled() {
        return !allowedRoots.isEmpty();
    }

    @Override
    public String validate(String path) {
        if (!enabled()) {
            throw new IngestionException("local-disabled", "Local directory import is not enabled on this server");
        }
        Path candidate;
        try {
            candidate = Path.of(path);
        } catch (RuntimeException e) {
            throw notAllowed();
        }
        if (!candidate.isAbsolute()) {
            throw new IngestionException("local-not-absolute", "Enter an absolute directory path");
        }
        Path real;
        try {
            real = candidate.toRealPath();
        } catch (IOException e) {
            throw new IngestionException("local-not-found", "Directory not found");
        }
        if (!Files.isDirectory(real)) {
            throw new IngestionException("local-not-directory", "Path is not a directory");
        }
        boolean allowed = allowedRoots.stream().anyMatch(real::startsWith);
        if (!allowed) {
            throw notAllowed();
        }
        return real.toString();
    }

    private static IngestionException notAllowed() {
        return new IngestionException("local-not-allowed", "This directory is outside the folders the server allows");
    }
}
