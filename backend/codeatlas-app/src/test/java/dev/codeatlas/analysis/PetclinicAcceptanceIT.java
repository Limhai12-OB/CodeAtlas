package dev.codeatlas.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.JsonNode;

/**
 * M2 exit criterion: a real import of spring-petclinic from GitHub reaches INVENTORY with correct
 * file counts. Needs network access, so it is opt-in:
 * {@code ./mvnw verify -Dcodeatlas.acceptance=true -Dit.test=PetclinicAcceptanceIT}.
 *
 * <p>Expected numbers were derived independently of CodeAtlas from the pinned commit's tarball
 * ({@code tar -tzf | grep}): 132 files, 30 main and 20 test Java files, Maven and Gradle builds side by side.
 */
@EnabledIfSystemProperty(named = "codeatlas.acceptance", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PetclinicAcceptanceIT {

    static final String PINNED_SHA = "3aae6ccdd35535054dc972439a461243d41655e2";

    @LocalServerPort
    int port;

    @Test
    void importsSpringPetclinicWithCorrectCounts() {
        ApiClient client = ApiClient.loggedIn(port, "acceptance");
        String projectId = AnalysisFlowIT.createGitHubProject(client, "https://github.com/spring-projects/spring-petclinic");

        String snapshotId = client.post("/api/v1/projects/" + projectId + "/analyses",
                "{\"ref\":\"" + PINNED_SHA + "\"}").json().get("snapshotId").asString();
        JsonNode detail = AnalysisFlowIT.awaitTerminal(client, snapshotId);

        assertThat(detail.at("/snapshot/status").asString()).as(detail.toString()).isEqualTo("COMPLETED");
        assertThat(detail.at("/snapshot/commitSha").asString()).isEqualTo(PINNED_SHA);
        JsonNode summary = detail.get("summary");
        assertThat(summary.at("/totals/files").asLong()).isEqualTo(132);
        assertThat(summary.at("/totals/javaSourceFiles").asLong()).isEqualTo(30);
        assertThat(summary.at("/totals/javaTestFiles").asLong()).isEqualTo(20);
        assertThat(summary.get("buildSystem").asString()).isEqualTo("MIXED");
        assertThat(summary.at("/skipped/count").asLong()).isZero();
        assertThat(summary.at("/excluded/count").asLong()).isZero();
        assertThat(AnalysisFlowIT.names(summary.get("sourceRoots"), "path")).containsExactly("src/main/java", "src/test/java");

        // M3 exit criterion: at most 10% of all call sites unresolved (every unresolved call counts against us).
        JsonNode code = detail.get("code");
        assertThat(code.get("filesParsed").asInt()).isEqualTo(50);
        assertThat(code.get("filesWithErrors").asInt()).isZero();
        assertThat(code.at("/calls/classifiedPercent").asDouble()).as(code.get("calls").toString()).isGreaterThanOrEqualTo(90.0);
        assertThat(code.at("/typeReferences/classifiedPercent").asDouble()).isGreaterThanOrEqualTo(95.0);
        System.out.println("petclinic calls: " + code.get("calls") + " types: " + code.get("typeReferences"));
    }
}
