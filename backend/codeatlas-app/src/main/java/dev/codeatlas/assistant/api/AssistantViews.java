package dev.codeatlas.assistant.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** AI assistant and code search. */
public final class AssistantViews {

    private AssistantViews() {
    }

    /**
     * @param external the provider runs outside the operator's control; projects then need AI data-sharing consent
     * @param problem  why the assistant cannot answer right now (null when it can)
     */
    public record AiStatus(String provider, boolean enabled, boolean external, @Schema(nullable = true) String chatModel,
            @Schema(nullable = true) String embedModel, boolean reachable, @Schema(nullable = true) String problem) {
    }

    public enum IndexState { NONE, LEXICAL, EMBEDDING, READY, FAILED }

    /**
     * @param semanticAvailable an embedding model is configured (the semantic index can be built)
     */
    public record IndexStatus(IndexState state, int chunks, int embedded, @Schema(nullable = true) String embeddingModel,
            boolean semanticAvailable, @Schema(nullable = true) String error) {
    }

    /**
     * A source excerpt found for a question. {@code number} is the [n] the model cites.
     *
     * @param matchedBy  why it was found: context, symbol, lexical, semantic
     * @param suspicious the excerpt contains text that addresses an AI assistant (possible prompt injection)
     */
    public record SourceHit(int number, long chunkId, @Schema(nullable = true) Long nodeId, String header, String path,
            int startLine, int endLine, @Schema(nullable = true) String excerpt, List<String> matchedBy, boolean suspicious) {
    }

    /** A citation that was checked against the sources the model was given. */
    public record Citation(int number, long chunkId, @Schema(nullable = true) Long nodeId, String path, int startLine,
            int endLine) {
    }

    public record SessionSummary(String id, String title, Instant createdAt, Instant updatedAt) {
    }

    /**
     * @param sources       what the model was given (assistant messages only)
     * @param invalidCitations [n] markers that did not match any given source (removed from {@code citations})
     * @param ungrounded    the answer cites none of its sources
     * @param warnings      deterministic safety checks of the answer (e.g. it repeats a web address from the code)
     * @param status        COMPLETE, CANCELLED or FAILED
     */
    public record MessageView(String id, String role, String content, List<Citation> citations, List<SourceHit> sources,
            List<Integer> invalidCitations, boolean ungrounded, List<String> warnings, @Schema(nullable = true) String model,
            String status, Instant createdAt) {
    }

    public record SessionDetail(SessionSummary session, List<MessageView> messages) {
    }

    /** @param contextNodeIds explorer nodes the question is about (their code is always included) */
    public record SendMessage(@NotBlank @Size(max = 4000) String content, @Size(max = 10) List<Long> contextNodeIds) {

        public SendMessage {
            contextNodeIds = contextNodeIds == null ? List.of() : List.copyOf(contextNodeIds);
        }
    }

    public record CreateSession(@Size(max = 200) String title) {
    }
}
