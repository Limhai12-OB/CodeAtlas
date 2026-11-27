package dev.codeatlas.support;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

    public Response get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
    }

    public Response post(String path, String jsonBody) {
        return post(path, jsonBody, true);
    }

    public Response post(String path, String jsonBody, boolean withCsrf) {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .header("Content-Type", "application/json")
                .POST(jsonBody == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(jsonBody));
        if (withCsrf) {
            refreshCsrf();
            req.header(csrfHeader, csrfToken);
        }
        return send(req);
    }

    /** Mirrors the SPA: fetch a token for the current session before a mutating request. */
    public void refreshCsrf() {
        JsonNode body = get("/api/v1/auth/csrf").json();
        csrfHeader = body.get("headerName").asString();
        csrfToken = body.get("token").asString();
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

    public record Response(int status, String body, String contentType) {
        public JsonNode json() {
            return JSON.readTree(body);
        }
    }
}
