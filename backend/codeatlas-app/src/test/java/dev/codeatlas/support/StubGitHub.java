package dev.codeatlas.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

/**
 * In-process fake of the GitHub REST endpoints CodeAtlas uses: repository metadata, ref → SHA, and the
 * tarball redirect to a "codeload" path. Tests register repositories; nothing touches the network.
 */
public final class StubGitHub {

    public static final StubGitHub INSTANCE = new StubGitHub();

    public record Repo(String defaultBranch, boolean isPrivate, String sha, byte[] tarball, long delayPerChunkMs) {
    }

    private final HttpServer server;
    private final Map<String, Repo> repos = new ConcurrentHashMap<>();

    private StubGitHub() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String apiUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void register(String fullName, Repo repo) {
        repos.put(fullName, repo);
    }

    private void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String[] p = path.split("/");
        try (ex) {
            if (p.length >= 4 && p[1].equals("repos")) {
                Repo repo = repos.get(p[2] + "/" + p[3]);
                if (repo == null) {
                    respond(ex, 404, "{\"message\":\"Not Found\"}");
                } else if (p.length == 4) {
                    respond(ex, 200, "{\"default_branch\":\"%s\",\"private\":%s,\"size\":10}"
                            .formatted(repo.defaultBranch(), repo.isPrivate()));
                } else if (p[4].equals("commits")) {
                    String ref = path.substring(path.indexOf("/commits/") + "/commits/".length());
                    if (ref.equals(repo.defaultBranch()) || ref.equals(repo.sha())) {
                        respond(ex, 200, repo.sha());
                    } else {
                        respond(ex, 422, "{\"message\":\"No commit found\"}");
                    }
                } else if (p[4].equals("tarball")) {
                    ex.getResponseHeaders().add("Location", apiUrl() + "/codeload/" + p[2] + "/" + p[3] + "/" + p[5]);
                    ex.sendResponseHeaders(302, -1);
                } else {
                    respond(ex, 404, "{}");
                }
            } else if (p.length >= 4 && p[1].equals("codeload")) {
                Repo repo = repos.get(p[2] + "/" + p[3]);
                streamTarball(ex, repo);
            } else {
                respond(ex, 404, "{}");
            }
        }
    }

    private static void streamTarball(HttpExchange ex, Repo repo) throws IOException {
        ex.sendResponseHeaders(200, repo.delayPerChunkMs() > 0 ? 0 : repo.tarball().length);
        try (OutputStream out = ex.getResponseBody()) {
            int chunk = repo.delayPerChunkMs() > 0 ? 1024 : repo.tarball().length;
            for (int i = 0; i < repo.tarball().length; i += chunk) {
                out.write(repo.tarball(), i, Math.min(chunk, repo.tarball().length - i));
                out.flush();
                if (repo.delayPerChunkMs() > 0) {
                    Thread.sleep(repo.delayPerChunkMs());
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException clientWentAway) {
            // expected when the analysis is cancelled mid-download
        }
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, bytes.length);
        ex.getResponseBody().write(bytes);
    }

    /** Builds a GitHub-style tarball ({@code <owner>-<repo>-<sha>/...}) from path → content pairs. */
    public static byte[] tarball(String topDir, Map<String, String> files) {
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            try (TarArchiveOutputStream tar = new TarArchiveOutputStream(new GzipCompressorOutputStream(bytes))) {
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
                for (Map.Entry<String, String> f : files.entrySet()) {
                    byte[] content = f.getValue().getBytes(StandardCharsets.UTF_8);
                    TarArchiveEntry e = new TarArchiveEntry(topDir + "/" + f.getKey());
                    e.setSize(content.length);
                    tar.putArchiveEntry(e);
                    tar.write(content);
                    tar.closeArchiveEntry();
                }
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
