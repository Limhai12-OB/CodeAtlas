package dev.codeatlas.graph.internal;

import dev.codeatlas.engine.model.CodeEdge;
import dev.codeatlas.engine.model.CodeGraph;
import dev.codeatlas.engine.model.CodeNode;
import dev.codeatlas.engine.model.Diagnostic;
import dev.codeatlas.graph.api.GraphStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.copy.PGCopyOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Bulk persistence with PostgreSQL {@code COPY} (decision: JPA is far too slow for 10⁵–10⁶ rows).
 *
 * <p>Node and file ids are reserved from their identity sequences before writing, so parent, file and
 * edge references are emitted in one pass, without follow-up UPDATEs. Reserving with {@code nextval}
 * is safe when several workers persist concurrently.
 */
@Component
class PgGraphStore implements GraphStore {

    private static final Logger log = LoggerFactory.getLogger(PgGraphStore.class);
    private static final HexFormat HEX = HexFormat.of();

    private final DataSource dataSource;
    private final JsonMapper json;
    private final GraphProperties properties;

    PgGraphStore(DataSource dataSource, JsonMapper json, GraphProperties properties) {
        this.dataSource = dataSource;
        this.json = json;
        this.properties = properties;
    }

    @Override
    public PersistResult persist(UUID snapshotId, Path root, List<SourceFile> files, CodeGraph graph) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("GraphStore.persist must run inside the snapshot-completing transaction");
        }
        long start = System.nanoTime();
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            PGConnection pg = connection.unwrap(PGConnection.class);
            FileBatch fileBatch = writeFiles(connection, pg, snapshotId, root, files);
            Map<String, Long> nodeIds = writeNodes(connection, pg, snapshotId, graph.nodes(), fileBatch.idsByPath());
            int edges = writeEdges(pg, snapshotId, graph.edges(), nodeIds);
            int diagnostics = writeDiagnostics(pg, snapshotId, graph.diagnostics());
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            log.info("Persisted snapshot {}: {} files ({} bytes), {} nodes, {} edges, {} diagnostics in {} ms", snapshotId,
                    fileBatch.idsByPath().size(), fileBatch.storedBytes(), nodeIds.size(), edges, diagnostics, elapsedMs);
            return new PersistResult(fileBatch.idsByPath().size(), fileBatch.skipped(), fileBatch.storedBytes(), nodeIds.size(),
                    edges, diagnostics, elapsedMs);
        } catch (SQLException e) {
            throw new IllegalStateException("Persisting the code graph failed", e);
        } catch (IOException e) {
            throw new UncheckedIOException("Persisting the code graph failed", e);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }

    // ------------------------------------------------------------------ files

    private record FileBatch(Map<String, Long> idsByPath, int skipped, long storedBytes) {
    }

    private FileBatch writeFiles(Connection connection, PGConnection pg, UUID snapshotId, Path root, List<SourceFile> files)
            throws SQLException, IOException {
        long budget = properties.maxStoredSourceBytes().toBytes();
        List<SourceFile> selected = new ArrayList<>();
        long planned = 0;
        for (SourceFile f : files) {
            if (planned + f.sizeBytes() > budget) {
                continue;
            }
            planned += f.sizeBytes();
            selected.add(f);
        }
        long[] ids = reserveIds(connection, "source_files", selected.size());
        Map<String, Long> idsByPath = new LinkedHashMap<>();
        long stored = 0;
        Path base = root.toRealPath();
        try (Writer out = copy(pg, "COPY source_files (id, snapshot_id, path, language, size_bytes, line_count, sha256, content) "
                + "FROM STDIN (FORMAT csv)")) {
            for (int i = 0; i < selected.size(); i++) {
                SourceFile f = selected.get(i);
                Path file = base.resolve(f.path()).normalize();
                if (!file.startsWith(base) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    continue; // inventory paths are already safe; this is defence in depth
                }
                byte[] bytes = Files.readAllBytes(file);
                row(out, ids[i], snapshotId, f.path(), f.language(), bytes.length, lineCount(bytes),
                        bytea(sha256(bytes)), bytea(gzip(bytes)));
                idsByPath.put(f.path(), ids[i]);
                stored += bytes.length;
            }
        }
        return new FileBatch(idsByPath, files.size() - selected.size(), stored);
    }

    // ------------------------------------------------------------------ nodes

    private Map<String, Long> writeNodes(Connection connection, PGConnection pg, UUID snapshotId, List<CodeNode> nodes,
            Map<String, Long> fileIds) throws SQLException, IOException {
        long[] ids = reserveIds(connection, "code_nodes", nodes.size());
        Map<String, Long> idsByKey = new HashMap<>(nodes.size() * 2);
        Map<String, CodeNode> byKey = new HashMap<>(nodes.size() * 2);
        for (int i = 0; i < nodes.size(); i++) {
            idsByKey.put(nodes.get(i).key(), ids[i]);
            byKey.put(nodes.get(i).key(), nodes.get(i));
        }
        Map<String, Integer> depths = new HashMap<>();
        try (Writer out = copy(pg, "COPY code_nodes (id, snapshot_id, node_key, kind, name, qualified_name, parent_id, depth, "
                + "role, layer, file_id, start_line, end_line, start_col, end_col, test, metadata) FROM STDIN (FORMAT csv)")) {
            for (CodeNode n : nodes) {
                Map<String, Object> metadata = new LinkedHashMap<>();
                metadata.put("modifiers", n.modifiers());
                metadata.put("annotations", n.annotations());
                metadata.put("attributes", n.attributes());
                if (!n.parameters().isEmpty()) {
                    metadata.put("parameters", n.parameters());
                }
                var range = n.range();
                row(out, idsByKey.get(n.key()), snapshotId, n.key(), n.kind().name(), n.name(), n.qualifiedName(),
                        n.parentKey() == null ? null : idsByKey.get(n.parentKey()), depth(n, byKey, depths),
                        n.attributes().get("role"), n.attributes().get("layer"),
                        n.filePath() == null ? null : fileIds.get(n.filePath()),
                        range == null ? null : range.startLine(), range == null ? null : range.endLine(),
                        range == null ? null : range.startColumn(), range == null ? null : range.endColumn(),
                        "true".equals(n.attributes().get("test")), json.writeValueAsString(metadata));
            }
        }
        return idsByKey;
    }

    private static int depth(CodeNode node, Map<String, CodeNode> byKey, Map<String, Integer> memo) {
        Integer known = memo.get(node.key());
        if (known != null) {
            return known;
        }
        int depth = 0;
        CodeNode current = node;
        while (current.parentKey() != null && byKey.containsKey(current.parentKey()) && depth < 64) {
            current = byKey.get(current.parentKey());
            depth++;
        }
        memo.put(node.key(), depth);
        return depth;
    }

    // ------------------------------------------------------------------ edges and diagnostics

    private int writeEdges(PGConnection pg, UUID snapshotId, List<CodeEdge> edges, Map<String, Long> nodeIds)
            throws SQLException, IOException {
        int written = 0;
        try (Writer out = copy(pg, "COPY code_edges (snapshot_id, source_id, target_id, kind, resolution, occurrences, "
                + "evidence, metadata) FROM STDIN (FORMAT csv)")) {
            for (CodeEdge e : edges) {
                Long source = nodeIds.get(e.sourceKey());
                Long target = nodeIds.get(e.targetKey());
                if (source == null || target == null) {
                    continue;
                }
                List<Map<String, Object>> evidence = e.evidence().stream()
                        .map(ev -> Map.<String, Object>of("file", ev.filePath(), "line", ev.line(), "origin", ev.origin()))
                        .toList();
                row(out, snapshotId, source, target, e.kind().name(), e.resolution().name(), e.occurrences(),
                        json.writeValueAsString(evidence), json.writeValueAsString(e.attributes()));
                written++;
            }
        }
        return written;
    }

    private int writeDiagnostics(PGConnection pg, UUID snapshotId, List<Diagnostic> diagnostics)
            throws SQLException, IOException {
        try (Writer out = copy(pg, "COPY analysis_diagnostics (snapshot_id, category, path, line, message, subject) "
                + "FROM STDIN (FORMAT csv)")) {
            for (Diagnostic d : diagnostics) {
                row(out, snapshotId, d.category().name(), d.filePath(), d.line(), d.message(), d.subject());
            }
        }
        return diagnostics.size();
    }

    // ------------------------------------------------------------------ COPY plumbing

    private static long[] reserveIds(Connection connection, String table, int count) throws SQLException {
        long[] ids = new long[count];
        if (count == 0) {
            return ids;
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT nextval(pg_get_serial_sequence(?, 'id')) FROM generate_series(1, ?)")) {
            ps.setString(1, table);
            ps.setInt(2, count);
            try (ResultSet rs = ps.executeQuery()) {
                int i = 0;
                while (rs.next()) {
                    ids[i++] = rs.getLong(1);
                }
            }
        }
        return ids;
    }

    private static Writer copy(PGConnection pg, String sql) throws SQLException {
        return new OutputStreamWriter(new PGCopyOutputStream(pg, sql, 1 << 16), StandardCharsets.UTF_8);
    }

    /** One CSV row: null → NULL (unquoted empty), everything else quoted. */
    private static void row(Writer out, Object... values) throws IOException {
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                out.write(',');
            }
            Object v = values[i];
            if (v == null) {
                continue;
            }
            String s = v.toString();
            out.write('"');
            out.write(s.indexOf('"') >= 0 ? s.replace("\"", "\"\"") : s);
            out.write('"');
        }
        out.write('\n');
    }

    /** bytea hex input format; CSV does not treat backslashes specially. */
    private static String bytea(byte[] bytes) {
        return "\\x" + HEX.formatHex(bytes);
    }

    private static int lineCount(byte[] bytes) {
        if (bytes.length == 0) {
            return 0;
        }
        int lines = 1;
        for (byte b : bytes) {
            if (b == '\n') {
                lines++;
            }
        }
        return bytes[bytes.length - 1] == '\n' ? lines - 1 : lines;
    }

    private static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, bytes.length / 3));
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(bytes);
        }
        return out.toByteArray();
    }
}
