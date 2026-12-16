package dev.codeatlas.testing.internal;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * Endpoint-test configuration, set by whoever runs CodeAtlas. Requests only ever go to {@code targets}: users pick
 * one of them and cannot supply a URL (SSRF), and redirects are never followed. Hosts listed here are trusted,
 * including their DNS, like the AI provider URL (decision #53). Empty {@code targets} disables endpoint tests.
 *
 * @param targets          base URLs (http or https, no user info, query or fragment), e.g. http://host.docker.internal:8080
 * @param connectTimeout   longest a connection may take to open
 * @param requestTimeout   longest a single request may take
 * @param runTimeout       longest a whole run may take; the rest of its requests are not sent
 * @param maxEndpoints     most endpoints in a run; later ones (by path) are skipped
 * @param concurrency      requests in flight at once per run
 * @param maxActiveRuns    runs in progress at once in this process
 * @param maxResponseBytes most response bytes read per request (the rest is discarded)
 * @param excerptChars     characters of each request body and textual response kept with a result
 */
@ConfigurationProperties(prefix = "codeatlas.testing")
record TestingProperties(List<String> targets, Duration connectTimeout, Duration requestTimeout, Duration runTimeout,
        int maxEndpoints, int concurrency, int maxActiveRuns, DataSize maxResponseBytes, int excerptChars) {

    TestingProperties {
        targets = targets == null ? List.of() : targets.stream().map(String::strip).filter(t -> !t.isEmpty()).toList();
    }
}
