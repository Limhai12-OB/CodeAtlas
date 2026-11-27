package dev.codeatlas.ingestion.internal;

import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.ingestion.api.IngestionException;
import dev.codeatlas.ingestion.api.IngestionService;
import dev.codeatlas.ingestion.api.LocalSourcePolicy;
import dev.codeatlas.ingestion.api.SourceSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.stereotype.Service;

@Service
class DefaultIngestionService implements IngestionService {

    static final String FETCH = "FETCH";
    static final String EXTRACT = "EXTRACT";

    private final GitHubClient gitHub;
    private final SafeArchiveExtractor extractor;
    private final LocalSourcePolicy localPolicy;
    private final IngestionProperties properties;

    DefaultIngestionService(GitHubClient gitHub, SafeArchiveExtractor extractor, LocalSourcePolicy localPolicy,
            IngestionProperties properties) {
        this.gitHub = gitHub;
        this.extractor = extractor;
        this.localPolicy = localPolicy;
        this.properties = properties;
    }

    @Override
    public PreparedSource prepare(SourceSpec spec, Path workspace, Listener listener, CancellationToken cancel) {
        return switch (spec) {
            case SourceSpec.GitHub g -> fromGitHub(g, workspace, listener, cancel);
            case SourceSpec.Archive a -> fromArchive(a, workspace, listener, cancel);
            case SourceSpec.Local l -> fromLocal(l, listener);
        };
    }

    private PreparedSource fromGitHub(SourceSpec.GitHub spec, Path workspace, Listener listener, CancellationToken cancel) {
        listener.stage(FETCH);
        listener.onProgress(0, -1, "Resolving " + spec.repository().fullName());
        GitHubClient.RepoInfo info = gitHub.fetchRepository(spec.repository());
        if (info.isPrivate()) {
            // A server-wide token may be able to read private repositories, and that access must
            // never be shared across users. Private repositories need per-user OAuth (later milestone).
            throw new IngestionException("github-private", "Private repositories are not supported yet");
        }
        String ref = spec.ref() == null || spec.ref().isBlank() ? info.defaultBranch() : spec.ref().trim();
        String sha = gitHub.resolveCommit(spec.repository(), ref);
        cancel.throwIfCancelled();

        Path tarball = workspace.resolve("source.tar.gz");
        gitHub.downloadTarball(spec.repository(), sha, tarball, properties.ingestion().maxArchiveBytes().toBytes(),
                listener, cancel);

        listener.stage(EXTRACT);
        SafeArchiveExtractor.Result result = extractor.extract(tarball, SafeArchiveExtractor.Format.TAR_GZ,
                workspace.resolve("src"), listener, cancel);
        deleteQuietly(tarball);
        return new PreparedSource(result.root(), sha, ref, info.defaultBranch(), result.skippedLinks(), result.entries(),
                result.bytes());
    }

    private PreparedSource fromArchive(SourceSpec.Archive spec, Path workspace, Listener listener, CancellationToken cancel) {
        listener.stage(EXTRACT);
        if (!Files.isRegularFile(spec.archive())) {
            throw new IngestionException("upload-missing", "The uploaded archive is no longer available; upload it again");
        }
        SafeArchiveExtractor.Result result = extractor.extract(spec.archive(), SafeArchiveExtractor.Format.ZIP,
                workspace.resolve("src"), listener, cancel);
        return new PreparedSource(result.root(), null, null, null, result.skippedLinks(), result.entries(), result.bytes());
    }

    private PreparedSource fromLocal(SourceSpec.Local spec, Listener listener) {
        listener.stage(FETCH);
        // Re-validated at analysis time: the allow-list may have changed since the project was created.
        String real = localPolicy.validate(spec.path());
        return new PreparedSource(Path.of(real), null, null, null, 0, 0, 0);
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // the whole workspace is deleted at the end of the job anyway
        }
    }
}
