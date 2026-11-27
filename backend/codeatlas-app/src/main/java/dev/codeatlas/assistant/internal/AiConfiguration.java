package dev.codeatlas.assistant.internal;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

@Configuration
class AiConfiguration {

    @Bean
    AiProvider aiProvider(AiProperties properties, ObjectMapper json) {
        return switch (properties.provider() == null ? "none" : properties.provider().trim().toLowerCase()) {
            case "none", "" -> new NoneProvider();
            case "ollama" -> {
                if (properties.baseUrl() == null || properties.chatModel() == null || properties.chatModel().isBlank()) {
                    throw new IllegalStateException("codeatlas.ai.provider=ollama needs base-url and chat-model");
                }
                String scheme = properties.baseUrl().getScheme();
                if (!"http".equals(scheme) && !"https".equals(scheme)) {
                    throw new IllegalStateException("codeatlas.ai.base-url must be http(s)");
                }
                yield new OllamaProvider(properties, json);
            }
            default -> throw new IllegalStateException("Unknown codeatlas.ai.provider: " + properties.provider()
                    + " (supported: none, ollama)");
        };
    }

    /** Generations and embedding runs; a full queue is reported as "busy" instead of piling up work. */
    @Bean(destroyMethod = "shutdownNow")
    ExecutorService assistantExecutor() {
        AtomicInteger n = new AtomicInteger();
        return new ThreadPoolExecutor(2, 4, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(8), r -> {
            Thread t = new Thread(r, "assistant-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }
}
