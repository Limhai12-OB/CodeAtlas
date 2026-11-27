package dev.codeatlas.ingestion.api;

import java.nio.file.Path;

/** Where the sources of one analysis come from. */
public sealed interface SourceSpec {

    /** Public GitHub repository; {@code ref} null means the default branch. */
    record GitHub(GitHubRepositoryRef repository, String ref) implements SourceSpec {
    }

    /** Previously uploaded ZIP archive stored by {@link UploadStore}. */
    record Archive(Path archive) implements SourceSpec {
    }

    /** Directory on the server, inside a configured allowed root. Analysed in place, read-only. */
    record Local(String path) implements SourceSpec {
    }
}
