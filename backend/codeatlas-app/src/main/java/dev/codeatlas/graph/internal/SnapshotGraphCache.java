package dev.codeatlas.graph.internal;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * LRU cache of {@link SnapshotGraph}s. Only non-empty graphs are cached: a snapshot that is still
 * running has no nodes yet and must not be cached as empty.
 */
@Component
class SnapshotGraphCache {

    private static final Logger log = LoggerFactory.getLogger(SnapshotGraphCache.class);

    private final JdbcClient jdbc;
    private final Cache<UUID, SnapshotGraph> cache;

    SnapshotGraphCache(JdbcClient jdbc, GraphProperties properties) {
        this.jdbc = jdbc;
        this.cache = Caffeine.newBuilder().maximumSize(properties.cacheSnapshots()).build();
    }

    SnapshotGraph get(UUID snapshotId) {
        SnapshotGraph cached = cache.getIfPresent(snapshotId);
        if (cached != null) {
            return cached;
        }
        SnapshotGraph loaded = load(snapshotId);
        if (loaded.size > 0) {
            cache.put(snapshotId, loaded);
        }
        return loaded;
    }

    private SnapshotGraph load(UUID snapshotId) {
        long start = System.nanoTime();
        List<SnapshotGraph.NodeRow> nodes = jdbc.sql("""
                SELECT id, parent_id, kind, node_key, name, qualified_name, test, role, layer,
                       (kind IN ('INTERFACE', 'ANNOTATION') OR metadata->'modifiers' @> '["abstract"]') AS abstract_type
                  FROM code_nodes WHERE snapshot_id = :s""")
                .param("s", snapshotId)
                .query((rs, i) -> new SnapshotGraph.NodeRow(rs.getLong("id"), (Long) rs.getObject("parent_id"),
                        rs.getString("kind"), rs.getString("node_key"), rs.getString("name"), rs.getString("qualified_name"),
                        rs.getBoolean("test"), rs.getString("role"), rs.getString("layer"), rs.getBoolean("abstract_type")))
                .list();
        List<SnapshotGraph.EdgeRow> edges = jdbc.sql("""
                SELECT source_id, target_id, kind, resolution, occurrences FROM code_edges WHERE snapshot_id = :s""")
                .param("s", snapshotId)
                .query((rs, i) -> new SnapshotGraph.EdgeRow(rs.getLong("source_id"), rs.getLong("target_id"),
                        rs.getString("kind"), rs.getString("resolution"), rs.getInt("occurrences")))
                .list();
        SnapshotGraph graph = new SnapshotGraph(nodes, edges);
        if (graph.size > 0) {
            log.info("Loaded graph of snapshot {} ({} nodes, {} edges, ~{} KB) in {} ms", snapshotId, graph.size,
                    edges.size(), graph.approximateBytes() / 1024, (System.nanoTime() - start) / 1_000_000);
        }
        return graph;
    }
}
