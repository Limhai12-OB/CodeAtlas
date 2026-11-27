package dev.codeatlas.assistant.internal;

import dev.codeatlas.assistant.api.AssistantViews.IndexState;
import dev.codeatlas.assistant.api.AssistantViews.IndexStatus;
import dev.codeatlas.graph.api.GraphFacts;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Builds a snapshot's chunks on first use (once, under an advisory lock) and reports the index state. */
@Component
class ChunkStore {

    private static final Logger log = LoggerFactory.getLogger(ChunkStore.class);
    private static final int BATCH = 500;

    private final JdbcClient jdbc;
    private final JdbcTemplate template;
    private final TransactionTemplate tx;
    private final GraphFacts facts;

    ChunkStore(JdbcClient jdbc, JdbcTemplate template, TransactionTemplate tx, GraphFacts facts) {
        this.jdbc = jdbc;
        this.template = template;
        this.tx = tx;
        this.facts = facts;
    }

    /** Callers must have checked that the snapshot is completed. */
    void ensureChunks(UUID snapshotId) {
        if (current(snapshotId)) {
            return;
        }
        tx.executeWithoutResult(status -> {
            jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:k, 0))").param("k", "chunks:" + snapshotId)
                    .query(Object.class).single();
            if (current(snapshotId)) {
                return; // built by a concurrent request while we waited
            }
            // An older chunk format (or a half-built set) is replaced; its embeddings go with it.
            jdbc.sql("DELETE FROM code_chunks WHERE snapshot_id = :s").param("s", snapshotId).update();
            jdbc.sql("DELETE FROM chunk_index WHERE snapshot_id = :s").param("s", snapshotId).update();
            long start = System.nanoTime();
            AtomicInteger count = new AtomicInteger();
            List<Chunker.Draft> batch = new ArrayList<>(BATCH);
            facts.forEachSourceFile(snapshotId, file -> {
                for (Chunker.Draft d : Chunker.chunks(file)) {
                    batch.add(d);
                    if (batch.size() == BATCH) {
                        insert(snapshotId, batch);
                        count.addAndGet(batch.size());
                        batch.clear();
                    }
                }
            });
            insert(snapshotId, batch);
            count.addAndGet(batch.size());
            jdbc.sql("INSERT INTO chunk_index (snapshot_id, chunks, state, chunk_format) VALUES (:s, :n, 'LEXICAL', :f)")
                    .param("s", snapshotId).param("n", count.get()).param("f", Chunker.FORMAT).update();
            log.info("Built {} chunks for snapshot {} in {} ms", count.get(), snapshotId, (System.nanoTime() - start) / 1_000_000);
        });
    }

    private void insert(UUID snapshotId, List<Chunker.Draft> drafts) {
        if (drafts.isEmpty()) {
            return;
        }
        template.batchUpdate("""
                INSERT INTO code_chunks (snapshot_id, file_id, node_id, start_line, end_line, header, content, text_tsv)
                VALUES (?, ?, ?, ?, ?, ?, ?, setweight(to_tsvector('simple', ?), 'A') || to_tsvector('simple', ?))""",
                drafts, drafts.size(), (ps, d) -> {
            ps.setObject(1, snapshotId);
            ps.setLong(2, d.fileId());
            ps.setObject(3, d.nodeId());
            ps.setInt(4, d.startLine());
            ps.setInt(5, d.endLine());
            ps.setString(6, d.header());
            ps.setString(7, d.content());
            ps.setString(8, d.searchHeader());
            ps.setString(9, d.searchBody());
        });
    }

    private boolean current(UUID snapshotId) {
        return jdbc.sql("SELECT count(*) FROM chunk_index WHERE snapshot_id = :s AND chunk_format = :f")
                .param("s", snapshotId).param("f", Chunker.FORMAT).query(Long.class).single() > 0;
    }

    IndexStatus status(UUID snapshotId, boolean semanticAvailable) {
        return jdbc.sql("SELECT chunks, embedded, embedding_model, state, error_message FROM chunk_index WHERE snapshot_id = :s")
                .param("s", snapshotId)
                .query((rs, i) -> new IndexStatus(IndexState.valueOf(rs.getString("state")), rs.getInt("chunks"),
                        rs.getInt("embedded"), rs.getString("embedding_model"), semanticAvailable, rs.getString("error_message")))
                .optional()
                .orElse(new IndexStatus(IndexState.NONE, 0, 0, null, semanticAvailable, null));
    }
}
