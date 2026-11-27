package dev.codeatlas.graph.internal;

import dev.codeatlas.engine.model.EdgeKind;
import dev.codeatlas.graph.api.GraphFacts;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@link GraphFacts} from the cached {@link SnapshotGraph} plus per-type SQL for sizes and locations. */
@Service
@Transactional(readOnly = true)
class JdbcGraphFacts implements GraphFacts {

    private static final boolean[] DEPENDENCY_KINDS = new boolean[SnapshotGraph.EDGE_KINDS.size()];

    static {
        for (EdgeKind k : EdgeKind.values()) {
            DEPENDENCY_KINDS[k.ordinal()] = k.isDependency();
        }
    }

    private final JdbcClient jdbc;
    private final SnapshotGraphCache graphs;

    JdbcGraphFacts(JdbcClient jdbc, SnapshotGraphCache graphs) {
        this.jdbc = jdbc;
        this.graphs = graphs;
    }

    @Override
    public List<TypeFact> types(UUID snapshotId) {
        SnapshotGraph g = graphs.get(snapshotId);
        record Row(long id, String path, Integer start, Integer end, int methods, int constructors, int fields) {
        }
        Map<Long, Row> rows = new HashMap<>();
        jdbc.sql("""
                SELECT n.id, f.path, n.start_line, n.end_line,
                       count(*) FILTER (WHERE c.kind = 'METHOD') AS methods,
                       count(*) FILTER (WHERE c.kind = 'CONSTRUCTOR') AS constructors,
                       count(*) FILTER (WHERE c.kind = 'FIELD') AS fields
                  FROM code_nodes n
                  LEFT JOIN source_files f ON f.id = n.file_id
                  LEFT JOIN code_nodes c ON c.snapshot_id = n.snapshot_id AND c.parent_id = n.id
                 WHERE n.snapshot_id = :s AND n.kind IN ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION')
                 GROUP BY n.id, f.path, n.start_line, n.end_line""")
                .param("s", snapshotId)
                .query((rs, i) -> new Row(rs.getLong("id"), rs.getString("path"), (Integer) rs.getObject("start_line"),
                        (Integer) rs.getObject("end_line"), rs.getInt("methods"), rs.getInt("constructors"), rs.getInt("fields")))
                .list()
                .forEach(r -> rows.put(r.id(), r));

        List<TypeFact> types = new ArrayList<>(rows.size());
        for (int i : g.order) {
            if (!g.isType(i)) {
                continue;
            }
            Row r = rows.get(g.ids[i]);
            int pkg = g.ancestorOfKind(i, SnapshotGraph.PACKAGE);
            int outer = g.parent[i] >= 0 && g.isType(g.parent[i]) ? g.parent[i] : -1;
            int lines = r != null && r.start() != null && r.end() != null ? r.end() - r.start() + 1 : 0;
            types.add(new TypeFact(g.ids[i], g.keys[i], SnapshotGraph.NODE_KINDS.get(g.kind[i]), g.names[i],
                    g.qualifiedNames[i], pkg >= 0 ? g.ids[pkg] : null, pkg >= 0 ? g.qualifiedNames[pkg] : null,
                    outer >= 0 ? g.ids[outer] : null, g.role[i], g.layer[i], g.test[i], g.abstractType[i],
                    r == null ? null : r.path(), r == null ? null : r.start(), lines,
                    r == null ? 0 : r.methods(), r == null ? 0 : r.constructors(), r == null ? 0 : r.fields()));
        }
        return types;
    }

    @Override
    public List<TypeDependency> typeDependencies(UUID snapshotId) {
        SnapshotGraph g = graphs.get(snapshotId);
        int kinds = SnapshotGraph.EDGE_KINDS.size();
        Map<Long, int[]> merged = new TreeMap<>(); // {relationships, occurrences, perKind...}
        for (int e = 0; e < g.edgeSource.length; e++) {
            if (!DEPENDENCY_KINDS[g.edgeKind[e]]) {
                continue;
            }
            int a = g.typeOf(g.edgeSource[e]);
            int b = g.typeOf(g.edgeTarget[e]);
            if (a < 0 || b < 0 || a == b || g.kind[g.edgeTarget[e]] >= SnapshotGraph.EXTERNAL
                    || g.isAncestor(a, b) || g.isAncestor(b, a)) {
                continue;
            }
            int[] acc = merged.computeIfAbsent(((long) a << 32) | b, k -> new int[2 + kinds]);
            acc[0]++;
            acc[1] += g.edgeOccurrences[e];
            acc[2 + g.edgeKind[e]]++;
        }
        List<TypeDependency> result = new ArrayList<>(merged.size());
        merged.forEach((pair, v) -> {
            Map<String, Integer> byKind = new LinkedHashMap<>();
            for (int k = 0; k < kinds; k++) {
                if (v[2 + k] > 0) {
                    byKind.put(SnapshotGraph.EDGE_KINDS.get(k), v[2 + k]);
                }
            }
            result.add(new TypeDependency(g.ids[(int) (pair >> 32)], g.ids[(int) (long) pair], v[0], v[1], byKind));
        });
        return result;
    }

    @Override
    public void forEachSourceFile(UUID snapshotId, java.util.function.Consumer<SourceFileUnits> visitor) {
        Map<Long, List<CodeUnit>> unitsByFile = new HashMap<>();
        jdbc.sql("""
                SELECT n.id, n.node_key, n.kind, n.name, n.qualified_name, n.file_id, n.start_line, n.end_line,
                       n.metadata->'attributes'->>'signature' AS signature,
                       CASE WHEN p.kind IN ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION') THEN p.name END AS owner,
                       (SELECT string_agg(ep.name, '|' ORDER BY ep.name) FROM code_edges x
                          JOIN code_nodes ep ON ep.id = x.target_id AND ep.snapshot_id = x.snapshot_id
                         WHERE x.snapshot_id = n.snapshot_id AND x.source_id = n.id AND x.kind = 'EXPOSES') AS endpoints
                  FROM code_nodes n LEFT JOIN code_nodes p ON p.id = n.parent_id AND p.snapshot_id = n.snapshot_id
                 WHERE n.snapshot_id = :s AND n.file_id IS NOT NULL AND n.start_line IS NOT NULL
                   AND n.kind IN ('CLASS', 'INTERFACE', 'ENUM', 'RECORD', 'ANNOTATION', 'METHOD', 'CONSTRUCTOR', 'FIELD')
                 ORDER BY n.file_id, n.start_line, n.id""")
                .param("s", snapshotId)
                .query((rs, i) -> Map.entry(rs.getLong("file_id"), new CodeUnit(rs.getLong("id"), rs.getString("node_key"),
                        rs.getString("kind"), rs.getString("name"), rs.getString("qualified_name"), rs.getString("owner"),
                        rs.getString("signature"), rs.getInt("start_line"), rs.getInt("end_line"),
                        rs.getString("endpoints") == null ? List.of() : List.of(rs.getString("endpoints").split("\\|")))))
                .list()
                .forEach(e -> unitsByFile.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
        // One file at a time: decompressed text is handed to the visitor and released.
        List<Long> fileIds = jdbc.sql("SELECT id FROM source_files WHERE snapshot_id = :s ORDER BY path")
                .param("s", snapshotId).query(Long.class).list();
        for (long fileId : fileIds) {
            jdbc.sql("SELECT path, language, content FROM source_files WHERE id = :id AND snapshot_id = :s")
                    .param("id", fileId).param("s", snapshotId)
                    .query((rs, i) -> new SourceFileUnits(fileId, rs.getString("path"), rs.getString("language"),
                            JdbcGraphQueries.gunzip(rs.getBytes("content")), unitsByFile.getOrDefault(fileId, List.of())))
                    .optional().ifPresent(visitor);
        }
    }

    @Override
    public List<FieldInjection> fieldInjections(UUID snapshotId) {
        return jdbc.sql("""
                SELECT e.source_id, e.target_id, coalesce(e.metadata->>'via', '') AS via,
                       ev->>'file' AS path, (ev->>'line')::int AS line
                  FROM code_edges e, LATERAL (
                       SELECT x FROM jsonb_array_elements(e.evidence) x
                        WHERE x->>'origin' = 'injection:field' ORDER BY (x->>'line')::int LIMIT 1) AS first(ev)
                 WHERE e.snapshot_id = :s AND e.kind = 'INJECTS'
                 ORDER BY e.source_id, line""")
                .param("s", snapshotId)
                .query((rs, i) -> new FieldInjection(rs.getLong("source_id"), rs.getLong("target_id"), rs.getString("via"),
                        rs.getString("path"), rs.getInt("line")))
                .list();
    }
}
