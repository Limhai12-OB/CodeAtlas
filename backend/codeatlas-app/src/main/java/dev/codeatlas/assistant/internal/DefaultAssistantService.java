package dev.codeatlas.assistant.internal;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.SnapshotDetail;
import dev.codeatlas.analysis.api.SnapshotStatus;
import dev.codeatlas.assistant.api.AssistantService;
import dev.codeatlas.assistant.api.AssistantViews.AiStatus;
import dev.codeatlas.assistant.api.AssistantViews.Citation;
import dev.codeatlas.assistant.api.AssistantViews.IndexState;
import dev.codeatlas.assistant.api.AssistantViews.IndexStatus;
import dev.codeatlas.assistant.api.AssistantViews.MessageView;
import dev.codeatlas.assistant.api.AssistantViews.SendMessage;
import dev.codeatlas.assistant.api.AssistantViews.SessionDetail;
import dev.codeatlas.assistant.api.AssistantViews.SessionSummary;
import dev.codeatlas.assistant.api.AssistantViews.SourceHit;
import dev.codeatlas.projects.api.ProjectQueryService;
import dev.codeatlas.shared.error.ApiException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
class DefaultAssistantService implements AssistantService {

    private static final Logger log = LoggerFactory.getLogger(DefaultAssistantService.class);
    static final int HISTORY_MESSAGES = 6;
    static final int HISTORY_CHARS = 2000;
    static final String NOTHING_FOUND = "I could not find code related to this question in this snapshot. Try naming a class, "
            + "method or file, or ask from the Architecture Explorer with a node selected.";

    private final AiProvider provider;
    private final AiProperties properties;
    private final ChunkStore chunks;
    private final EmbeddingIndexer indexer;
    private final Retriever retriever;
    private final ChatStore chats;
    private final AnalysisService analyses;
    private final ProjectQueryService projects;
    private final ExecutorService executor;
    private final Set<UUID> generating = ConcurrentHashMap.newKeySet();

    DefaultAssistantService(AiProvider provider, AiProperties properties, ChunkStore chunks, EmbeddingIndexer indexer,
            Retriever retriever, ChatStore chats, AnalysisService analyses, ProjectQueryService projects,
            ExecutorService assistantExecutor) {
        this.provider = provider;
        this.properties = properties;
        this.chunks = chunks;
        this.indexer = indexer;
        this.retriever = retriever;
        this.chats = chats;
        this.analyses = analyses;
        this.projects = projects;
        this.executor = assistantExecutor;
    }

    @Override
    public AiStatus status() {
        var health = provider.health();
        return new AiStatus(provider.name(), provider.enabled(), provider.external(), provider.chatModel(), provider.embedModel(),
                health.reachable(), health.problem());
    }

    @Override
    public IndexStatus indexStatus(UUID snapshotId) {
        return chunks.status(snapshotId, indexer.available());
    }

    @Override
    public IndexStatus startIndex(UUID ownerId, UUID snapshotId) {
        requireCompleted(ownerId, snapshotId);
        requireConsent(ownerId, snapshotId); // embeddings send source text to the provider too
        chunks.ensureChunks(snapshotId);
        indexer.start(snapshotId);
        return indexStatus(snapshotId);
    }

    @Override
    public List<SourceHit> search(UUID ownerId, UUID snapshotId, String query, List<Long> contextNodeIds) {
        requireCompleted(ownerId, snapshotId);
        chunks.ensureChunks(snapshotId);
        // Semantic search embeds the query only: allowed when the provider is local or the project consented.
        List<Retriever.Hit> hits = retriever.retrieve(snapshotId, query, contextNodeIds, semanticUsable(ownerId, snapshotId),
                properties.maxSources() * 2, properties.contextChars() * 2);
        return toSources(hits, true);
    }

    @Override
    public List<SessionSummary> sessions(UUID ownerId, UUID snapshotId) {
        return chats.list(ownerId, snapshotId);
    }

    @Override
    public SessionSummary createSession(UUID ownerId, UUID snapshotId, String title) {
        requireCompleted(ownerId, snapshotId);
        return chats.create(ownerId, snapshotId, title == null || title.isBlank() ? "New conversation" : title.strip());
    }

    @Override
    public SessionDetail session(UUID ownerId, UUID snapshotId, UUID sessionId) {
        SessionSummary s = chats.require(ownerId, snapshotId, sessionId);
        return new SessionDetail(s, chats.messages(sessionId));
    }

    @Override
    public void deleteSession(UUID ownerId, UUID snapshotId, UUID sessionId) {
        chats.delete(ownerId, snapshotId, sessionId);
    }

    @Override
    public void answer(UUID ownerId, UUID snapshotId, UUID sessionId, SendMessage message, AnswerSink sink) {
        if (!provider.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ai-disabled",
                    "The AI assistant is disabled on this server. Code search still works.");
        }
        String question = message.content().strip();
        if (question.length() > properties.maxQuestionChars()) {
            throw ApiException.badRequest("question-too-long", "Questions can be at most " + properties.maxQuestionChars() + " characters");
        }
        SessionSummary session = chats.require(ownerId, snapshotId, sessionId);
        requireCompleted(ownerId, snapshotId);
        requireConsent(ownerId, snapshotId);
        if (!generating.add(ownerId)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "assistant-busy", "Wait for the current answer to finish");
        }
        try {
            List<MessageView> history = chats.messages(sessionId);
            boolean semantic = semanticUsable(ownerId, snapshotId);
            executor.execute(() -> {
                try {
                    produce(snapshotId, session, history, question, message.contextNodeIds(), semantic, sink);
                } finally {
                    generating.remove(ownerId);
                }
            });
        } catch (RejectedExecutionException e) {
            generating.remove(ownerId);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "assistant-busy", "The assistant is busy; try again shortly");
        }
    }

    private void produce(UUID snapshotId, SessionSummary session, List<MessageView> history, String question,
            List<Long> contextNodeIds, boolean semantic, AnswerSink sink) {
        UUID sessionId = UUID.fromString(session.id());
        StringBuilder answer = new StringBuilder();
        List<SourceHit> sources = List.of();
        try {
            chunks.ensureChunks(snapshotId);
            UUID userMessage = chats.addUserMessage(sessionId, question);
            if (history.isEmpty() && "New conversation".equals(session.title())) {
                chats.rename(sessionId, question.length() > 80 ? question.substring(0, 77) + "…" : question);
            }
            List<Retriever.Hit> hits = retriever.retrieve(snapshotId, question, contextNodeIds, semantic, properties.maxSources(),
                    properties.contextChars());
            sources = toSources(hits, false);
            sink.sources(userMessage.toString(), sources);
            if (hits.isEmpty()) {
                sink.token(NOTHING_FOUND);
                sink.done(chats.addAssistantMessage(sessionId, NOTHING_FOUND, List.of(), List.of(), List.of(), false, List.of(), null,
                        "COMPLETE"));
                return;
            }
            String nonce = Grounding.nonce();
            List<AiProvider.Message> messages = new ArrayList<>();
            messages.add(new AiProvider.Message("system", Grounding.SYSTEM_PROMPT));
            history.stream().filter(m -> "COMPLETE".equals(m.status()))
                    .skip(Math.max(0, history.size() - HISTORY_MESSAGES))
                    .forEach(m -> messages.add(new AiProvider.Message(m.role(),
                            m.content().length() > HISTORY_CHARS ? m.content().substring(0, HISTORY_CHARS) + " …" : m.content())));
            messages.add(new AiProvider.Message("user", Grounding.userMessage(question, hits, nonce)));

            provider.chat(messages, token -> {
                answer.append(token);
                sink.token(token);
            }, () -> !sink.open());

            boolean cancelled = !sink.open();
            String text = answer.toString().strip();
            var check = Grounding.citations(text, hits.size());
            List<Citation> citations = check.valid().stream().map(n -> {
                Retriever.Chunk c = hits.get(n - 1).chunk();
                return new Citation(n, c.id(), c.nodeId(), c.path(), c.startLine(), c.endLine());
            }).toList();
            MessageView saved = chats.addAssistantMessage(sessionId, text, citations, sources, check.invalid(),
                    citations.isEmpty() && !text.isEmpty(), Grounding.answerWarnings(text, hits), provider.chatModel(),
                    cancelled ? "CANCELLED" : "COMPLETE");
            if (!cancelled) {
                sink.done(saved);
            }
        } catch (AiProvider.AiException e) {
            chats.addAssistantMessage(sessionId, answer.toString(), List.of(), sources, List.of(), false, List.of(), provider.chatModel(), "FAILED");
            sink.error(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Assistant answer failed in session {}", sessionId, e);
            chats.addAssistantMessage(sessionId, answer.toString(), List.of(), sources, List.of(), false, List.of(), provider.chatModel(), "FAILED");
            sink.error("The answer could not be completed (internal error).");
        }
    }

    private static List<SourceHit> toSources(List<Retriever.Hit> hits, boolean withExcerpt) {
        List<SourceHit> sources = new ArrayList<>(hits.size());
        for (int i = 0; i < hits.size(); i++) {
            Retriever.Chunk c = hits.get(i).chunk();
            String excerpt = null;
            if (withExcerpt) {
                excerpt = c.content().length() > 600 ? c.content().substring(0, 600) + "…" : c.content();
            }
            sources.add(new SourceHit(i + 1, c.id(), c.nodeId(), c.header(), c.path(), c.startLine(), c.endLine(), excerpt,
                    List.copyOf(hits.get(i).matchedBy()), Grounding.looksLikeInjection(c.content())));
        }
        return sources;
    }

    private boolean semanticUsable(UUID ownerId, UUID snapshotId) {
        if (!indexer.available()) {
            return false;
        }
        IndexStatus status = chunks.status(snapshotId, true);
        boolean indexed = (status.state() == IndexState.READY || status.state() == IndexState.EMBEDDING)
                && provider.embedModel().equals(status.embeddingModel()) && status.embedded() > 0;
        return indexed && (!provider.external() || consented(ownerId, snapshotId));
    }

    private SnapshotDetail requireCompleted(UUID ownerId, UUID snapshotId) {
        SnapshotDetail detail = analyses.get(ownerId, snapshotId);
        if (detail.snapshot().status() != SnapshotStatus.COMPLETED) {
            throw new ApiException(HttpStatus.CONFLICT, "snapshot-not-completed", "The assistant needs a completed analysis");
        }
        return detail;
    }

    /** External providers receive source excerpts: only with the project's AI data-sharing consent (decision #14). */
    private void requireConsent(UUID ownerId, UUID snapshotId) {
        if (provider.external() && !consented(ownerId, snapshotId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ai-consent-required",
                    "This server's AI provider is external. Allow AI data sharing in the project settings first.");
        }
    }

    private boolean consented(UUID ownerId, UUID snapshotId) {
        UUID projectId = analyses.get(ownerId, snapshotId).snapshot().projectId();
        return projects.get(ownerId, projectId).aiExternalConsent();
    }
}
