package dev.codeatlas.graph.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * @param maxStoredSourceBytes per-snapshot budget of (uncompressed) source text kept for previews;
 *                             Java files are stored first
 * @param maxContentLines      longest line range returned by one file-content request
 */
@ConfigurationProperties(prefix = "codeatlas.graph")
record GraphProperties(DataSize maxStoredSourceBytes, int maxContentLines) {
}
