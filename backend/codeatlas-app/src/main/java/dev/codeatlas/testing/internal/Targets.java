package dev.codeatlas.testing.internal;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** The validated allow-list of base URLs. A bad entry stops the application from starting. */
final class Targets {

    /** A target's parts; requests are built from these, never from text a user or repository supplied. */
    record Target(String label, String scheme, String host, int port, String basePath) {

        String origin() {
            boolean defaultPort = port == -1 || (scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443);
            String h = host.contains(":") ? "[" + host + "]" : host;
            return scheme + "://" + h + (defaultPort ? "" : ":" + port);
        }
    }

    static int effectivePort(String scheme, int port) {
        return port != -1 ? port : scheme.equals("https") ? 443 : 80;
    }

    private final Map<String, Target> byLabel = new LinkedHashMap<>();

    Targets(List<String> configured) {
        for (String raw : configured) {
            Target t = parse(raw);
            byLabel.put(t.label(), t);
        }
    }

    List<String> labels() {
        return new ArrayList<>(byLabel.keySet());
    }

    boolean enabled() {
        return !byLabel.isEmpty();
    }

    /** Exact match on the normalised label only: a user's text is looked up, never parsed or requested. */
    Optional<Target> find(String label) {
        return label == null ? Optional.empty() : Optional.ofNullable(byLabel.get(label));
    }

    static Target parse(String raw) {
        URI uri;
        try {
            uri = new URI(raw.strip());
        } catch (URISyntaxException e) {
            throw invalid(raw, "not a URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw invalid(raw, "only http and https are allowed");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw invalid(raw, "no host");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw invalid(raw, "user info, query and fragment are not allowed");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        for (String segment : path.split("/")) {
            if (segment.equals(".") || segment.equals("..")) {
                throw invalid(raw, "dot segments are not allowed");
            }
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        Target partial = new Target("", scheme, host, uri.getPort(), path);
        return new Target(partial.origin() + path, scheme, host, uri.getPort(), path);
    }

    private static IllegalStateException invalid(String raw, String why) {
        return new IllegalStateException("codeatlas.testing.targets: '" + raw + "' is invalid: " + why);
    }
}
