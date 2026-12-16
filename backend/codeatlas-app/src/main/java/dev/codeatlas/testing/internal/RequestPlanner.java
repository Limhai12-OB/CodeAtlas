package dev.codeatlas.testing.internal;

import dev.codeatlas.graph.api.ArchitectureViews.BodyField;
import dev.codeatlas.graph.api.ArchitectureViews.ParameterLocation;
import dev.codeatlas.graph.api.ArchitectureViews.RequestBodyShape;
import dev.codeatlas.graph.api.ArchitectureViews.RequestParameter;
import dev.codeatlas.graph.api.ArchitectureViews.RequestShape;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Turns an endpoint's request shape into one concrete request: sample values for required parameters, and a JSON
 * body from the body type's fields. The URL is assembled from the target's parts and an encoded path, so nothing
 * from the repository can change the host that is contacted.
 */
final class RequestPlanner {

    static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");

    sealed interface Plan permits Send, Skip {
    }

    /**
     * @param pathAndQuery what is recorded with the result (relative to the target)
     * @param headers      generated headers (Accept, Content-Type, Cookie, required headers); never the auth header
     */
    record Send(String method, URI uri, String pathAndQuery, Map<String, String> headers, String body,
            boolean hasPathVariables) implements Plan {
    }

    record Skip(String reason) implements Plan {
    }

    private RequestPlanner() {
    }

    static Plan plan(RequestShape shape, Targets.Target target, boolean includeWrites) {
        String method = shape.endpoint().httpMethod().toUpperCase(Locale.ROOT);
        if (!SAFE_METHODS.contains(method) && !WRITE_METHODS.contains(method)) {
            return new Skip(method + " requests are not sent.");
        }
        if (WRITE_METHODS.contains(method) && !includeWrites) {
            return new Skip("Write request: turn on write requests to send it.");
        }
        if (shape.endpoint().dynamicPath()) {
            return new Skip("Part of the path is not a compile-time constant, so the URL is not known.");
        }
        Map<String, String> pathTypes = new LinkedHashMap<>();
        List<String> query = new ArrayList<>();
        Map<String, String> headers = new LinkedHashMap<>();
        List<String> cookies = new ArrayList<>();
        for (RequestParameter p : shape.parameters()) {
            switch (p.in()) {
                case PATH -> pathTypes.putIfAbsent(p.name(), p.type());
                case QUERY -> {
                    if (p.required()) {
                        query.add(form(p.name()) + "=" + form(Samples.text(p.type(), false)));
                    }
                }
                case HEADER -> {
                    if (p.required()) {
                        if (!Headers.isAllowedName(p.name())) {
                            return new Skip("Header '" + p.name() + "' cannot be set by the test client.");
                        }
                        headers.put(p.name(), Samples.text(p.type(), false));
                    }
                }
                case COOKIE -> {
                    if (p.required()) {
                        cookies.add(p.name() + "=" + Samples.text(p.type(), false));
                    }
                }
                case PART -> {
                    if (p.required()) {
                        return new Skip("Multipart requests are not generated.");
                    }
                }
            }
        }
        if (shape.parameters().stream().anyMatch(p -> p.in() == ParameterLocation.PART) && shape.body() != null) {
            return new Skip("Multipart requests are not generated.");
        }

        String path;
        try {
            path = path(shape.endpoint().path(), pathTypes);
        } catch (IllegalArgumentException e) {
            return new Skip(e.getMessage());
        }
        String pathAndQuery = path + (query.isEmpty() ? "" : "?" + String.join("&", query));

        String body = null;
        RequestBodyShape b = shape.body();
        if (b != null && !method.equals("GET") && !method.equals("HEAD")) {
            String contentType = jsonContentType(shape.endpoint().consumes());
            if (contentType == null) {
                return new Skip("Consumes " + shape.endpoint().consumes() + ": only JSON bodies are generated.");
            }
            headers.put("Content-Type", contentType);
            body = json(b, method);
        }
        headers.put("Accept", accept(shape.endpoint().produces()));
        if (!cookies.isEmpty()) {
            headers.put("Cookie", String.join("; ", cookies));
        }

        URI uri = URI.create(target.origin() + target.basePath() + pathAndQuery);
        if (!target.host().equalsIgnoreCase(stripBrackets(uri.getHost())) || !uri.getScheme().equals(target.scheme())
                || Targets.effectivePort(uri.getScheme(), uri.getPort()) != Targets.effectivePort(target.scheme(), target.port())) {
            return new Skip("The generated URL would leave the target."); // defence in depth: cannot happen by construction
        }
        return new Send(method, uri, pathAndQuery, headers, body, !pathTypes.isEmpty());
    }

    // ================================================================== path

    private static final String PATH_CHARS = "-._~!$&'()*+,;=:@";

    /** The template with variables replaced by samples; every character outside RFC 3986 pchar is encoded. */
    static String path(String template, Map<String, String> types) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            char c = template.charAt(i);
            if (c == '{') {
                int depth = 0;
                int end = i;
                for (; end < template.length(); end++) {
                    char d = template.charAt(end);
                    if (d == '{') {
                        depth++;
                    } else if (d == '}' && --depth == 0) {
                        break;
                    }
                }
                if (end >= template.length()) {
                    throw new IllegalArgumentException("The path template is not well formed.");
                }
                String inner = template.substring(i + 1, end);
                String name = inner.startsWith("*") ? inner.substring(1) : inner;
                String regex = null;
                int colon = name.indexOf(':');
                if (colon >= 0) {
                    regex = name.substring(colon + 1);
                    name = name.substring(0, colon);
                }
                String sample = matching(Samples.text(types.getOrDefault(name.strip(), "String"), true), regex);
                encode(sample, out, false);
                i = end + 1;
            } else {
                encode(String.valueOf(c), out, true);
                i++;
            }
        }
        String path = out.toString();
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        for (String segment : path.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("The path contains '.' or '..' segments.");
            }
        }
        return path;
    }

    /** A sample that satisfies the variable's regex, when one of a few candidates does. */
    private static String matching(String sample, String regex) {
        if (regex == null || regex.isBlank()) {
            return sample;
        }
        try {
            Pattern p = Pattern.compile(regex);
            for (String candidate : List.of(sample, "1", "a", "test", "abc", "2024-01-01", "A1")) {
                if (p.matcher(candidate).matches()) {
                    return candidate;
                }
            }
        } catch (PatternSyntaxException e) {
            // keep the sample
        }
        return sample;
    }

    private static void encode(String s, StringBuilder out, boolean allowSlash) {
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xff);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || PATH_CHARS.indexOf(c) >= 0 || (allowSlash && c == '/')) {
                out.append(c);
            } else {
                out.append('%').append(String.format("%02X", b & 0xff));
            }
        }
    }

    private static String form(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String stripBrackets(String host) {
        return host != null && host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    // ================================================================== content

    /** The first JSON media type in {@code consumes}, application/json when nothing is declared, else null. */
    static String jsonContentType(String consumes) {
        if (consumes == null || consumes.isBlank()) {
            return "application/json";
        }
        for (String t : consumes.split(",")) {
            String type = t.strip();
            if (type.toLowerCase(Locale.ROOT).contains("json") && !type.contains("*")) {
                return type;
            }
        }
        return null;
    }

    private static String accept(String produces) {
        if (produces == null || produces.isBlank()) {
            return "*/*";
        }
        return String.join(", ", List.of(produces.split(",")).stream().map(String::strip).toList());
    }

    /** A JSON body: every known field with a sample value; an id is left out of POST bodies (it is usually assigned). */
    static String json(RequestBodyShape body, String method) {
        if (!body.fieldsKnown()) {
            return Samples.json(body.type(), true);
        }
        StringBuilder out = new StringBuilder("{");
        for (BodyField f : body.fields()) {
            if (method.equals("POST") && f.name().equals("id")) {
                continue;
            }
            if (out.length() > 1) {
                out.append(',');
            }
            out.append(Samples.quote(f.name())).append(':').append(Samples.json(f.type(), f.required()));
        }
        return out.append('}').toString();
    }
}
