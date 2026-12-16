package dev.codeatlas.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * In-process stand-in for a user's running application, the target of endpoint tests. Tests register a response
 * per {@code "METHOD /path"} and read back the requests it received.
 */
public final class StubTarget {

    public static final StubTarget INSTANCE = new StubTarget();

    public record Received(String method, String pathAndQuery, Map<String, List<String>> headers, String body) {
        public String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).findFirst()
                    .map(e -> e.getValue().getFirst()).orElse(null);
        }
    }

    public record Reply(int status, String contentType, String body, Map<String, String> headers, long delayMs) {
        public static Reply json(int status, String body) {
            return new Reply(status, "application/json", body, Map.of(), 0);
        }
    }

    private final HttpServer server;
    private final Map<String, Function<Received, Reply>> routes = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();

    private StubTarget() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void route(String methodAndPath, Function<Received, Reply> reply) {
        routes.put(methodAndPath, reply);
    }

    public List<Received> received() {
        return List.copyOf(received);
    }

    public void reset() {
        routes.clear();
        received.clear();
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String raw = ex.getRequestURI().getRawPath() + (ex.getRequestURI().getRawQuery() == null ? "" : "?" + ex.getRequestURI().getRawQuery());
            Received r = new Received(ex.getRequestMethod(), raw, Map.copyOf(ex.getRequestHeaders()), body);
            received.add(r);
            Function<Received, Reply> route = routes.get(r.method() + " " + ex.getRequestURI().getRawPath());
            Reply reply = route == null ? Reply.json(404, "{\"error\":\"no route\"}") : route.apply(r);
            if (reply.delayMs() > 0) {
                Thread.sleep(reply.delayMs());
            }
            reply.headers().forEach((k, v) -> ex.getResponseHeaders().add(k, v));
            byte[] bytes = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
            if (reply.contentType() != null) {
                ex.getResponseHeaders().add("Content-Type", reply.contentType());
            }
            ex.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                ex.getResponseBody().write(bytes);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
