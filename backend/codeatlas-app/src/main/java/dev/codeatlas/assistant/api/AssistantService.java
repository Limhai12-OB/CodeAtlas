package dev.codeatlas.assistant.api;

import dev.codeatlas.assistant.api.AssistantViews.AiStatus;
import dev.codeatlas.assistant.api.AssistantViews.IndexStatus;
import dev.codeatlas.assistant.api.AssistantViews.MessageView;
import dev.codeatlas.assistant.api.AssistantViews.SendMessage;
import dev.codeatlas.assistant.api.AssistantViews.SessionDetail;
import dev.codeatlas.assistant.api.AssistantViews.SessionSummary;
import dev.codeatlas.assistant.api.AssistantViews.SourceHit;
import java.util.List;
import java.util.UUID;

/** Code search (no AI needed) and the grounded assistant. Callers must have authorised the snapshot. */
public interface AssistantService {

    AiStatus status();

    IndexStatus indexStatus(UUID snapshotId);

    /** Builds the optional semantic index in the background. */
    IndexStatus startIndex(UUID ownerId, UUID snapshotId);

    /** Retrieval only: the source excerpts the assistant would use for {@code query}. */
    List<SourceHit> search(UUID ownerId, UUID snapshotId, String query, List<Long> contextNodeIds);

    List<SessionSummary> sessions(UUID ownerId, UUID snapshotId);

    SessionSummary createSession(UUID ownerId, UUID snapshotId, String title);

    SessionDetail session(UUID ownerId, UUID snapshotId, UUID sessionId);

    void deleteSession(UUID ownerId, UUID snapshotId, UUID sessionId);

    /**
     * Checks everything that can be refused (AI disabled, consent, busy, session) before returning; the
     * answer is then produced asynchronously into {@code sink}.
     */
    void answer(UUID ownerId, UUID snapshotId, UUID sessionId, SendMessage message, AnswerSink sink);

    /** Receives one streamed answer. Implementations must be thread-safe for a single producer. */
    interface AnswerSink {
        void sources(String userMessageId, List<SourceHit> sources);

        void token(String text);

        void done(MessageView message);

        void error(String message);

        /** False once the client has gone; generation then stops. */
        boolean open();
    }
}
