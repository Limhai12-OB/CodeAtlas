package dev.codeatlas.assistant.web;

import dev.codeatlas.assistant.api.AssistantService;
import dev.codeatlas.assistant.api.AssistantViews.AiStatus;
import dev.codeatlas.assistant.api.AssistantViews.CreateSession;
import dev.codeatlas.assistant.api.AssistantViews.IndexStatus;
import dev.codeatlas.assistant.api.AssistantViews.MessageView;
import dev.codeatlas.assistant.api.AssistantViews.SendMessage;
import dev.codeatlas.assistant.api.AssistantViews.SessionDetail;
import dev.codeatlas.assistant.api.AssistantViews.SessionSummary;
import dev.codeatlas.assistant.api.AssistantViews.SourceHit;
import dev.codeatlas.graph.api.SnapshotAccess;
import dev.codeatlas.identity.api.AuthenticatedUser;
import dev.codeatlas.shared.error.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Code search, semantic index and grounded chat. Snapshot routes are ownership-checked first. */
@RestController
class AssistantController {

    private static final Duration STREAM_TIMEOUT = Duration.ofMinutes(5);

    private final SnapshotAccess access;
    private final AssistantService assistant;

    AssistantController(SnapshotAccess access, AssistantService assistant) {
        this.access = access;
        this.assistant = assistant;
    }

    /** Which provider is configured and whether it can answer right now. */
    @GetMapping("/api/v1/ai/status")
    AiStatus status() {
        return assistant.status();
    }

    @GetMapping("/api/v1/snapshots/{snapshotId}/assistant/index")
    IndexStatus index(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return assistant.indexStatus(snapshotId);
    }

    /** Builds the semantic index (embeddings) in the background; needs an embedding model. */
    @PostMapping("/api/v1/snapshots/{snapshotId}/assistant/index")
    @ResponseStatus(HttpStatus.ACCEPTED)
    IndexStatus buildIndex(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return assistant.startIndex(user.id(), snapshotId);
    }

    /** Code search over source excerpts: keywords and identifiers, plus meaning when a semantic index exists. No AI needed. */
    @GetMapping("/api/v1/snapshots/{snapshotId}/assistant/search")
    List<SourceHit> search(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @RequestParam String q, @RequestParam(required = false) String nodes) {
        access.requireReadable(user.id(), snapshotId);
        if (q.isBlank() || q.length() > 500) {
            throw ApiException.badRequest("invalid-query", "The search text must be 1 to 500 characters");
        }
        return assistant.search(user.id(), snapshotId, q, nodeIds(nodes));
    }

    @GetMapping("/api/v1/snapshots/{snapshotId}/chat/sessions")
    List<SessionSummary> sessions(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId) {
        access.requireReadable(user.id(), snapshotId);
        return assistant.sessions(user.id(), snapshotId);
    }

    @PostMapping("/api/v1/snapshots/{snapshotId}/chat/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    SessionSummary createSession(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @Valid @RequestBody(required = false) CreateSession body) {
        access.requireReadable(user.id(), snapshotId);
        return assistant.createSession(user.id(), snapshotId, body == null ? null : body.title());
    }

    @GetMapping("/api/v1/snapshots/{snapshotId}/chat/sessions/{sessionId}")
    SessionDetail session(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable UUID sessionId) {
        access.requireReadable(user.id(), snapshotId);
        return assistant.session(user.id(), snapshotId, sessionId);
    }

    @DeleteMapping("/api/v1/snapshots/{snapshotId}/chat/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteSession(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable UUID sessionId) {
        access.requireReadable(user.id(), snapshotId);
        assistant.deleteSession(user.id(), snapshotId, sessionId);
    }

    /**
     * Asks a question. Responds with an event stream: {@code sources} (the excerpts given to the model),
     * {@code token} (answer text), then {@code done} (the saved message with validated citations) or
     * {@code error}. Closing the connection stops the generation.
     */
    @Operation(summary = "Ask a question (Server-Sent Events: sources, token, done, error)")
    @PostMapping(value = "/api/v1/snapshots/{snapshotId}/chat/sessions/{sessionId}/messages",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter ask(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID snapshotId,
            @PathVariable UUID sessionId, @Valid @RequestBody SendMessage message) {
        access.requireReadable(user.id(), snapshotId);
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT.toMillis());
        AtomicBoolean open = new AtomicBoolean(true);
        emitter.onCompletion(() -> open.set(false));
        emitter.onTimeout(() -> open.set(false));
        emitter.onError(e -> open.set(false));
        assistant.answer(user.id(), snapshotId, sessionId, message, new AssistantService.AnswerSink() {
            @Override
            public void sources(String userMessageId, List<SourceHit> sources) {
                send("sources", Map.of("userMessageId", userMessageId, "sources", sources));
            }

            @Override
            public void token(String text) {
                send("token", Map.of("t", text));
            }

            @Override
            public void done(MessageView saved) {
                send("done", saved);
                emitter.complete();
            }

            @Override
            public void error(String text) {
                send("error", Map.of("message", text));
                emitter.complete();
            }

            @Override
            public boolean open() {
                return open.get();
            }

            private synchronized void send(String event, Object data) {
                if (!open.get()) {
                    return;
                }
                try {
                    emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
                } catch (IOException | IllegalStateException e) {
                    open.set(false); // the client went away
                }
            }
        });
        return emitter;
    }

    private static List<Long> nodeIds(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Long::parseLong).toList();
            if (ids.size() > 10) {
                throw ApiException.badRequest("invalid-nodes", "At most 10 context nodes");
            }
            return ids;
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("invalid-nodes", "nodes must be comma-separated node ids");
        }
    }
}
