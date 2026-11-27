package dev.codeatlas.projects;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** Project data must never leak across users. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ProjectIsolationIT {

    @LocalServerPort
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void usersSeeOnlyTheirOwnProjects() {
        ApiClient alice = loggedInClient("alice");
        ApiClient bob = loggedInClient("bob");

        UUID aliceId = UUID.fromString(alice.get("/api/v1/auth/me").json().get("id").asString());
        jdbc.update("INSERT INTO projects (id, owner_id, name, source_type, repository_url) VALUES (?, ?, ?, 'GITHUB', ?)",
                UUID.randomUUID(), aliceId, "petclinic", "https://github.com/spring-projects/spring-petclinic");

        var aliceProjects = alice.get("/api/v1/projects").json();
        assertThat(aliceProjects.size()).isEqualTo(1);
        assertThat(aliceProjects.get(0).get("name").asString()).isEqualTo("petclinic");
        assertThat(aliceProjects.get(0).get("sourceType").asString()).isEqualTo("GITHUB");

        assertThat(bob.get("/api/v1/projects").json().size()).isZero();
    }

    private ApiClient loggedInClient(String name) {
        ApiClient client = new ApiClient(port);
        String email = name + "-" + UUID.randomUUID() + "@example.test";
        client.post("/api/v1/auth/register", """
                {"email":"%s","password":"correct-horse-battery","displayName":"%s"}""".formatted(email, name));
        assertThat(client.post("/api/v1/auth/login", """
                {"email":"%s","password":"correct-horse-battery"}""".formatted(email)).status()).isEqualTo(200);
        return client;
    }
}
