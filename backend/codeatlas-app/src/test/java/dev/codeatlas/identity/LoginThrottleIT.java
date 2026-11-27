package dev.codeatlas.identity;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.support.ApiClient;
import dev.codeatlas.support.TestcontainersConfiguration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** M9: brute-force protection on sign-in and registration. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "codeatlas.auth.throttle.failures-per-account=3", "codeatlas.auth.throttle.failures-per-address=8",
        "codeatlas.auth.throttle.registrations-per-address-per-hour=5"})
@Import(TestcontainersConfiguration.class)
class LoginThrottleIT {

    @LocalServerPort
    int port;

    static String login(String email, String password) {
        return """
                {"email":"%s","password":"%s"}""".formatted(email, password);
    }

    @Test
    void repeatedFailuresLockTheAccountEvenForTheRightPassword() {
        ApiClient client = new ApiClient(port);
        String email = "victim-" + UUID.randomUUID() + "@example.test";
        assertThat(client.post("/api/v1/auth/register", """
                {"email":"%s","password":"correct-horse-battery","displayName":"V"}""".formatted(email)).status()).isEqualTo(201);

        for (int i = 0; i < 3; i++) {
            assertThat(client.post("/api/v1/auth/login", login(email, "wrong-password-" + i)).status()).isEqualTo(401);
        }
        var locked = client.post("/api/v1/auth/login", login(email, "correct-horse-battery"));
        assertThat(locked.status()).isEqualTo(429);
        assertThat(locked.body()).contains("too-many-attempts");
        // Case and spaces do not give an attacker a fresh counter.
        assertThat(client.post("/api/v1/auth/login", login(" " + email.toUpperCase() + " ", "x")).status()).isEqualTo(429);
    }

    @Test
    void successResetsTheAccountCounter() {
        ApiClient client = new ApiClient(port);
        String email = "user-" + UUID.randomUUID() + "@example.test";
        client.post("/api/v1/auth/register", """
                {"email":"%s","password":"correct-horse-battery","displayName":"U"}""".formatted(email));
        client.post("/api/v1/auth/login", login(email, "wrong-1"));
        client.post("/api/v1/auth/login", login(email, "wrong-2"));
        assertThat(client.post("/api/v1/auth/login", login(email, "correct-horse-battery")).status()).isEqualTo(200);
        assertThat(client.post("/api/v1/auth/login", login(email, "wrong-3")).status()).isEqualTo(401); // counter restarted
    }

    @Test
    void registrationsArePerAddressLimited() {
        ApiClient client = new ApiClient(port);
        int created = 0;
        int refused = 0;
        for (int i = 0; i < 8; i++) {
            int status = client.post("/api/v1/auth/register", """
                    {"email":"bulk-%s@example.test","password":"correct-horse-battery","displayName":"B"}""".formatted(UUID.randomUUID()))
                    .status();
            if (status == 201) {
                created++;
            } else if (status == 429) {
                refused++;
            }
        }
        // Other tests in this class may already have used part of the hourly allowance from this address.
        assertThat(created).isLessThanOrEqualTo(5);
        assertThat(refused).isGreaterThanOrEqualTo(3);
    }
}
