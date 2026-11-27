package dev.codeatlas.shared.ops;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.servers.Server;
import java.util.ArrayList;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI codeAtlasOpenApi() {
        // Relative server URL keeps the exported contract deterministic and same-origin.
        return new OpenAPI().servers(List.of(new Server().url("/"))).info(new Info()
                .title("CodeAtlas API")
                .version("v1")
                .description("Session-cookie authenticated. Mutating requests require the CSRF token "
                        + "from GET /api/v1/auth/csrf in the header it names."));
    }

    /**
     * Response DTOs are Java records serialised with every key present, so their properties are
     * marked {@code required} (nullability is declared separately with {@code @Schema(nullable = true)}).
     * Schemas that already carry a {@code required} list — request bodies with bean validation —
     * are left untouched. This gives the generated TypeScript client exact, non-optional types.
     */
    @Bean
    OpenApiCustomizer requiredPropertiesByDefault() {
        return api -> {
            if (api.getComponents() == null || api.getComponents().getSchemas() == null) {
                return;
            }
            for (Schema<?> schema : api.getComponents().getSchemas().values()) {
                if (schema.getProperties() != null && schema.getRequired() == null) {
                    schema.setRequired(new ArrayList<>(schema.getProperties().keySet()));
                }
            }
        };
    }
}
