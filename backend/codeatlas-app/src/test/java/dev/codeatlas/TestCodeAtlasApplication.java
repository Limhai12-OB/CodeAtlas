package dev.codeatlas;

import dev.codeatlas.support.TestcontainersConfiguration;
import org.springframework.boot.SpringApplication;

/** Runs the app against a throwaway Testcontainers Postgres: {@code ./mvnw -pl codeatlas-app spring-boot:test-run}. */
public class TestCodeAtlasApplication {

    public static void main(String[] args) {
        SpringApplication.from(CodeAtlasApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
