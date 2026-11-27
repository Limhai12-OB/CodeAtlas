package dev.codeatlas.engine.java;

import static org.assertj.core.api.Assertions.assertThat;

import dev.codeatlas.engine.model.CodeGraph;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Golden-file regression test: the complete graph of each fixture is compared with a reviewed JSON
 * snapshot in {@code src/test/resources/golden}. An intended engine change regenerates them with
 * {@code -Dgolden.update=true}; the diff is reviewed in the same commit.
 */
class GoldenGraphTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden");
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    @ParameterizedTest
    @ValueSource(strings = {"shop", "multi", "broken"})
    void graphMatchesGolden(String fixture) throws IOException {
        CodeGraph graph = Fixtures.analyze(fixture);
        String actual = JSON.writeValueAsString(graph) + "\n";
        Path golden = GOLDEN.resolve(fixture + ".json");

        if (Boolean.getBoolean("golden.update") || !Files.exists(golden)) {
            Files.createDirectories(GOLDEN);
            Files.writeString(golden, actual);
        }
        assertThat(actual).as("golden %s (regenerate with -Dgolden.update=true and review the diff)", golden)
                .isEqualTo(Files.readString(golden));
    }

    @ParameterizedTest
    @ValueSource(strings = {"shop", "multi"})
    void analysisIsDeterministic(String fixture) {
        assertThat(JSON.writeValueAsString(Fixtures.analyze(fixture)))
                .isEqualTo(JSON.writeValueAsString(Fixtures.analyze(fixture)));
    }
}
