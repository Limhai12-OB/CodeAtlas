package dev.codeatlas.engine;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EngineInfoTest {

    @Test
    void versionIsResolvedFromBuild() {
        assertThat(EngineInfo.version())
                .isNotBlank()
                .doesNotContain("@");
    }
}
