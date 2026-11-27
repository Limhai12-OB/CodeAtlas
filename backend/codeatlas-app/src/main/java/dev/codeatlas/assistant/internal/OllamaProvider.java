package dev.codeatlas.assistant.internal;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Ollama REST adapter (/api/chat streaming NDJSON, /api/embed, /api/tags). No credentials are sent. */
final class OllamaProvider implements AiProvider {

    private final AiProperties properties;
    private final ObjectMapper json;
    private final HttpClient http;

    OllamaProvider(AiProperties properties, ObjectMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    @Override
    public String name() {
        return "ollama";
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public boolean external() {
        return properties.external();
    }

    @Override
    public String chatModel() {
        return properties.chatModel();
    }

    @Override
    public String embedModel() {
        return properties.embedModel() == null || properties.embedModel().isBlank() ? null : properties.embedModel();
    }

    @Override
    public void chat(List<Message> messages, Consumer<String> onToken, BooleanSupplier cancelled) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.chatModel());
        body.put("messages", messages.stream().map(m -> Map.of("role", m.role(), "content", m.content())).toList());
        body.put("stream", true);
        body.put("options", Map.of("temperature", 0.1, "num_ctx", properties.numCtx()));
        HttpResponse<java.io.InputStream> response = send("/api/chat", body, HttpResponse.BodyHandlers.ofInputStream());
        try (var reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            if (response.statusCode() != 200) {
                throw new AiException(errorOf(reader.lines().reduce("", String::concat), response.statusCode()));
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (cancelled.getAsBoolean()) {
                    return; // closing the stream makes Ollama stop generating
                }
                if (line.isBlank()) {
                    continue;
                }
                JsonNode chunk = json.readTree(line);
                if (chunk.hasNonNull("error")) {
                    throw new AiException("The model failed: " + chunk.get("error").asString());
                }
                String token = chunk.path("message").path("content").asString("");
                if (!token.isEmpty()) {
                    onToken.accept(token);
                }
                if (chunk.path("done").asBoolean(false)) {
                    return;
                }
            }
        } catch (IOException e) {
            throw new AiException("The connection to the model was interrupted", e);
        }
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        if (embedModel() == null) {
            throw new AiException("No embedding model is configured");
        }
        HttpResponse<String> response = send("/api/embed", Map.of("model", embedModel(), "input", texts),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new AiException(errorOf(response.body(), response.statusCode()));
        }
        List<float[]> vectors = new ArrayList<>();
        for (JsonNode v : json.readTree(response.body()).path("embeddings")) {
            float[] vector = new float[v.size()];
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) v.get(i).asDouble();
            }
            vectors.add(vector);
        }
        if (vectors.size() != texts.size()) {
            throw new AiException("The embedding model returned " + vectors.size() + " vectors for " + texts.size() + " texts");
        }
        return vectors;
    }

    @Override
    public Health health() {
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri("/api/tags")).timeout(Duration.ofSeconds(5))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return new Health(false, "Ollama answered with HTTP " + response.statusCode());
            }
            List<String> models = new ArrayList<>();
            json.readTree(response.body()).path("models").forEach(m -> models.add(m.path("name").asString()));
            List<String> missing = new ArrayList<>();
            for (String wanted : embedModel() == null ? List.of(chatModel()) : List.of(chatModel(), embedModel())) {
                if (models.stream().noneMatch(m -> m.equals(wanted) || m.equals(wanted + ":latest"))) {
                    missing.add(wanted);
                }
            }
            return missing.isEmpty() ? new Health(true, null)
                    : new Health(false, "Model(s) not available in Ollama: " + String.join(", ", missing)
                            + " (run: ollama pull " + missing.getFirst() + ")");
        } catch (IOException e) {
            return new Health(false, "Ollama is not reachable at " + properties.baseUrl());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Health(false, "Interrupted");
        }
    }

    private <T> HttpResponse<T> send(String path, Object body, HttpResponse.BodyHandler<T> handler) {
        try {
            HttpRequest request = HttpRequest.newBuilder(uri(path))
                    .timeout(properties.requestTimeout())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                    .build();
            return http.send(request, handler);
        } catch (IOException e) {
            throw new AiException("The AI provider is not reachable", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("Interrupted", e);
        }
    }

    private URI uri(String path) {
        return properties.baseUrl().resolve(path);
    }

    private String errorOf(String body, int status) {
        try {
            JsonNode node = json.readTree(body);
            if (node.hasNonNull("error")) {
                return "The AI provider refused the request: " + node.get("error").asString();
            }
        } catch (RuntimeException ignored) {
            // not JSON
        }
        return "The AI provider answered with HTTP " + status;
    }
}
