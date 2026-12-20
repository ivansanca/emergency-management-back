package com.emergencias.emergency_management.config;

import com.emergencias.emergency_management.api.doc.ProblemResponse;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.core.jackson.ModelResolver;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

/**
 * OpenAPI contract published at {@code /v3/api-docs}, with Swagger UI at
 * {@code /swagger-ui.html}.
 * <p>
 * Every error of the API is a Problem Details body (RFC 9457). The controllers
 * only declare which errors each operation returns and why; this class gives
 * all of them the same body and adds the 503 that any operation can return
 * when Neo4j or Kafka are down, so that it is not repeated on every method.
 */
@Configuration
public class OpenApiConfig {

    public static final String PROBLEM_MEDIA_TYPE = "application/problem+json";

    static final String API_VERSION = "1.0.0";

    static {
        // Named enum schemas, so that a client generator such as
        // openapi-typescript produces one reusable type per enum instead of
        // repeating the values inline in every property that uses it.
        ModelResolver.enumsAsRef = true;
    }

    @Bean
    OpenAPI emergencyManagementOpenApi() {
        return new OpenAPI().info(new Info()
                .title("API de gestión de emergencias de Cantabria")
                .description("""
                        Núcleo de la plataforma de gestión de emergencias: \
                        registro de incidentes y avisos, consulta, \
                        recomendación de recursos según las reglas de \
                        decisión, asignación y liberación de recursos, \
                        cambio de gravedad y cierre. \
                        El sistema recomienda; las decisiones las toma un \
                        operador. Los errores se devuelven en formato \
                        Problem Details (RFC 9457).""")
                .version(API_VERSION));
    }

    @Bean
    OpenApiCustomizer problemDetailsCustomizer() {
        return openApi -> {
            Map<String, Schema> problemSchemas =
                    ModelConverters.getInstance().read(ProblemResponse.class);
            problemSchemas.forEach(openApi.getComponents()::addSchemas);

            openApi.getPaths().values().forEach(path ->
                    path.readOperations().forEach(operation ->
                            documentErrors(operation.getResponses())));
        };
    }

    private static void documentErrors(ApiResponses responses) {
        responses.addApiResponse("503", new ApiResponse()
                .description("Neo4j o Kafka no están disponibles. "
                        + "Se puede reintentar más tarde."));

        // An error declared without a Problem Details body gets the generic
        // one; the 409 of a nearby incident declares its own, with more fields.
        responses.forEach((code, response) -> {
            boolean isError = code.startsWith("4") || code.startsWith("5");
            boolean hasProblemBody = response.getContent() != null
                    && response.getContent().containsKey(PROBLEM_MEDIA_TYPE);

            if (isError && !hasProblemBody) {
                response.setContent(new Content().addMediaType(
                        PROBLEM_MEDIA_TYPE,
                        new MediaType().schema(new Schema<>().$ref(
                                ProblemResponse.SCHEMA_NAME))));
            }
        });
    }
}
