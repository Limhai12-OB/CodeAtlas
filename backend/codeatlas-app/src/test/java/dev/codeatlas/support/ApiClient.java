package dev.codeatlas.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Minimal browser-like HTTP client for integration tests: keeps cookies (the session) and
 * attaches the CSRF token the way the SPA does.
 */
public final class ApiClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String baseUrl;
    private final HttpClient http;
    private String csrfHeader;
    private String csrfToken;

    public ApiClient(int port) {
        this.baseUrl = "http://localhost:" + port;
        this.http = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    /** Registers and logs in a fresh user. */
    public static ApiClient loggedIn(int port, String name) {
        ApiClient client = new ApiClient(port);
        String email = name + "-" + UUID.randomUUID() + "@example.test";
        client.post("/api/v1/auth/register", """
                {"email":"%s","password":"correct-horse-battery","displayName":"%s"}""".formatted(email, name));
        Response login = client.post("/api/v1/auth/login", """
                {"email":"%s","password":"correct-horse-battery"}""".formatted(email));
        if (login.status() != 200) {
            throw new IllegalStateException("login failed: " + login);
        }
        return client;
    }

    public Response get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
    }

    public Response post(String path, String jsonBody) {
        return post(path, jsonBody, true);
    }

    public Response post(String path, String jsonBody, boolean withCsrf) {
        return mutate("POST", path, jsonBody, withCsrf);
    }

    public Response patch(String path, String jsonBody) {
        return mutate("PATCH", path, jsonBody, true);
    }

    public Response delete(String path) {
        return mutate("DELETE", path, null, true);
    }

    /** multipart/form-data with text fields and one file part. */
    public Response multipart(String path, Map<String, String> fields, String fileField, String fileName, byte[] file) {
        String boundary = "----codeatlas" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        fields.forEach((k, v) -> write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + k
                + "\"\r\n\r\n" + v + "\r\n"));
        write(body, "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + fileField + "\"; filename=\""
                + fileName + "\"\r\nContent-Type: application/zip\r\n\r\n");
        body.writeBytes(file);
        write(body, "\r\n--" + boundary + "--\r\n");
        refreshCsrf();
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header(csrfHeader, csrfToken)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())));
    }

    /** Reads a Server-Sent Events stream until the server closes it (or the timeout elapses). */
    public List<String> sseLines(String path, Duration timeout) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + path)).header("Accept", "text/event-stream").GET().build();
        CompletableFuture<List<String>> lines = http.sendAsync(req, HttpResponse.BodyHandlers.ofLines())
                .thenApply(res -> {
                    try (Stream<String> s = res.body()) {
                        return s.toList();
                    }
                });
        try {
            return lines.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("SSE stream did not complete within " + timeout, e);
        }
    }

    /** Mirrors the SPA: fetch a token for the current session before a mutating request. */
    public void refreshCsrf() {
        JsonNode body = get("/api/v1/auth/csrf").json();
        csrfHeader = body.get("headerName").asString();
        csrfToken = body.get("token").asString();
    }

    /** Polls {@code condition} until true or fails after {@code timeout}. */
    public static void await(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("Condition not met within " + timeout);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private Response mutate(String method, String path, String jsonBody, boolean withCsrf) {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .method(method, jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(jsonBody));
        if (withCsrf) {
            refreshCsrf();
            req.header(csrfHeader, csrfToken);
        }
        return send(req);
    }

    private Response send(HttpRequest.Builder req) {
        try {
            HttpResponse<String> res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(res.statusCode(), res.body(), res.headers().firstValue("Content-Type").orElse(""));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void write(ByteArrayOutputStream out, String s) {
        out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
    }

    public record Response(int status, String body, String contentType) {
        public JsonNode json() {
            return JSON.readTree(body);
        }
    }
}
