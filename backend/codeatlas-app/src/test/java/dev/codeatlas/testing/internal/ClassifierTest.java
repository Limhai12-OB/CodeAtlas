package dev.codeatlas.testing.internal;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.testing.api.TestingViews.Outcome;
import org.junit.jupiter.api.Test;

class ClassifierTest {

    static Outcome outcome(int status) {
        return Classifier.classify(status, null, null, false, null, false).outcome();
    }

    @Test
    void statusCodesMapToOutcomes() {
        assertThat(outcome(200)).isEqualTo(Outcome.PASSED);
        assertThat(outcome(204)).isEqualTo(Outcome.PASSED);
        assertThat(outcome(500)).isEqualTo(Outcome.FAILED);
        assertThat(outcome(503)).isEqualTo(Outcome.FAILED);
        assertThat(outcome(401)).isEqualTo(Outcome.NEEDS_AUTH);
        assertThat(outcome(403)).isEqualTo(Outcome.NEEDS_AUTH);
        assertThat(outcome(400)).isEqualTo(Outcome.INCONCLUSIVE);
        assertThat(outcome(422)).isEqualTo(Outcome.INCONCLUSIVE);
        assertThat(outcome(405)).isEqualTo(Outcome.WARNING);
        assertThat(outcome(404)).isEqualTo(Outcome.WARNING);
        assertThat(Classifier.classify(404, null, null, true, null, false).outcome()).isEqualTo(Outcome.INCONCLUSIVE);
    }

    @Test
    void redirectsToALoginPageNeedAuth() {
        assertThat(Classifier.classify(302, null, null, false, "/login?next=/x", false).outcome())
                .isEqualTo(Outcome.NEEDS_AUTH);
        assertThat(Classifier.classify(302, null, null, false, "/owners/1", false).outcome()).isEqualTo(Outcome.PASSED);
    }

    @Test
    void authMessagesSayWhetherAHeaderWasSent() {
        assertThat(Classifier.classify(401, null, null, false, null, false).message()).contains("Add an auth header");
        var rejected = Classifier.classify(401, null, null, false, null, true);
        assertThat(rejected.outcome()).isEqualTo(Outcome.NEEDS_AUTH);
        assertThat(rejected.message()).startsWith("Rejected the auth header (401)").doesNotContain("Add an auth header");
        assertThat(Classifier.classify(403, null, null, false, null, true).message()).contains("lack permission");
        assertThat(Classifier.classify(302, null, null, false, "/login", true).message())
                .isEqualTo("Redirects to a login page (302): the auth header was not accepted.");
    }

    @Test
    void declaredContentTypeIsChecked() {
        assertThat(Classifier.classify(200, "application/json;charset=UTF-8", "application/json", false, null, false).outcome())
                .isEqualTo(Outcome.PASSED);
        var html = Classifier.classify(200, "text/html", "application/json", false, null, false);
        assertThat(html.outcome()).isEqualTo(Outcome.WARNING);
        assertThat(html.message()).contains("text/html", "application/json");
        assertThat(Classifier.matches("text/csv", "application/json, text/*")).isTrue();
        assertThat(Classifier.classify(204, null, "application/json", false, null, false).outcome()).isEqualTo(Outcome.PASSED);
    }
}
