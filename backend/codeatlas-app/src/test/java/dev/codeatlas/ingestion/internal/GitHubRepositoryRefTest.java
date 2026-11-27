package dev.codeatlas.ingestion.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.codeatlas.ingestion.api.GitHubRepositoryRef;
import dev.codeatlas.ingestion.api.IngestionException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GitHubRepositoryRefTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "https://github.com/spring-projects/spring-petclinic",
            "https://github.com/spring-projects/spring-petclinic/",
            "https://github.com/spring-projects/spring-petclinic.git",
            "https://www.github.com/spring-projects/spring-petclinic",
            "  https://GitHub.com/spring-projects/spring-petclinic  "})
    void acceptsRepositoryUrls(String url) {
        GitHubRepositoryRef ref = GitHubRepositoryRef.parse(url);
        assertThat(ref.fullName()).isEqualTo("spring-projects/spring-petclinic");
        assertThat(ref.canonicalUrl()).isEqualTo("https://github.com/spring-projects/spring-petclinic");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://github.com/a/b",                       // not https
            "https://github.com.evil.example/a/b",         // look-alike host
            "https://evil.example/github.com/a/b",
            "https://github.com/a",                        // missing repo
            "https://github.com/a/b/tree/main",            // extra path
            "https://github.com/a/b?x=1",
            "https://user@github.com/a/b",
            "https://github.com/../b",
            "https://github.com/a/..",
            "https://github.com/-bad/b",
            "file:///etc/passwd",
            ""})
    void rejectsEverythingElse(String url) {
        assertThatThrownBy(() -> GitHubRepositoryRef.parse(url))
                .isInstanceOf(IngestionException.class)
                .hasMessageContaining("GitHub repository URL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "release/1.0", "v2.3.1", "3f2c1e9", "feature_x-y"})
    void acceptsRefs(String ref) {
        assertThat(GitHubRepositoryRef.validateRef(ref)).isEqualTo(ref);
    }

    @ParameterizedTest
    @ValueSource(strings = {"../main", "a/../b", "/main", "main/", "a b", "a?b", "a#b", "a%2Fb"})
    void rejectsUnsafeRefs(String ref) {
        assertThatThrownBy(() -> GitHubRepositoryRef.validateRef(ref)).isInstanceOf(IngestionException.class);
    }
}
