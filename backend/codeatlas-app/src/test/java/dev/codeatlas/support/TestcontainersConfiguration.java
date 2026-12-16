package dev.codeatlas.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared integration-test environment: real PostgreSQL (same pgvector image as docker compose), temp
 * storage, a local-import allow-list and the stub GitHub server. Every IT imports this one class, so
 * they all share a single Spring context and container.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final DockerImageName POSTGRES_IMAGE =
            DockerImageName.parse("pgvector/pgvector:pg17").asCompatibleSubstituteFor("postgres");

    /** {@code -Dcodeatlas.acceptance=true} enables network acceptance tests against real GitHub. */
    public static final boolean ACCEPTANCE = Boolean.getBoolean("codeatlas.acceptance");

    /** Directory LOCAL projects may point into during tests. */
    public static final Path LOCAL_ROOT = tempDir("codeatlas-local-");
    private static final Path STORAGE_ROOT = tempDir("codeatlas-storage-");

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgresContainer() {
        return new PostgreSQLContainer(POSTGRES_IMAGE);
    }

    @Bean
    DynamicPropertyRegistrar codeAtlasTestProperties() {
        return registry -> {
            registry.add("codeatlas.storage.root", STORAGE_ROOT::toString);
            registry.add("codeatlas.ingestion.local.allowed-roots", LOCAL_ROOT::toString);
            if (!ACCEPTANCE) { // acceptance runs talk to the real GitHub API
                registry.add("codeatlas.ingestion.github.api-url", StubGitHub.INSTANCE::apiUrl);
                registry.add("codeatlas.ingestion.github.allowed-download-hosts", () -> "127.0.0.1");
            }
            registry.add("codeatlas.testing.targets", StubTarget.INSTANCE::url);
            registry.add("codeatlas.testing.request-timeout", () -> "3s");
            registry.add("codeatlas.worker.poll-interval", () -> "200ms");
            registry.add("codeatlas.worker.heartbeat-interval", () -> "300ms");
        };
    }

    public static Path storageRoot() {
        return STORAGE_ROOT;
    }

    private static Path tempDir(String prefix) {
        try {
            return Files.createTempDirectory(prefix).toRealPath();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
