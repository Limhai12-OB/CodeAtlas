package dev.codeatlas.testing.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class TargetsTest {

    @Test
    void targetsAreNormalisedAndLookedUpExactly() {
        Targets targets = new Targets(List.of("HTTP://Host.Docker.Internal:8080/", "https://staging.example.com:443/app/"));
        assertThat(targets.labels()).containsExactly("http://host.docker.internal:8080", "https://staging.example.com/app");
        assertThat(targets.find("http://host.docker.internal:8080")).isPresent();
        assertThat(targets.find("http://host.docker.internal:8080/")).isEmpty(); // never parsed: exact match only
        assertThat(targets.find("http://169.254.169.254")).isEmpty();
        assertThat(targets.find(null)).isEmpty();
        assertThat(new Targets(List.of()).enabled()).isFalse();
    }

    @Test
    void ipv6AndDefaultPortsAreHandled() {
        Targets.Target t = Targets.parse("http://[::1]:9000");
        assertThat(t.host()).isEqualTo("::1");
        assertThat(t.label()).isEqualTo("http://[::1]:9000");
        assertThat(Targets.parse("http://h:80").label()).isEqualTo("http://h");
        assertThat(Targets.effectivePort("https", -1)).isEqualTo(443);
    }

    @Test
    void unsafeEntriesStopStartup() {
        for (String bad : List.of("ftp://h", "file:///etc/passwd", "http://user:pw@h", "http://h?x=1", "http://h#f",
                "http:///nohost", "http://h/a/../b", "not a url")) {
            assertThatThrownBy(() -> Targets.parse(bad)).as(bad).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("codeatlas.testing.targets");
        }
    }
}
