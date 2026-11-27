package dev.codeatlas.ingestion.api;

/** Decides which server directories LOCAL projects may analyse. */
public interface LocalSourcePolicy {

    boolean enabled();

    /**
     * Resolves {@code path} (following symlinks) and checks it lies inside an allowed root.
     *
     * @return the canonical path
     * @throws IngestionException if local import is disabled or the path is not allowed
     */
    String validate(String path);
}
