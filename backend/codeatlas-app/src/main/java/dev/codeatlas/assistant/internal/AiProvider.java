package dev.codeatlas.assistant.internal;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Thin provider abstraction (decision #11): chat streaming and embeddings, nothing else. */
interface AiProvider {

    record Message(String role, String content) {
    }

    record Health(boolean reachable, String problem) {
    }

    String name();

    boolean enabled();

    boolean external();

    String chatModel();

    /** Null when semantic search is not configured. */
    String embedModel();

    /** Streams the answer token by token; stops early when {@code cancelled} turns true. */
    void chat(List<Message> messages, Consumer<String> onToken, BooleanSupplier cancelled);

    List<float[]> embed(List<String> texts);

    Health health();

    /** Failure talking to the provider; the message is safe to show to users. */
    final class AiException extends RuntimeException {
        AiException(String message) {
            super(message);
        }

        AiException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
