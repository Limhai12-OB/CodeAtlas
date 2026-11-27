package dev.codeatlas.ingestion.internal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class IngestionConfig {

    @Bean
    SafeArchiveExtractor safeArchiveExtractor(IngestionProperties properties) {
        return new SafeArchiveExtractor(properties.extractionLimits());
    }

    @Bean
    GitHubClient gitHubClient(IngestionProperties properties, JsonMapper jsonMapper) {
        return new GitHubClient(properties.ingestion().github(), jsonMapper);
    }
}
