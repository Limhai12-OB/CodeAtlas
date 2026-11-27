package dev.codeatlas.assistant.internal;

import dev.codeatlas.assistant.api.AssistantViews.Citation;
import dev.codeatlas.assistant.api.AssistantViews.MessageView;
import dev.codeatlas.assistant.api.AssistantViews.SessionSummary;
import dev.codeatlas.assistant.api.AssistantViews.SourceHit;
import dev.codeatlas.shared.error.ApiException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Chat sessions and messages, always scoped to (user, snapshot). */
@Component
class ChatStore {

    private final JdbcClient jdbc;
    private final ObjectMapper json;
    private final Clock clock;

    ChatStore(JdbcClient jdbc, ObjectMapper json, Clock clock) {
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    SessionSummary create(UUID userId, UUID snapshotId, String title) {
        UUID id = UUID.randomUUID();
        var now = Timestamp.from(clock.instant());
        jdbc.sql("INSERT INTO chat_sessions (id, snapshot_id, user_id, title, created_at, updated_at) VALUES (:id, :s, :u, :t, :n, :n)")
                .param("id", id).param("s", snapshotId).param("u", userId).param("t", title).param("n", now).update();
        return require(userId, snapshotId, id);
    }

    List<SessionSummary> list(UUID userId, UUID snapshotId) {
        return jdbc.sql("SELECT id, title, created_at, updated_at FROM chat_sessions WHERE user_id = :u AND snapshot_id = :s "
                        + "ORDER BY updated_at DESC LIMIT 100")
                .param("u", userId).param("s", snapshotId).query(this::session).list();
    }

    SessionSummary require(UUID userId, UUID snapshotId, UUID sessionId) {
        return jdbc.sql("SELECT id, title, created_at, updated_at FROM chat_sessions WHERE id = :id AND user_id = :u AND snapshot_id = :s")
                .param("id", sessionId).param("u", userId).param("s", snapshotId)
                .query(this::session).optional().orElseThrow(() -> ApiException.notFound("Chat session"));
    }

    void delete(UUID userId, UUID snapshotId, UUID sessionId) {
        int n = jdbc.sql("DELETE FROM chat_sessions WHERE id = :id AND user_id = :u AND snapshot_id = :s")
                .param("id", sessionId).param("u", userId).param("s", snapshotId).update();
        if (n == 0) {
            throw ApiException.notFound("Chat session");
        }
    }

    void rename(UUID sessionId, String title) {
        jdbc.sql("UPDATE chat_sessions SET title = :t WHERE id = :id").param("t", title).param("id", sessionId).update();
    }

    UUID addUserMessage(UUID sessionId, String content) {
        UUID id = UUID.randomUUID();
        var now = Timestamp.from(clock.instant());
        jdbc.sql("INSERT INTO chat_messages (id, session_id, role, content, created_at) VALUES (:id, :s, 'user', :c, :n)")
                .param("id", id).param("s", sessionId).param("c", content).param("n", now).update();
        jdbc.sql("UPDATE chat_sessions SET updated_at = :n WHERE id = :s").param("n", now).param("s", sessionId).update();
        return id;
    }

    MessageView addAssistantMessage(UUID sessionId, String content, List<Citation> citations, List<SourceHit> sources,
            List<Integer> invalid, boolean ungrounded, List<String> warnings, String model, String status) {
        UUID id = UUID.randomUUID();
        var now = Timestamp.from(clock.instant());
        Map<String, Object> retrieval = Map.of("sources", sources, "invalidCitations", invalid, "ungrounded", ungrounded,
                "warnings", warnings);
        jdbc.sql("""
                INSERT INTO chat_messages (id, session_id, role, content, citations, retrieval, model, status, created_at)
                VALUES (:id, :s, 'assistant', :c, CAST(:cit AS jsonb), CAST(:ret AS jsonb), :m, :st, :n)""")
                .param("id", id).param("s", sessionId).param("c", content).param("cit", json.writeValueAsString(citations))
                .param("ret", json.writeValueAsString(retrieval)).param("m", model).param("st", status).param("n", now).update();
        jdbc.sql("UPDATE chat_sessions SET updated_at = :n WHERE id = :s").param("n", now).param("s", sessionId).update();
        return new MessageView(id.toString(), "assistant", content, citations, sources, invalid, ungrounded, warnings, model,
                status, now.toInstant());
    }

    List<MessageView> messages(UUID sessionId) {
        return jdbc.sql("SELECT id, role, content, citations::text AS citations, retrieval::text AS retrieval, model, status, "
                        + "created_at FROM chat_messages WHERE session_id = :s ORDER BY created_at, id")
                .param("s", sessionId).query(this::message).list();
    }

    private SessionSummary session(ResultSet rs, int i) throws SQLException {
        return new SessionSummary(rs.getString("id"), rs.getString("title"), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private MessageView message(ResultSet rs, int i) throws SQLException {
        List<Citation> citations = json.readValue(rs.getString("citations"), new TypeReference<List<Citation>>() { });
        List<SourceHit> sources = new ArrayList<>();
        List<Integer> invalid = new ArrayList<>();
        boolean ungrounded = false;
        List<String> warnings = new ArrayList<>();
        String retrieval = rs.getString("retrieval");
        if (retrieval != null) {
            var node = json.readTree(retrieval);
            sources = json.convertValue(node.path("sources"), new TypeReference<List<SourceHit>>() { });
            invalid = json.convertValue(node.path("invalidCitations"), new TypeReference<List<Integer>>() { });
            ungrounded = node.path("ungrounded").asBoolean(false);
            node.path("warnings").forEach(w -> warnings.add(w.asString()));
        }
        return new MessageView(rs.getString("id"), rs.getString("role"), rs.getString("content"), citations,
                sources == null ? List.of() : sources, invalid == null ? List.of() : invalid, ungrounded, warnings, rs.getString("model"),
                rs.getString("status"), rs.getTimestamp("created_at").toInstant());
    }
}
