package dev.codeatlas.assistant.internal;

import dev.codeatlas.shared.error.ApiException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Builds the optional semantic index: embeds chunks in batches in the background. Resumable: chunks
 * already embedded with the current model are skipped.
 */
@Component
class EmbeddingIndexer {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingIndexer.class);
    static final int BATCH = 32;
    static final int MAX_TEXT = 4000;

    private final JdbcClient jdbc;
    private final AiProvider provider;
    private final ExecutorService executor;
    private final Set<UUID> running = ConcurrentHashMap.newKeySet();

    EmbeddingIndexer(JdbcClient jdbc, AiProvider provider, ExecutorService assistantExecutor) {
        this.jdbc = jdbc;
        this.provider = provider;
        this.executor = assistantExecutor;
    }

    /** Runs left over from a previous process are not running any more. */
    @EventListener(ApplicationReadyEvent.class)
    void markInterrupted() {
        int n = jdbc.sql("UPDATE chunk_index SET state = 'FAILED', error_message = 'Interrupted by a restart; start it again.' "
                + "WHERE state = 'EMBEDDING'").update();
        if (n > 0) {
            log.info("Marked {} interrupted embedding run(s) as failed", n);
        }
    }

    boolean available() {
        return provider.enabled() && provider.embedModel() != null;
    }

    /** Callers must have built the chunks first. */
    void start(UUID snapshotId) {
        if (!available()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "semantic-index-unavailable",
                    "No embedding model is configured on this server; code search uses keywords only.");
        }
        if (!running.add(snapshotId)) {
            return; // already running
        }
        jdbc.sql("UPDATE chunk_index SET state = 'EMBEDDING', embedding_model = :m, error_message = NULL, updated_at = now(), "
                        + "embedded = (SELECT count(*) FROM code_chunks WHERE snapshot_id = :s AND embedding_model = :m) "
                        + "WHERE snapshot_id = :s")
                .param("s", snapshotId).param("m", provider.embedModel()).update();
        try {
            executor.execute(() -> run(snapshotId));
        } catch (RejectedExecutionException e) {
            running.remove(snapshotId);
            fail(snapshotId, "The server is busy; try again in a minute.");
        }
    }

    private void run(UUID snapshotId) {
        String model = provider.embedModel();
        long start = System.nanoTime();
        try {
            while (true) {
                record Pending(long id, String text) {
                }
                List<Pending> batch = jdbc.sql("""
                        SELECT id, header || E'\\n' || content AS text FROM code_chunks
                         WHERE snapshot_id = :s AND (embedding_model IS DISTINCT FROM :m)
                         ORDER BY id LIMIT :n""")
                        .param("s", snapshotId).param("m", model).param("n", BATCH)
                        .query((rs, i) -> new Pending(rs.getLong("id"), rs.getString("text"))).list();
                if (batch.isEmpty()) {
                    break;
                }
                List<float[]> vectors = provider.embed(batch.stream()
                        .map(p -> p.text().length() > MAX_TEXT ? p.text().substring(0, MAX_TEXT) : p.text()).toList());
                for (int i = 0; i < batch.size(); i++) {
                    jdbc.sql("UPDATE code_chunks SET embedding = CAST(:v AS vector), embedding_model = :m WHERE id = :id")
                            .param("v", literal(vectors.get(i))).param("m", model).param("id", batch.get(i).id()).update();
                }
                jdbc.sql("UPDATE chunk_index SET embedded = embedded + :n, updated_at = now() WHERE snapshot_id = :s")
                        .param("n", batch.size()).param("s", snapshotId).update();
            }
            jdbc.sql("UPDATE chunk_index SET state = 'READY', updated_at = now() WHERE snapshot_id = :s")
                    .param("s", snapshotId).update();
            log.info("Semantic index of snapshot {} ready ({}) in {} s", snapshotId, model, (System.nanoTime() - start) / 1_000_000_000);
        } catch (AiProvider.AiException e) {
            fail(snapshotId, e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Embedding run of snapshot {} failed", snapshotId, e);
            fail(snapshotId, "The semantic index could not be built (internal error).");
        } finally {
            running.remove(snapshotId);
        }
    }

    private void fail(UUID snapshotId, String message) {
        jdbc.sql("UPDATE chunk_index SET state = 'FAILED', error_message = :e, updated_at = now() WHERE snapshot_id = :s")
                .param("e", message).param("s", snapshotId).update();
    }

    static String literal(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 10).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v[i]);
        }
        return sb.append(']').toString();
    }
}
