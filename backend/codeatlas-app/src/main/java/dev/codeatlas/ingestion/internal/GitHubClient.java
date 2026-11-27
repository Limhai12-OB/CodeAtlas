package dev.codeatlas.ingestion.internal;

import dev.codeatlas.engine.common.CancellationToken;
import dev.codeatlas.engine.common.ProgressListener;
import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.IngestionException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Minimal GitHub REST client for public repositories.
 *
 * <ul>
 *   <li>URLs are built from validated {@link GitHubRepositoryRef} parts only (no user-supplied URLs).</li>
 *   <li>Redirects are followed manually and only to allow-listed hosts (the tarball redirects to codeload).</li>
 *   <li>The optional server token is sent to the API host only, never to redirect targets.</li>
 *   <li>Downloads are streamed to disk with a byte cap, a wall-clock limit and cancellation checks.</li>
 * </ul>
 */
final class GitHubClient {

    private static final Logger log = LoggerFactory.getLogger(GitHubClient.class);
    private static final int MAX_REDIRECTS = 5;
    private static final String USER_AGENT = "CodeAtlas";

    record RepoInfo(String defaultBranch, boolean isPrivate, long sizeKb) {
    }

    private final HttpClient http;
    private final URI apiUrl;
    private final List<String> allowedHosts;
    private final String token;
    private final Duration downloadTimeout;
    private final JsonMapper json;

    GitHubClient(IngestionProperties.GitHub config, JsonMapper json) {
        this.http = HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.apiUrl = URI.create(config.apiUrl().toString().replaceAll("/+$", ""));
        this.allowedHosts = config.allowedDownloadHosts().stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
        this.token = config.hasToken() ? config.token().trim() : null;
        this.downloadTimeout = config.downloadTimeout();
        this.json = json;
    }

    RepoInfo fetchRepository(GitHubRepositoryRef repo) {
        HttpResponse<String> res = send(apiRequest(repoPath(repo)).header("Accept", "application/vnd.github+json"),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 404) {
            throw new IngestionException("github-not-found",
                    "Repository " + repo.fullName() + " was not found or is not public");
        }
        failOnError(res.statusCode(), res.headers().firstValue("x-ratelimit-remaining").orElse(null));
        JsonNode body = json.readTree(res.body());
        return new RepoInfo(body.path("default_branch").asString("main"), body.path("private").asBoolean(false),
                body.path("size").asLong(0));
    }

    /** Resolves a branch, tag or SHA to the full commit SHA. */
    String resolveCommit(GitHubRepositoryRef repo, String ref) {
        HttpResponse<String> res = send(apiRequest(repoPath(repo) + "/commits/" + encodeRef(ref))
                .header("Accept", "application/vnd.github.sha"), HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() == 404 || res.statusCode() == 422) {
            throw new IngestionException("github-ref-not-found",
                    "Branch, tag or commit '" + ref + "' was not found in " + repo.fullName());
        }
        if (res.statusCode() == 409) {
            throw new IngestionException("github-empty", "Repository " + repo.fullName() + " is empty");
        }
        failOnError(res.statusCode(), res.headers().firstValue("x-ratelimit-remaining").orElse(null));
        String sha = res.body().trim();
        if (!sha.matches("[0-9a-f]{40}")) {
            throw new IngestionException("github-unexpected", "GitHub returned an unexpected response");
        }
        return sha;
    }

    void downloadTarball(GitHubRepositoryRef repo, String sha, Path target, long maxBytes, ProgressListener progress,
            CancellationToken cancel) {
        URI uri = URI.create(apiUrl + repoPath(repo) + "/tarball/" + sha);
        long deadline = System.nanoTime() + downloadTimeout.toNanos();
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            HttpRequest.Builder req = HttpRequest.newBuilder(uri).GET().timeout(downloadTimeout)
                    .header("User-Agent", USER_AGENT);
            if (token != null && sameHost(uri, apiUrl)) {
                req.header("Authorization", "Bearer " + token);
            }
            HttpResponse<InputStream> res = send(req, HttpResponse.BodyHandlers.ofInputStream());
            int status = res.statusCode();
            if (status >= 300 && status < 400) {
                closeQuietly(res.body());
                uri = checkRedirect(uri, res.headers().firstValue("Location").orElse(null));
                continue;
            }
            if (status != 200) {
                closeQuietly(res.body());
                failOnError(status, res.headers().firstValue("x-ratelimit-remaining").orElse(null));
                throw new IngestionException("github-download-failed", "Downloading the repository failed (HTTP " + status + ")");
            }
            long declared = res.headers().firstValueAsLong("Content-Length").orElse(-1);
            if (declared > maxBytes) {
                closeQuietly(res.body());
                throw tooLarge(maxBytes);
            }
            stream(res.body(), target, maxBytes, declared, deadline, progress, cancel);
            return;
        }
        throw new IngestionException("github-download-failed", "Too many redirects while downloading the repository");
    }

    private void stream(InputStream body, Path target, long maxBytes, long declared, long deadline,
            ProgressListener progress, CancellationToken cancel) {
        byte[] buffer = new byte[64 * 1024];
        long total = 0;
        long lastReport = 0;
        try (InputStream in = body;
                OutputStream out = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            int n;
            while ((n = in.read(buffer)) != -1) {
                cancel.throwIfCancelled();
                total += n;
                if (total > maxBytes) {
                    throw tooLarge(maxBytes);
                }
                if (System.nanoTime() > deadline) {
                    throw new IngestionException("github-download-timeout", "Downloading the repository took too long");
                }
                out.write(buffer, 0, n);
                if (total - lastReport >= 1024 * 1024) {
                    lastReport = total;
                    progress.onProgress(total, declared, "Downloaded " + (total / (1024 * 1024)) + " MB");
                }
            }
            progress.onProgress(total, total, "Downloaded " + Math.max(1, total / (1024 * 1024)) + " MB");
        } catch (IOException e) {
            throw new IngestionException("github-download-failed", "Downloading the repository failed", e);
        }
    }

    private URI checkRedirect(URI from, String location) {
        if (location == null) {
            throw new IngestionException("github-download-failed", "GitHub sent a redirect without a location");
        }
        URI next = from.resolve(location);
        String host = next.getHost() == null ? "" : next.getHost().toLowerCase(Locale.ROOT);
        boolean schemeOk = "https".equalsIgnoreCase(next.getScheme())
                || next.getScheme() != null && next.getScheme().equalsIgnoreCase(apiUrl.getScheme());
        if (!schemeOk || !allowedHosts.contains(host)) {
            log.warn("Refusing redirect to non-allow-listed host {}", host);
            throw new IngestionException("github-download-failed", "GitHub redirected to an unexpected host");
        }
        return next;
    }

    private HttpRequest.Builder apiRequest(String path) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(apiUrl + path)).GET()
                .timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT)
                .header("X-GitHub-Api-Version", "2022-11-28");
        if (token != null) {
            b.header("Authorization", "Bearer " + token);
        }
        return b;
    }

    private <T> HttpResponse<T> send(HttpRequest.Builder request, HttpResponse.BodyHandler<T> handler) {
        try {
            return http.send(request.build(), handler);
        } catch (IOException e) {
            throw new IngestionException("github-unreachable", "Could not reach GitHub", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IngestionException("github-unreachable", "Interrupted while contacting GitHub", e);
        }
    }

    private static void failOnError(int status, String rateLimitRemaining) {
        if (status == 403 || status == 429) {
            if ("0".equals(rateLimitRemaining) || status == 429) {
                throw new IngestionException("github-rate-limited",
                        "GitHub API rate limit reached. Try again later, or configure CODEATLAS_GITHUB_TOKEN on the server.");
            }
            throw new IngestionException("github-forbidden", "GitHub refused access to this repository");
        }
        if (status >= 400) {
            throw new IngestionException("github-error", "GitHub returned an error (HTTP " + status + ")");
        }
    }

    private static String repoPath(GitHubRepositoryRef repo) {
        return "/repos/" + repo.owner() + "/" + repo.name();
    }

    private static String encodeRef(String ref) {
        return Arrays.stream(GitHubRepositoryRef.validateRef(ref).split("/"))
                .map(s -> URLEncoder.encode(s, StandardCharsets.UTF_8))
                .collect(Collectors.joining("%2F"));
    }

    private static boolean sameHost(URI a, URI b) {
        return a.getHost() != null && a.getHost().equalsIgnoreCase(b.getHost()) && a.getPort() == b.getPort();
    }

    private static IngestionException tooLarge(long maxBytes) {
        return new IngestionException("github-too-large",
                "Repository archive is larger than " + (maxBytes / (1024 * 1024)) + " MB");
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
    }
}
