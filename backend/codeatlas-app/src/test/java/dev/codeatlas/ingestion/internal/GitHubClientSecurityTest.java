package dev.codeatlas.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.IngestionException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/**
 * M9 security review (SSRF): the tarball download follows redirects only to allow-listed hosts, and the server
 * token goes to the API host only. "127.0.0.1" plays the API, "localhost" a download host: same machine,
 * different host names.
 */
class GitHubClientSecurityTest {

    static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    static final GitHubRepositoryRef REPO = GitHubRepositoryRef.parse("https://github.com/acme/shop");

    HttpServer api;
    HttpServer download;
    final List<String> apiAuth = new CopyOnWriteArrayList<>();
    final List<String> downloadRequests = new CopyOnWriteArrayList<>();
    volatile String redirectTo;

    @TempDir
    Path dir;

    @BeforeEach
    void servers() throws IOException {
        download = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        download.createContext("/", ex -> {
            downloadRequests.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            byte[] body = "tarball".getBytes();
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        download.start();
        api = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        api.createContext("/", ex -> {
            apiAuth.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            ex.getResponseHeaders().add("Location", redirectTo);
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        api.start();
    }

    @AfterEach
    void stop() {
        api.stop(0);
        download.stop(0);
    }

    GitHubClient client(List<String> allowedHosts) {
        return new GitHubClient(new IngestionProperties.GitHub(URI.create("http://127.0.0.1:" + api.getAddress().getPort()),
                allowedHosts, "server-secret-token", Duration.ofSeconds(2), Duration.ofSeconds(5)), JsonMapper.builder().build());
    }

    void fetch(GitHubClient client, long maxBytes) {
        client.downloadTarball(REPO, SHA, dir.resolve("repo.tar.gz"), maxBytes, ProgressListener.NONE, CancellationToken.NONE);
    }

    @Test
    void redirectsToHostsOutsideTheAllowListAreRefusedBeforeAnyRequest() {
        redirectTo = "http://localhost:" + download.getAddress().getPort() + "/internal-admin";
        assertThatThrownBy(() -> fetch(client(List.of("codeload.github.com")), 1000))
                .isInstanceOf(IngestionException.class).hasMessageContaining("unexpected host");
        assertThat(downloadRequests).isEmpty();
    }

    @Test
    void nonHttpRedirectsAreRefused() {
        redirectTo = "file:///etc/passwd";
        assertThatThrownBy(() -> fetch(client(List.of("localhost")), 1000))
                .isInstanceOf(IngestionException.class).hasMessageContaining("unexpected host");
    }

    @Test
    void theServerTokenNeverLeavesTheApiHost() throws IOException {
        redirectTo = "http://localhost:" + download.getAddress().getPort() + "/tarball";
        fetch(client(List.of("localhost")), 1000);
        assertThat(apiAuth).containsExactly("Bearer server-secret-token");
        assertThat(downloadRequests).containsExactly("null"); // no Authorization header at the download host
        assertThat(Files.readString(dir.resolve("repo.tar.gz"))).isEqualTo("tarball");
    }

    @Test
    void downloadsLargerThanTheCapAreRefused() {
        redirectTo = "http://localhost:" + download.getAddress().getPort() + "/tarball";
        assertThatThrownBy(() -> fetch(client(List.of("localhost")), 3)).isInstanceOf(IngestionException.class);
    }
}
