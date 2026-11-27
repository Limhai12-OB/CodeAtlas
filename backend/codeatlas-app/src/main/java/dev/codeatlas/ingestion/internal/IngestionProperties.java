package dev.codeatlas.ingestion.internal;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

@ConfigurationProperties(prefix = "codeatlas")
record IngestionProperties(Storage storage, Ingestion ingestion) {

    record Storage(Path root) {
    }

    record Ingestion(
            DataSize maxArchiveBytes,
            DataSize maxExtractedBytes,
            int maxEntries,
            DataSize maxEntryBytes,
            int maxCompressionRatio,
            int maxPathDepth,
            int maxPathLength,
            Local local,
            GitHub github) {
    }

    record Local(List<String> allowedRoots) {
        Local {
            allowedRoots = allowedRoots == null ? List.of()
                    : allowedRoots.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
        }
    }

    record GitHub(URI apiUrl, List<String> allowedDownloadHosts, String token, Duration connectTimeout,
            Duration downloadTimeout) {
        boolean hasToken() {
            return token != null && !token.isBlank();
        }
    }

    SafeArchiveExtractor.Limits extractionLimits() {
        return new SafeArchiveExtractor.Limits(
                ingestion.maxEntries(),
                ingestion.maxExtractedBytes().toBytes(),
                ingestion.maxEntryBytes().toBytes(),
                ingestion.maxCompressionRatio(),
                ingestion.maxPathDepth(),
                ingestion.maxPathLength());
    }
}
