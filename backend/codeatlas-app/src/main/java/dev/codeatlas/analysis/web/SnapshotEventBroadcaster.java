package dev.codeatlas.analysis.web;

import dev.codeatlas.analysis.api.AnalysisService;
import dev.codeatlas.analysis.api.SnapshotView;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Pushes snapshot changes to SSE subscribers.
 *
 * <p>Changes are detected by polling the snapshot/job rows of subscribed snapshots only (one batched
 * query per tick, and none when nobody is listening). Because the source of truth is the database,
 * this works unchanged when the worker runs in a different process than the API.
 */
@Component
class SnapshotEventBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(SnapshotEventBroadcaster.class);
    static final Duration EMITTER_TIMEOUT = Duration.ofMinutes(30);

    private final AnalysisService analyses;
    private final Map<UUID, Set<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final Map<UUID, SnapshotView> lastSent = new ConcurrentHashMap<>();

    SnapshotEventBroadcaster(AnalysisService analyses) {
        this.analyses = analyses;
    }

    /** Caller must have authorised access to {@code current}. */
    SseEmitter subscribe(SnapshotView current) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT.toMillis());
        UUID id = current.id();
        Runnable remove = () -> unsubscribe(id, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());

        if (!send(emitter, current)) {
            return emitter;
        }
        if (current.status().isTerminal()) {
            emitter.complete();
            return emitter;
        }
        subscribers.computeIfAbsent(id, k -> new CopyOnWriteArraySet<>()).add(emitter);
        lastSent.putIfAbsent(id, current);
        return emitter;
    }

    @Scheduled(fixedDelay = 750)
    void publishChanges() {
        if (subscribers.isEmpty()) {
            return;
        }
        List<SnapshotView> views;
        try {
            views = analyses.views(Set.copyOf(subscribers.keySet()));
        } catch (RuntimeException e) {
            log.warn("Could not poll snapshot changes: {}", e.getMessage());
            return;
        }
        Set<UUID> seen = new java.util.HashSet<>();
        for (SnapshotView view : views) {
            seen.add(view.id());
            if (!Objects.equals(lastSent.get(view.id()), view)) {
                lastSent.put(view.id(), view);
                broadcast(view);
            }
        }
        // Snapshots that vanished (project deleted): end their streams.
        subscribers.keySet().stream().filter(id -> !seen.contains(id)).toList().forEach(this::completeAll);
    }

    @Scheduled(fixedDelay = 15_000)
    void keepAlive() {
        subscribers.forEach((id, emitters) -> emitters.forEach(e -> {
            try {
                e.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException ex) {
                unsubscribe(id, e);
            }
        }));
    }

    private void broadcast(SnapshotView view) {
        Set<SseEmitter> emitters = subscribers.getOrDefault(view.id(), Set.of());
        emitters.forEach(e -> send(e, view));
        if (view.status().isTerminal()) {
            completeAll(view.id());
        }
    }

    private void completeAll(UUID id) {
        Set<SseEmitter> emitters = subscribers.remove(id);
        lastSent.remove(id);
        if (emitters != null) {
            emitters.forEach(SseEmitter::complete);
        }
    }

    private boolean send(SseEmitter emitter, SnapshotView view) {
        try {
            emitter.send(SseEmitter.event().name("snapshot").data(view, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException e) {
            emitter.completeWithError(e);
            return false;
        }
    }

    private void unsubscribe(UUID id, SseEmitter emitter) {
        subscribers.computeIfPresent(id, (k, set) -> {
            set.remove(emitter);
            return set.isEmpty() ? null : set;
        });
        if (!subscribers.containsKey(id)) {
            lastSent.remove(id);
        }
    }
}
