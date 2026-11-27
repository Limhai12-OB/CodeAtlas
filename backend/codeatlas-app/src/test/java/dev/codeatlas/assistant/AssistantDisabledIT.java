package dev.codeatlas.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/** M8 exit criterion: with the default provider {@code none} the app works fully and the assistant says why it cannot answer. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AssistantDisabledIT {

    @LocalServerPort
    int port;

    @Test
    void codeSearchWorksAndChatIsRefusedClearly() {
        ApiClient alice = ApiClient.loggedIn(port, "alice");
        JsonNode status = alice.get("/api/v1/ai/status").json();
        assertThat(status.get("provider").asString()).isEqualTo("none");
        assertThat(status.get("enabled").asBoolean()).isFalse();
        assertThat(status.get("problem").asString()).contains("disabled");

        var started = alice.multipart("/api/v1/projects/upload", Map.of("name", "off-" + UUID.randomUUID()), "archive",
                "clinic.zip", dev.codeatlas.assistant.internal.AssistantFixtureAccess.zip()).json();
        String base = "/api/v1/snapshots/" + started.get("snapshotId").asString();
        ApiClient.await(Duration.ofSeconds(30), () -> alice.get(base).json().at("/snapshot/status").asString().equals("COMPLETED"));

        // Search needs no AI: keywords, split identifiers and symbol names.
        JsonNode hits = alice.get(base + "/assistant/search?q=How+does+OwnerController+find+an+owner").json();
        assertThat(hits).isNotEmpty();
        assertThat(hits.at("/0/header").asString()).startsWith("OwnerController#");
        assertThat(hits.at("/0/matchedBy").toString()).contains("symbol");
        assertThat(hits.at("/0/excerpt").asString()).isNotBlank();
        JsonNode config = alice.get(base + "/assistant/search?q=datasource+url").json();
        assertThat(config.at("/0/path").asString()).isEqualTo("src/main/resources/application.properties");

        JsonNode index = alice.get(base + "/assistant/index").json();
        assertThat(index.get("state").asString()).isEqualTo("LEXICAL");
        assertThat(index.get("chunks").asInt()).isGreaterThan(20);
        assertThat(index.get("semanticAvailable").asBoolean()).isFalse();
        assertThat(alice.post(base + "/assistant/index", null).status()).isEqualTo(503);

        String session = alice.post(base + "/chat/sessions", "{}").json().get("id").asString();
        var ask = alice.post(base + "/chat/sessions/" + session + "/messages", "{\"content\":\"What does OwnerController do?\"}");
        assertThat(ask.status()).isEqualTo(503);
        assertThat(ask.body()).contains("ai-disabled").contains("Code search still works");
    }
}
