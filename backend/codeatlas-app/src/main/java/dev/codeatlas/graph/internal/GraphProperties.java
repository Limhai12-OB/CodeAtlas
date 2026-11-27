package dev.codeatlas.graph.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * @param maxStoredSourceBytes per-snapshot budget of (uncompressed) source text kept for previews;
 *                             Java files are stored first
 * @param maxContentLines      longest line range returned by one file-content request
 * @param cacheSnapshots       snapshot graphs kept in memory for explorer projections
 * @param maxViewNodes         most nodes one projection returns (the rest is reported as truncated)
 * @param maxViewEdges         most edges one projection returns (strongest kept; rendering stays smooth)
 */
@ConfigurationProperties(prefix = "codeatlas.graph")
record GraphProperties(DataSize maxStoredSourceBytes, int maxContentLines, int cacheSnapshots, int maxViewNodes,
        int maxViewEdges) {
}
