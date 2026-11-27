package dev.codeatlas;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exports the OpenAPI contract to {@code frontend/src/api/openapi.json}, the single source the
 * TypeScript client is generated from ({@code npm run gen:api}). CI fails if the committed file
 * differs from what the backend produces, so API drift can't go unnoticed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class OpenApiContractIT {

    private static final Path CONTRACT = Path.of("..", "..", "frontend", "src", "api", "openapi.json");

    @LocalServerPort
    int port;

    @Test
    void exportContract() throws IOException {
        var res = new ApiClient(port).get("/api/v1/openapi.json");
        assertThat(res.status()).isEqualTo(200);

        JsonMapper mapper = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
        String pretty = mapper.writeValueAsString(mapper.readTree(res.body())) + "\n";

        Files.createDirectories(CONTRACT.getParent());
        Files.writeString(CONTRACT, pretty);
        assertThat(pretty).contains("/api/v1/auth/login", "/api/v1/projects");
    }
}
