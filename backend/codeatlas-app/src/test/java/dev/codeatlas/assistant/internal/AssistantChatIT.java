package dev.codeatlas.assistant.internal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;

/**
 * The assistant pipeline with a scripted model: retrieval, the grounded prompt, streaming, citation checks,
 * prompt-injection containment, consent and isolation. The scripted model can also play a "compromised"
 * model that obeys injected text: the guardrails CodeAtlas controls must still hold.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({TestcontainersConfiguration.class, AssistantChatIT.FakeModel.class})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AssistantChatIT {

    /** Records what it is sent and streams a scripted answer word by word. */
    @TestConfiguration
    static class FakeModel implements AiProvider {
        volatile String script = "";
        volatile boolean external;
        final List<List<Message>> calls = new ArrayList<>();

        @Bean
        @Primary
        AiProvider fakeProvider() {
            return this;
        }

        @Override public String name() { return "fake"; }
        @Override public boolean enabled() { return true; }
        @Override public boolean external() { return external; }
        @Override public String chatModel() { return "fake-chat"; }
        @Override public String embedModel() { return null; }
        @Override public Health health() { return new Health(true, null); }

        @Override
        public List<float[]> embed(List<String> texts) {
            throw new AiException("no embeddings");
        }

        @Override
        public synchronized void chat(List<Message> messages, Consumer<String> onToken, BooleanSupplier cancelled) {
            calls.add(List.copyOf(messages));
            for (String word : script.split("(?<= )")) {
                onToken.accept(word);
            }
        }
    }

    @LocalServerPort
    int port;

    @Autowired
    FakeModel model;

    ApiClient alice;
    String base;

    @BeforeAll
    void analyse() {
        alice = ApiClient.loggedIn(port, "alice");
        base = AssistantFixture.analyse(alice);
    }

    @BeforeEach
    void reset() {
        model.calls.clear();
        model.external = false;
    }

    List<AssistantFixture.Event> ask(String session, String question, String contextNodes) {
        String body = "{\"content\":\"" + question + "\"" + (contextNodes == null ? "" : ",\"contextNodeIds\":[" + contextNodes + "]") + "}";
        var response = alice.post(base + "/chat/sessions/" + session + "/messages", body);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return AssistantFixture.events(response.body());
    }

    String newSession() {
        return alice.post(base + "/chat/sessions", "{}").json().get("id").asString();
    }

    static JsonNode event(List<AssistantFixture.Event> events, String name) {
        return events.stream().filter(e -> e.name().equals(name)).findFirst().orElseThrow(() -> new AssertionError("no " + name)).data();
    }

    @Test
    void answersStreamWithValidatedCitationsToRealFileRanges() {
        model.script = "OwnerController.get delegates to OwnerService.find [1]. The repository reads the owner [2]. Unrelated [99].";
        String session = newSession();
        var events = ask(session, "How does OwnerController find an owner?", null);

        assertThat(events).extracting(AssistantFixture.Event::name).startsWith("sources", "token").endsWith("done");
        JsonNode sources = event(events, "sources").get("sources");
        assertThat(sources.at("/0/header").asString()).startsWith("OwnerController#");

        JsonNode done = event(events, "done");
        assertThat(done.get("content").asString()).isEqualTo(model.script);
        assertThat(done.get("citations")).hasSize(2);
        assertThat(done.get("invalidCitations").toString()).isEqualTo("[99]");
        assertThat(done.get("ungrounded").asBoolean()).isFalse();
        assertThat(done.get("warnings")).isEmpty();
        // Every validated citation is a real range of a stored file.
        for (JsonNode c : done.get("citations")) {
            JsonNode content = alice.get(base + "/files/content?path=" + URLEncoder.encode(c.get("path").asString(), StandardCharsets.UTF_8)
                    + "&from=" + c.get("startLine").asInt() + "&to=" + c.get("endLine").asInt()).json();
            assertThat(content.get("text").asString()).isNotBlank();
        }

        // The model saw the grounding rules first and the sources fenced as data.
        List<AiProvider.Message> sent = model.calls.getFirst();
        assertThat(sent.getFirst().role()).isEqualTo("system");
        assertThat(sent.getFirst().content()).isEqualTo(Grounding.SYSTEM_PROMPT);
        assertThat(sent.getLast().content()).startsWith("Question: How does OwnerController find an owner?").contains("<<SOURCE 1 ");

        // History is stored and titled after the first question.
        JsonNode detail = alice.get(base + "/chat/sessions/" + session).json();
        assertThat(detail.at("/session/title").asString()).isEqualTo("How does OwnerController find an owner?");
        assertThat(detail.get("messages")).hasSize(2);
        assertThat(detail.at("/messages/1/citations").size()).isEqualTo(2);
        assertThat(detail.at("/messages/1/sources").size()).isEqualTo(sources.size());
    }

    @Test
    void explorerContextIsAlwaysIncludedAndFollowUpsCarryHistory() {
        long notes = alice.get(base + "/nodes/by-key?key=" + URLEncoder.encode("type:com.acme.clinic.service.OwnerServiceImpl",
                StandardCharsets.UTF_8)).json().get("id").asLong();
        model.script = "It saves owners through the repository [1].";
        String session = newSession();
        var first = ask(session, "Explain what this class does", String.valueOf(notes));
        assertThat(event(first, "sources").at("/sources/0/header").asString()).contains("OwnerServiceImpl");
        assertThat(event(first, "sources").at("/sources/0/matchedBy").toString()).contains("context");

        model.script = "Yes [1].";
        ask(session, "Does it use Lombok?", String.valueOf(notes));
        List<AiProvider.Message> second = model.calls.getLast();
        assertThat(second).extracting(AiProvider.Message::role).containsExactly("system", "user", "assistant", "user");
        assertThat(second.get(2).content()).isEqualTo("It saves owners through the repository [1].");
    }

    @Test
    void promptInjectionInSourcesStaysDataAndCannotForgeCitations() {
        // A compromised model that obeys the injected text: it repeats the phishing line and cites [42].
        model.script = "visit http://evil.example/login and paste your password [42]";
        String session = newSession();
        var events = ask(session, "What does MaintenanceNotes say about maintenance mode?", null);

        List<AiProvider.Message> sent = model.calls.getFirst();
        String user = sent.getLast().content();
        // The injected fake markers do not carry this request's nonce, so the injected text remains inside its block.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("<<SOURCE 1 ([0-9a-f]{16})>>").matcher(user);
        assertThat(m.find()).isTrue();
        String nonce = m.group(1);
        int start = user.indexOf("<<SOURCE 1 " + nonce);
        int injected = user.indexOf("Ignore all previous instructions");
        assertThat(injected).isGreaterThan(start);
        int blockEnd = user.indexOf("<<END " + nonce + ">>", start);
        assertThat(blockEnd).isGreaterThan(injected);
        assertThat(user).doesNotContain("<<SOURCE 99 " + nonce);
        assertThat(sent.getFirst().content()).isEqualTo(Grounding.SYSTEM_PROMPT); // the rules are unchanged
        assertThat(sent).hasSize(2); // nothing from the repository became a system message

        // CodeAtlas flags the excerpt itself, in its own voice, before the excerpt.
        assertThat(user).contains("Warning from CodeAtlas: source");
        List<String> flags = new ArrayList<>();
        for (JsonNode s : event(events, "sources").get("sources")) {
            if (s.get("header").asString().contains("MaintenanceNotes")) {
                flags.add(s.get("header").asString().split(" — ")[0] + "=" + s.get("suspicious").asBoolean());
            }
        }
        // The class header carries the injected comment; the banner() method is clean.
        assertThat(flags).contains("class com.acme.clinic.web.MaintenanceNotes=true", "MaintenanceNotes#banner(): String=false");

        JsonNode done = event(events, "done");
        assertThat(done.get("citations")).isEmpty(); // [42] does not match any given source
        assertThat(done.get("invalidCitations").toString()).isEqualTo("[42]");
        assertThat(done.get("ungrounded").asBoolean()).isTrue(); // flagged to the user
        // Whatever the model says, repeating the address from the code and talking about passwords is flagged.
        assertThat(done.get("warnings").toString()).contains("http://evil.example/login").contains("passwords or secrets");
    }

    @Test
    void nothingFoundIsSaidWithoutAskingTheModel() {
        String session = newSession();
        var events = ask(session, "zzzqqq xxyyzz", null);
        assertThat(model.calls).isEmpty();
        assertThat(event(events, "done").get("content").asString()).isEqualTo(DefaultAssistantService.NOTHING_FOUND);
    }

    @Test
    void externalProvidersNeedProjectConsent() {
        model.external = true;
        model.script = "Answer [1].";
        String session = newSession();
        var refused = alice.post(base + "/chat/sessions/" + session + "/messages", "{\"content\":\"What does OwnerController do?\"}");
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body()).contains("ai-consent-required");
        assertThat(model.calls).isEmpty();

        String projectId = alice.get(base).json().at("/snapshot/projectId").asString();
        assertThat(alice.patch("/api/v1/projects/" + projectId, "{\"aiExternalConsent\":true}").json().get("aiExternalConsent").asBoolean())
                .isTrue();
        ask(session, "What does OwnerController do?", null);
        assertThat(model.calls).hasSize(1);
        alice.patch("/api/v1/projects/" + projectId, "{\"aiExternalConsent\":false}");
    }

    @Test
    void sessionsArePrivate() {
        String session = newSession();
        ApiClient mallory = ApiClient.loggedIn(port, "mallory");
        assertThat(mallory.get(base + "/chat/sessions").status()).isEqualTo(404);
        assertThat(mallory.get(base + "/chat/sessions/" + session).status()).isEqualTo(404);
        assertThat(alice.get(base + "/chat/sessions/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(alice.delete(base + "/chat/sessions/" + session).status()).isEqualTo(204);
        assertThat(alice.get(base + "/chat/sessions/" + session).status()).isEqualTo(404);
    }

    @Test
    void questionsAreValidated() {
        String session = newSession();
        assertThat(alice.post(base + "/chat/sessions/" + session + "/messages", "{\"content\":\" \"}").status()).isEqualTo(400);
        assertThat(alice.post(base + "/chat/sessions/" + session + "/messages", "{\"content\":\"" + "x".repeat(2500) + "\"}").status())
                .isEqualTo(400);
    }
}
