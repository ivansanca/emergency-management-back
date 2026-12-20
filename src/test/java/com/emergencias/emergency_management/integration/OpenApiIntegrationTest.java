package com.emergencias.emergency_management.integration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The OpenAPI contract that the console uses to generate its TypeScript types
 * with openapi-typescript: enums as named schemas, dates as date-time, the
 * generic page resolved and every error as Problem Details.
 * <p>
 * The contract is also written to {@code target/openapi/api-docs.json}, so
 * that the types can be generated after a build without starting the
 * application.
 */
@IntegrationTest
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OpenApiIntegrationTest {

    private static final String PROBLEM = "application/problem+json";

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    private JsonNode contract;

    @BeforeAll
    void downloadContract() throws IOException, InterruptedException {
        HttpResponse<String> response = get("/v3/api-docs");
        assertEquals(200, response.statusCode(), response.body());

        Path file = Path.of("target", "openapi", "api-docs.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, response.body(), StandardCharsets.UTF_8);

        contract = jsonMapper.readTree(response.body());
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode schema(String name) {
        JsonNode schema = contract.path("components").path("schemas").path(name);
        assertFalse(schema.isMissingNode(), "Falta el esquema " + name);
        return schema;
    }

    private JsonNode operation(String path, String method) {
        JsonNode operation = contract.path("paths").path(path).path(method);
        assertFalse(operation.isMissingNode(), "Falta " + method + " " + path);
        return operation;
    }

    private static String ref(JsonNode node) {
        return node.path("$ref").asString();
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asString()));
        return values;
    }

    @Test
    void describesTheApiInSpanish() {
        JsonNode info = contract.get("info");

        assertEquals("API de gestión de emergencias de Cantabria",
                info.get("title").asString());
        assertTrue(info.get("description").asString().contains("Problem Details"));
        assertEquals("1.0.0", info.get("version").asString());
    }

    @Test
    void swaggerUiIsServed() throws Exception {
        assertEquals(200, get("/swagger-ui/index.html").statusCode());
    }

    @Test
    void publishesTheCatalogs() {
        JsonNode incidentTypes = operation("/api/incident-types", "get");
        assertEquals("listIncidentTypes", incidentTypes.get("operationId").asString());

        JsonNode item = incidentTypes.at("/responses/200/content/application~1json/schema/items");
        assertEquals("#/components/schemas/IncidentTypeSummary", ref(item));
        assertEquals("#/components/schemas/SeverityLevel",
                ref(schema("IncidentTypeSummary").at("/properties/levels/items")));

        operation("/api/resource-types", "get");
        assertEquals("boolean",
                schema("ResourceTypeSummary").at("/properties/aerial/type").asString());
    }

    @Test
    void enumsAreNamedSchemas() {
        assertEquals(List.of("ACTIVE", "CLOSED"), strings(schema("IncidentStatus").get("enum")));
        assertEquals(List.of("MANUAL", "FIRMS", "SENSOR"),
                strings(schema("IncidentSource").get("enum")));
        assertEquals("#/components/schemas/IncidentStatus",
                ref(schema("IncidentSummary").at("/properties/status")));
    }

    @Test
    void instantsAreDateTimes() {
        JsonNode properties = schema("IncidentSummary").get("properties");

        for (String field : List.of("occurredAt", "receivedAt", "lastDetectedAt", "closedAt")) {
            assertEquals("date-time", properties.get(field).get("format").asString(), field);
        }
    }

    @Test
    void pageOfIncidentsIsResolved() {
        JsonNode page = operation("/api/incidents", "get")
                .at("/responses/200/content/application~1json/schema");
        JsonNode pageSchema = schema(ref(page).substring("#/components/schemas/".length()));

        assertEquals("#/components/schemas/IncidentSummary",
                ref(pageSchema.at("/properties/items/items")));
        assertTrue(pageSchema.at("/properties/totalElements").has("type"));
    }

    @Test
    void incidentFiltersAreQueryParameters() {
        List<String> names = new ArrayList<>();
        operation("/api/incidents", "get").get("parameters")
                .forEach(parameter -> names.add(parameter.get("name").asString()));

        assertEquals(List.of("status", "type", "source", "zoneCode", "from", "to",
                "sort", "page", "size"), names);
    }

    @Test
    void incidentSortListsItsValues() {
        JsonNode sort = null;
        for (JsonNode parameter : operation("/api/incidents", "get").get("parameters")) {
            if (parameter.get("name").asString().equals("sort")) {
                sort = parameter;
            }
        }

        assertTrue(sort != null && !sort.get("required").asBoolean());
        List<String> values = strings(sort.at("/schema/enum"));
        assertEquals(14, values.size());
        assertTrue(values.containsAll(List.of("severity,asc", "severity,desc",
                "closedAt,asc", "closedAt,desc")));
        assertTrue(values.stream().noneMatch(value -> value.startsWith("source")));
    }

    @Test
    void recommendationIsGroupedByNeed() {
        JsonNode needs = schema("DecisionResponse").at("/properties/needs");

        assertEquals("#/components/schemas/ResourceNeed", ref(needs.get("items")));
        assertTrue(schema("DecisionResponse").get("properties").has("recommendations"));
        assertTrue(schema("DecisionResponse").get("properties").has("shortfalls"));
    }

    @Test
    void recommendationListsTheSurplus() {
        JsonNode surplus = schema("DecisionResponse").at("/properties/surplus");

        assertEquals("#/components/schemas/SurplusResource", ref(surplus.get("items")));
        assertEquals("date-time",
                schema("SurplusResource").at("/properties/assignedAt/format").asString());
    }

    @Test
    void releaseOfAResourceIsDocumented() {
        JsonNode release = operation(
                "/api/incidents/{incidentId}/assignments/{resourceId}/release", "post");

        assertEquals("releaseResource", release.get("operationId").asString());
        assertEquals(List.of("200", "404", "409", "503"), fieldNames(release.get("responses")));
        assertEquals("#/components/schemas/ReleaseResponse",
                ref(release.at("/responses/200/content/application~1json/schema")));
    }

    @Test
    void nearbyIncidentConflictHasItsOwnProblem() {
        JsonNode conflict = operation("/api/incidents", "post").at("/responses/409/content");

        assertEquals("#/components/schemas/NearbyIncidentProblem",
                ref(conflict.get(PROBLEM).get("schema")));
        JsonNode problem = schema("NearbyIncidentProblem").get("properties");
        assertEquals("#/components/schemas/NearbyIncident", ref(problem.get("nearbyIncident")));
        assertTrue(problem.has("reportId"));
        assertTrue(problem.has("detail"));
    }

    @Test
    void nearbyIncidentSaysHowItWasFound() {
        JsonNode nearby = schema("NearbyIncident").get("properties");

        assertEquals("#/components/schemas/NearbyMatch", ref(nearby.get("match")));
        assertEquals(List.of("DISTANCE", "ZONE"), strings(schema("NearbyMatch").get("enum")));
        assertTrue(schema("NearbyMatch").get("description").asString().contains("municipio"));
        assertEquals("string", nearby.at("/zoneName/type").asString());
        assertEquals(List.of("integer", "null"), strings(nearby.at("/distanceMeters/type")));
        assertEquals("int64", nearby.at("/distanceMeters/format").asString());
    }

    @Test
    void eachOperationDocumentsOnlyItsOwnErrors() {
        JsonNode detail = operation("/api/incidents/{incidentId}", "get").get("responses");
        assertEquals(List.of("200", "404", "503"), fieldNames(detail));

        JsonNode zones = operation("/api/zones", "get").get("responses");
        assertEquals(List.of("200", "503"), fieldNames(zones));

        JsonNode detections = operation("/api/incidents/{incidentId}/detections", "post")
                .get("responses");
        assertEquals(List.of("200", "201", "400", "404", "409", "503"), fieldNames(detections));
    }

    @Test
    void everyErrorIsAProblemDetailsBody() {
        contract.get("paths").forEach(path -> path.forEach(operation ->
                operation.get("responses").properties().forEach(response -> {
                    if (response.getKey().startsWith("4") || response.getKey().startsWith("5")) {
                        JsonNode content = response.getValue().get("content");
                        assertEquals(List.of(PROBLEM), fieldNames(content));
                        assertTrue(ref(content.get(PROBLEM).get("schema")).endsWith("Problem"));
                    }
                })));
        assertEquals("integer", schema("Problem").at("/properties/status/type").asString());
        assertTrue(schema("Problem").get("properties").has("detail"));
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>(node.propertyNames());
        names.sort(null);
        return names;
    }
}
