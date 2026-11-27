package dev.codeatlas.identity;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AuthFlowIT {

    @LocalServerPort
    int port;

    ApiClient client;
    String email;

    @BeforeEach
    void setUp() {
        client = new ApiClient(port);
        email = "dev-" + UUID.randomUUID() + "@example.test";
    }

    @Test
    void registerLoginMeLogout() {
        var registered = client.post("/api/v1/auth/register", registerBody(email));
        assertThat(registered.status()).isEqualTo(201);
        assertThat(registered.json().get("email").asString()).isEqualTo(email);
        assertThat(registered.body()).doesNotContain("password");

        assertThat(client.get("/api/v1/auth/me").status()).as("registration does not log in").isEqualTo(401);

        var login = client.post("/api/v1/auth/login", loginBody(email.toUpperCase(), "correct-horse-battery"));
        assertThat(login.status()).isEqualTo(200);

        var me = client.get("/api/v1/auth/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.json().get("displayName").asString()).isEqualTo("Dev User");

        var projects = client.get("/api/v1/projects");
        assertThat(projects.status()).isEqualTo(200);
        assertThat(projects.json().isArray()).isTrue();
        assertThat(projects.json().size()).isZero();

        assertThat(client.post("/api/v1/auth/logout", null).status()).isEqualTo(204);
        assertThat(client.get("/api/v1/auth/me").status()).isEqualTo(401);
    }

    @Test
    void wrongPasswordIsRejectedWithProblemDetail() {
        client.post("/api/v1/auth/register", registerBody(email));

        var res = client.post("/api/v1/auth/login", loginBody(email, "wrong-password-123"));

        assertThat(res.status()).isEqualTo(401);
        assertThat(res.contentType()).startsWith("application/problem+json");
        assertThat(res.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:invalid-credentials");
    }

    @Test
    void unknownUserGetsSameErrorAsWrongPassword() {
        var res = client.post("/api/v1/auth/login", loginBody("nobody@example.test", "whatever-123456"));
        assertThat(res.status()).isEqualTo(401);
        assertThat(res.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:invalid-credentials");
    }

    @Test
    void duplicateEmailIsConflict() {
        assertThat(client.post("/api/v1/auth/register", registerBody(email)).status()).isEqualTo(201);

        var dup = client.post("/api/v1/auth/register", registerBody(email.toUpperCase()));

        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.json().get("type").asString()).isEqualTo("urn:codeatlas:problem:email-taken");
    }

    @Test
    void invalidRegistrationIsBadRequest() {
        var res = client.post("/api/v1/auth/register",
                "{\"email\":\"not-an-email\",\"password\":\"short\",\"displayName\":\"\"}");
        assertThat(res.status()).isEqualTo(400);
        assertThat(res.contentType()).startsWith("application/problem+json");
    }

    @Test
    void mutatingRequestWithoutCsrfTokenIsForbidden() {
        var res = client.post("/api/v1/auth/register", registerBody(email), false);
        assertThat(res.status()).isEqualTo(403);
    }

    @Test
    void apiRequiresAuthentication() {
        assertThat(client.get("/api/v1/projects").status()).isEqualTo(401);
    }

    @Test
    void unmappedPathsOutsideApiAreDenied() {
        assertThat(client.get("/actuator/env").status()).isIn(401, 403);
    }

    @Test
    void healthAndOpenApiArePublic() {
        assertThat(client.get("/actuator/health").status()).isEqualTo(200);
        var spec = client.get("/api/v1/openapi.json");
        assertThat(spec.status()).isEqualTo(200);
        assertThat(spec.body()).contains("/api/v1/projects");
    }

    private static String registerBody(String email) {
        return """
                {"email":"%s","password":"correct-horse-battery","displayName":"Dev User"}""".formatted(email);
    }

    private static String loginBody(String email, String password) {
        return """
                {"email":"%s","password":"%s"}""".formatted(email, password);
    }
}
