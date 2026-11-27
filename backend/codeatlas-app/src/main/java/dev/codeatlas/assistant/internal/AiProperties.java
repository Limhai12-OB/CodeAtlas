package dev.codeatlas.assistant.internal;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Server-side AI configuration. Users cannot point the server at arbitrary URLs (that would allow SSRF), so
 * the provider is configured by whoever runs CodeAtlas (decision #53).
 *
 * @param provider         {@code none} (default) or {@code ollama}
 * @param baseUrl          provider endpoint, e.g. http://localhost:11434
 * @param chatModel        model used for answers
 * @param embedModel       model used for the semantic index; empty disables semantic search
 * @param external         true when the provider runs outside the operator's control (source leaves the
 *                         deployment): then each project needs AI data-sharing consent
 * @param requestTimeout   longest a single provider call may take (an answer, or one embedding batch)
 * @param contextChars     budget of source text given to the model per question
 * @param maxSources       most source excerpts per question
 * @param maxQuestionChars longest question accepted
 * @param numCtx           context window requested from the model (tokens)
 */
@ConfigurationProperties(prefix = "codeatlas.ai")
record AiProperties(String provider, URI baseUrl, String chatModel, String embedModel, boolean external,
        Duration requestTimeout, int contextChars, int maxSources, int maxQuestionChars, int numCtx) {
}
