package dev.codeatlas.shared.ops;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.servers.Server;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    private static final String REF_PREFIX = "#/components/schemas/";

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
     * Response DTOs are Java records serialised with every key present, so every property of a schema
     * reachable from a <em>response</em> is marked {@code required} (nullability is declared with
     * {@code @Schema(nullable = true)}). Request-only schemas keep what bean validation produced, so
     * optional request fields (e.g. PATCH bodies) stay optional. Result: exact TypeScript types.
     */
    @Bean
    OpenApiCustomizer requiredResponseProperties() {
        return api -> {
            if (api.getComponents() == null || api.getComponents().getSchemas() == null || api.getPaths() == null) {
                return;
            }
            Map<String, Schema> schemas = api.getComponents().getSchemas();
            schemas.values().forEach(OpenApiConfig::normaliseNullableRefs);
            Deque<Schema<?>> queue = new ArrayDeque<>();
            api.getPaths().values().forEach(path -> path.readOperations().stream()
                    .map(Operation::getResponses).filter(r -> r != null)
                    .flatMap(r -> r.values().stream())
                    .map(r -> r.getContent()).filter(c -> c != null)
                    .flatMap((Content c) -> c.values().stream())
                    .map(m -> m.getSchema()).filter(s -> s != null)
                    .forEach(queue::add));

            Set<String> visited = new HashSet<>();
            while (!queue.isEmpty()) {
                Schema<?> schema = queue.poll();
                if (schema.get$ref() != null) {
                    String name = schema.get$ref().substring(REF_PREFIX.length());
                    if (visited.add(name) && schemas.containsKey(name)) {
                        Schema<?> target = schemas.get(name);
                        if (target.getProperties() != null && target.getRequired() == null) {
                            target.setRequired(new ArrayList<>(target.getProperties().keySet()));
                        }
                        queue.add(target);
                    }
                    continue;
                }
                if (schema.getProperties() != null) {
                    schema.getProperties().values().forEach(p -> queue.add((Schema<?>) p));
                }
                if (schema.getItems() != null) {
                    queue.add(schema.getItems());
                }
                if (schema.getOneOf() != null) {
                    schema.getOneOf().forEach(o -> queue.add((Schema<?>) o));
                }
                if (schema.getAdditionalProperties() instanceof Schema<?> additional) {
                    queue.add(additional);
                }
            }
        };
    }

    /**
     * springdoc renders {@code @Schema(nullable = true)} on an object-typed property as
     * {@code {"type":"null","$ref":...}}; sibling keywords next to {@code $ref} are ignored by tooling,
     * so the property would look non-nullable. Rewrite to the OpenAPI 3.1 form {@code oneOf: [$ref, null]}.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void normaliseNullableRefs(Schema<?> schema) {
        if (schema.getProperties() == null) {
            return;
        }
        Map<String, Schema> properties = (Map) schema.getProperties();
        properties.replaceAll((name, p) -> {
            boolean nullable = "null".equals(p.getType()) || p.getTypes() != null && p.getTypes().contains("null");
            if (p.get$ref() == null || !nullable) {
                return p;
            }
            Schema ref = new Schema<>().$ref(p.get$ref());
            Schema nullType = new Schema<>();
            nullType.addType("null");
            Schema oneOf = new Schema<>();
            oneOf.setOneOf(List.of(ref, nullType));
            oneOf.setDescription(p.getDescription());
            return oneOf;
        });
    }
}
