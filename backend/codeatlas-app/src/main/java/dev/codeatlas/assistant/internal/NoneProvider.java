package dev.codeatlas.assistant.internal;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** AI switched off: retrieval and code search keep working, generation is unavailable. */
final class NoneProvider implements AiProvider {

    @Override
    public String name() {
        return "none";
    }

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public boolean external() {
        return false;
    }

    @Override
    public String chatModel() {
        return null;
    }

    @Override
    public String embedModel() {
        return null;
    }

    @Override
    public void chat(List<Message> messages, Consumer<String> onToken, BooleanSupplier cancelled) {
        throw new AiException("AI is disabled on this server");
    }

    @Override
    public List<float[]> embed(List<String> texts) {
        throw new AiException("AI is disabled on this server");
    }

    @Override
    public Health health() {
        return new Health(false, "AI is disabled on this server (provider: none)");
    }
}
