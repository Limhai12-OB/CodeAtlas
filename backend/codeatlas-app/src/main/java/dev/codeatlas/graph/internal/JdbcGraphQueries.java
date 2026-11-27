package dev.codeatlas.graph.internal;

import dev.codeatlas.graph.api.GraphQueryService;
import dev.codeatlas.graph.api.GraphViews.AnnotationView;
import dev.codeatlas.graph.api.GraphViews.EvidenceView;
import dev.codeatlas.graph.api.GraphViews.FileContent;
import dev.codeatlas.graph.api.GraphViews.FileEntry;
import dev.codeatlas.graph.api.GraphViews.GraphView;
import dev.codeatlas.graph.api.GraphViews.ViewRequest;
import dev.codeatlas.graph.api.GraphViews.NodeDetail;
import dev.codeatlas.graph.api.GraphViews.NodeRef;
import dev.codeatlas.graph.api.GraphViews.NodeSummary;
import dev.codeatlas.graph.api.GraphViews.ParameterView;
import dev.codeatlas.graph.api.GraphViews.Relation;
import dev.codeatlas.graph.api.GraphViews.RelationCount;
import dev.codeatlas.graph.api.GraphViews.RelationPage;
import dev.codeatlas.graph.api.GraphViews.SourceLocation;
import dev.codeatlas.shared.error.ApiException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional(readOnly = true)
class JdbcGraphQueries implements GraphQueryService {

    static final Set<String> EDGE_KINDS = Set.copyOf(SnapshotGraph.EDGE_KINDS);
    static final Set<String> NODE_KINDS = Set.copyOf(SnapshotGraph.NODE_KINDS);

    /** Outline order: containers, types, then fields, constructors, methods (like an IDE). */
    private static final String KIND_ORDER = """
            CASE n.kind WHEN 'MODULE' THEN 0 WHEN 'PACKAGE' THEN 1 WHEN 'FIELD' THEN 3 WHEN 'CONSTRUCTOR' THEN 4
                        WHEN 'METHOD' THEN 5 WHEN 'EXTERNAL' THEN 6 ELSE 2 END""";

    static final String SUMMARY_COLUMNS = """
            n.id, n.node_key, n.kind, n.name, n.qualified_name, n.parent_id, n.test, n.start_line, n.end_line, n.role, n.layer,
            f.path AS file_path,
            (SELECT count(*) FROM code_nodes c WHERE c.snapshot_id = n.snapshot_id AND c.parent_id = n.id) AS child_count
            """;

    static final String FROM_NODES = " FROM code_nodes n LEFT JOIN source_files f ON f.id = n.file_id ";

    /** A node and everything it contains (members of a type, types of a package, ...). */
    private static final String SUBTREE = """
            WITH RECURSIVE sub AS (
                SELECT id, 0 AS level FROM code_nodes WHERE snapshot_id = :s AND id = :id
                UNION ALL
                SELECT c.id, sub.level + 1 FROM code_nodes c JOIN sub ON c.parent_id = sub.id
                 WHERE c.snapshot_id = :s AND sub.level < 64)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final GraphProperties properties;
    private final SnapshotGraphCache cache;

    JdbcGraphQueries(JdbcClient jdbc, JsonMapper json, GraphProperties properties, SnapshotGraphCache cache) {
        this.jdbc = jdbc;
        this.json = json;
        this.properties = properties;
        this.cache = cache;
    }

    @Override
    public GraphView view(UUID snapshotId, ViewRequest request) {
        validate(request.edgeKinds(), EDGE_KINDS, "relationship kind");
        return GraphProjector.project(cache.get(snapshotId), request, properties.maxViewNodes(), properties.maxViewEdges());
    }

    @Override
    public List<NodeSummary> children(UUID snapshotId, Long parentId) {
        String where = parentId == null
                ? " WHERE n.snapshot_id = :s AND n.parent_id IS NULL AND n.kind = 'MODULE'"
                : " WHERE n.snapshot_id = :s AND n.parent_id = :p";
        var spec = jdbc.sql("SELECT " + SUMMARY_COLUMNS + FROM_NODES + where + " ORDER BY " + KIND_ORDER + ", n.name, n.id")
                .param("s", snapshotId);
        if (parentId != null) {
            spec = spec.param("p", parentId);
        }
        return spec.query(JdbcGraphQueries::summary).list();
    }

    @Override
    public NodeDetail node(UUID snapshotId, long nodeId) {
        var row = jdbc.sql("SELECT " + SUMMARY_COLUMNS + ", n.metadata::text AS metadata" + FROM_NODES
                        + " WHERE n.snapshot_id = :s AND n.id = :id")
                .param("s", snapshotId).param("id", nodeId)
                .query((rs, i) -> Map.entry(summary(rs, i), rs.getString("metadata")))
                .optional().orElseThrow(() -> ApiException.notFound("Node"));
        NodeSummary node = row.getKey();
        JsonNode metadata = json.readTree(row.getValue());

        List<String> modifiers = new ArrayList<>();
        metadata.path("modifiers").forEach(m -> modifiers.add(m.asString()));
        List<AnnotationView> annotations = new ArrayList<>();
        metadata.path("annotations").forEach(a -> annotations.add(annotation(a)));
        List<ParameterView> parameters = new ArrayList<>();
        metadata.path("parameters").forEach(p -> {
            List<AnnotationView> pa = new ArrayList<>();
            p.path("annotations").forEach(a -> pa.add(annotation(a)));
            parameters.add(new ParameterView(p.path("name").asString(), p.path("type").asString(),
                    p.path("resolvedType").asString(), p.path("varArgs").asBoolean(), pa));
        });

        return new NodeDetail(node, ancestors(snapshotId, node.parentId()), modifiers, annotations,
                stringMap(metadata.path("attributes")), parameters, relationCounts(snapshotId, nodeId, "source_id", "target_id"),
                relationCounts(snapshotId, nodeId, "target_id", "source_id"));
    }

    @Override
    public NodeSummary nodeByKey(UUID snapshotId, String key) {
        return jdbc.sql("SELECT " + SUMMARY_COLUMNS + FROM_NODES + " WHERE n.snapshot_id = :s AND n.node_key = :k")
                .param("s", snapshotId).param("k", key)
                .query(JdbcGraphQueries::summary).optional().orElseThrow(() -> ApiException.notFound("Node"));
    }

    @Override
    public RelationPage relations(UUID snapshotId, long nodeId, Direction direction, Set<String> kinds, int page, int size) {
        requireNode(snapshotId, nodeId);
        validate(kinds, EDGE_KINDS, "relationship kind");
        String self = direction == Direction.OUT ? "source_id" : "target_id";
        String other = direction == Direction.OUT ? "target_id" : "source_id";
        String kindFilter = kinds.isEmpty() ? "" : " AND e.kind IN (:kinds)";
        // Relationships of the node and of everything it contains, excluding those internal to it.
        String crossing = " WHERE e.snapshot_id = :s AND e." + self + " IN (SELECT id FROM sub) AND e." + other
                + " NOT IN (SELECT id FROM sub)" + kindFilter;

        var count = jdbc.sql(SUBTREE + "SELECT count(*) FROM code_edges e" + crossing)
                .param("s", snapshotId).param("id", nodeId);
        if (!kinds.isEmpty()) {
            count = count.param("kinds", kinds);
        }
        long total = count.query(Long.class).single();

        var query = jdbc.sql(SUBTREE + "SELECT " + SUMMARY_COLUMNS
                        + ", e.kind AS edge_kind, e.resolution, e.occurrences, e.evidence::text AS evidence, e.metadata::text AS edge_meta"
                        + ", v.id AS via_id, v.node_key AS via_key, v.kind AS via_kind, v.name AS via_name"
                        + " FROM code_edges e JOIN code_nodes n ON n.id = e." + other + " AND n.snapshot_id = e.snapshot_id"
                        + " JOIN code_nodes v ON v.id = e." + self + " AND v.snapshot_id = e.snapshot_id"
                        + " LEFT JOIN source_files f ON f.id = n.file_id"
                        + crossing
                        + " ORDER BY e.kind, (n.kind = 'EXTERNAL'), n.qualified_name, v.name, n.id LIMIT :limit OFFSET :offset")
                .param("s", snapshotId).param("id", nodeId).param("limit", size).param("offset", (long) page * size);
        if (!kinds.isEmpty()) {
            query = query.param("kinds", kinds);
        }
        List<Relation> items = query.query((rs, i) -> {
            List<EvidenceView> evidence = new ArrayList<>();
            json.readTree(rs.getString("evidence")).forEach(ev -> evidence.add(
                    new EvidenceView(ev.path("file").asString(), ev.path("line").asInt(), ev.path("origin").asString())));
            long via = rs.getLong("via_id");
            return new Relation(summary(rs, i), rs.getString("edge_kind"), rs.getString("resolution"),
                    rs.getInt("occurrences"), evidence, stringMap(json.readTree(rs.getString("edge_meta"))),
                    via == nodeId ? null
                            : new NodeRef(via, rs.getString("via_key"), rs.getString("via_kind"), rs.getString("via_name")));
        }).list();
        return new RelationPage(items, total, page, size);
    }

    @Override
    public List<NodeSummary> search(UUID snapshotId, String query, Set<String> kinds, boolean includeExternal, int limit) {
        validate(kinds, NODE_KINDS, "node kind");
        String q = query.trim();
        String like = escapeLike(q);
        StringBuilder where = new StringBuilder(" WHERE n.snapshot_id = :s AND (n.name ILIKE :contains OR n.qualified_name ILIKE :contains)");
        if (!kinds.isEmpty()) {
            where.append(" AND n.kind IN (:kinds)");
        }
        if (!includeExternal) {
            // Libraries, endpoints and tables have no place in the containment tree the explorer reveals into.
            where.append(" AND n.kind NOT IN ('EXTERNAL', 'ENDPOINT', 'TABLE')");
        }
        var spec = jdbc.sql("SELECT " + SUMMARY_COLUMNS + FROM_NODES + where + """
                         ORDER BY CASE WHEN lower(n.name) = lower(:q) THEN 0
                                       WHEN n.name ILIKE :prefix THEN 1
                                       WHEN n.qualified_name ILIKE :prefix THEN 2 ELSE 3 END,
                                  """ + KIND_ORDER + ", length(n.name), n.name, n.id LIMIT :limit")
                .param("s", snapshotId).param("q", q).param("contains", "%" + like + "%").param("prefix", like + "%")
                .param("limit", limit);
        if (!kinds.isEmpty()) {
            spec = spec.param("kinds", kinds);
        }
        return spec.query(JdbcGraphQueries::summary).list();
    }

    @Override
    public List<FileEntry> files(UUID snapshotId, String directory) {
        String prefix = directory == null || directory.isBlank() ? "" : directory.replaceAll("^/+|/+$", "") + "/";
        Map<String, FileEntry> directories = new TreeMap<>();
        List<FileEntry> files = new ArrayList<>();
        jdbc.sql("""
                SELECT path, language, size_bytes, line_count FROM source_files
                 WHERE snapshot_id = :s AND path LIKE :prefix ORDER BY path""")
                .param("s", snapshotId).param("prefix", escapeLike(prefix) + "%")
                .query((ResultSet rs) -> {
                    String path = rs.getString("path");
                    String rest = path.substring(prefix.length());
                    int slash = rest.indexOf('/');
                    if (slash >= 0) {
                        String name = rest.substring(0, slash);
                        directories.putIfAbsent(name, new FileEntry(name, prefix + name, true, null, null, null));
                    } else {
                        files.add(new FileEntry(rest, path, false, rs.getString("language"), rs.getLong("size_bytes"),
                                rs.getInt("line_count")));
                    }
                });
        List<FileEntry> result = new ArrayList<>(directories.values());
        result.addAll(files);
        return result;
    }

    @Override
    public FileContent content(UUID snapshotId, String path, Integer fromLine, Integer toLine) {
        record Stored(String language, int lines, byte[] content) {
        }
        Stored stored = jdbc.sql("SELECT language, line_count, content FROM source_files WHERE snapshot_id = :s AND path = :p")
                .param("s", snapshotId).param("p", path)
                .query((rs, i) -> new Stored(rs.getString("language"), rs.getInt("line_count"), rs.getBytes("content")))
                .optional().orElseThrow(() -> ApiException.notFound("File"));

        String[] lines = gunzip(stored.content()).split("\r?\n", -1);
        int total = stored.lines();
        int from = Math.max(1, fromLine == null ? 1 : fromLine);
        int requestedTo = toLine == null ? total : Math.min(total, toLine);
        if (from > Math.max(total, 1) || requestedTo < from && total > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-range", "Line range is outside the file");
        }
        int to = Math.min(requestedTo, from + properties.maxContentLines() - 1);
        String text = total == 0 ? "" : String.join("\n", java.util.Arrays.copyOfRange(lines, from - 1, Math.min(to, lines.length)));
        return new FileContent(path, stored.language(), total, from, Math.max(to, from - 1), text, to < requestedTo);
    }

    // ------------------------------------------------------------------ helpers

    private void requireNode(UUID snapshotId, long nodeId) {
        boolean exists = jdbc.sql("SELECT count(*) FROM code_nodes WHERE snapshot_id = :s AND id = :id")
                .param("s", snapshotId).param("id", nodeId).query(Long.class).single() > 0;
        if (!exists) {
            throw ApiException.notFound("Node");
        }
    }

    private List<NodeRef> ancestors(UUID snapshotId, Long parentId) {
        if (parentId == null) {
            return List.of();
        }
        List<NodeRef> chain = jdbc.sql("""
                WITH RECURSIVE up AS (
                    SELECT id, node_key, kind, name, parent_id, 0 AS level FROM code_nodes WHERE snapshot_id = :s AND id = :p
                    UNION ALL
                    SELECT c.id, c.node_key, c.kind, c.name, c.parent_id, up.level + 1
                      FROM code_nodes c JOIN up ON c.id = up.parent_id
                     WHERE c.snapshot_id = :s AND up.level < 64)
                SELECT id, node_key, kind, name FROM up ORDER BY level DESC""")
                .param("s", snapshotId).param("p", parentId)
                .query((rs, i) -> new NodeRef(rs.getLong("id"), rs.getString("node_key"), rs.getString("kind"), rs.getString("name")))
                .list();
        return Collections.unmodifiableList(chain);
    }

    /** Counts per kind for the node and its contents, excluding relationships internal to it. */
    private List<RelationCount> relationCounts(UUID snapshotId, long nodeId, String column, String otherColumn) {
        return jdbc.sql(SUBTREE + "SELECT e.kind, count(*) AS c FROM code_edges e WHERE e.snapshot_id = :s AND e." + column
                        + " IN (SELECT id FROM sub) AND e." + otherColumn + " NOT IN (SELECT id FROM sub)"
                        + " GROUP BY e.kind ORDER BY e.kind")
                .param("s", snapshotId).param("id", nodeId)
                .query((rs, i) -> new RelationCount(rs.getString("kind"), rs.getLong("c"))).list();
    }

    static NodeSummary summary(ResultSet rs, int rowNum) throws SQLException {
        String path = rs.getString("file_path");
        Integer start = (Integer) rs.getObject("start_line");
        Integer end = (Integer) rs.getObject("end_line");
        Object parent = rs.getObject("parent_id");
        return new NodeSummary(rs.getLong("id"), rs.getString("node_key"), rs.getString("kind"), rs.getString("name"),
                rs.getString("qualified_name"), parent == null ? null : ((Number) parent).longValue(),
                rs.getInt("child_count"), rs.getBoolean("test"), path == null ? null : new SourceLocation(path, start, end),
                rs.getString("role"), rs.getString("layer"));
    }

    private static AnnotationView annotation(JsonNode a) {
        return new AnnotationView(a.path("name").asString(), a.path("qualifiedName").asString(), stringMap(a.path("attributes")));
    }

    private static Map<String, String> stringMap(JsonNode node) {
        Map<String, String> map = new LinkedHashMap<>();
        node.properties().forEach(e -> map.put(e.getKey(), e.getValue().asString()));
        return map;
    }

    private static void validate(Set<String> values, Set<String> allowed, String what) {
        for (String v : values) {
            if (!allowed.contains(v)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "invalid-filter", "Unknown " + what + ": " + v);
            }
        }
    }

    static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String gunzip(byte[] bytes) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
