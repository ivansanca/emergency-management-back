package com.emergencias.emergency_management.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.neo4j.core.Neo4jClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The catalogs over HTTP, against the test graph with these additions:
 * <ul>
 *   <li>structure fires, with a rule that covers levels 1 and 2, a rule of
 *   higher priority for level 2 and an inactive rule for level 3;</li>
 *   <li>floods, whose only rule is inactive;</li>
 *   <li>a resource type without a Spanish name.</li>
 * </ul>
 */
@IntegrationTest
class CatalogIntegrationTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        TestGraph graph = new TestGraph(neo4jClient);
        graph.reset();
        graph.run("""
                CREATE (structure:IncidentType {code: 'STRUCTURE_FIRE',
                    name: 'Incendio estructural', scale: 'Nivel'})
                CREATE (low:DecisionRule {id: 'RULE-STRUCTURE-LOW',
                    name: 'Estructural leve', description: 'Niveles 1 y 2.',
                    incidentType: 'STRUCTURE_FIRE', minSeverity: 1,
                    maxSeverity: 2, priority: 100, active: true})
                CREATE (low)-[:APPLIES_TO]->(structure)
                CREATE (override:DecisionRule {id: 'RULE-STRUCTURE-L2',
                    name: 'Estructural nivel 2', description: 'Solo el nivel 2.',
                    incidentType: 'STRUCTURE_FIRE', minSeverity: 2,
                    maxSeverity: 2, priority: 200, active: true})
                CREATE (override)-[:APPLIES_TO]->(structure)
                CREATE (inactive:DecisionRule {id: 'RULE-STRUCTURE-L3',
                    name: 'Estructural nivel 3', description: 'Desactivada.',
                    incidentType: 'STRUCTURE_FIRE', minSeverity: 3,
                    maxSeverity: 3, priority: 100, active: false})
                CREATE (inactive)-[:APPLIES_TO]->(structure)

                CREATE (flood:IncidentType {code: 'FLOOD', name: 'Inundación',
                    scale: 'Nivel'})
                CREATE (floodRule:DecisionRule {id: 'RULE-FLOOD',
                    name: 'Inundación', incidentType: 'FLOOD', minSeverity: 1,
                    maxSeverity: 1, priority: 100, active: false})
                CREATE (floodRule)-[:APPLIES_TO]->(flood)

                CREATE (:ResourceType {name: 'NEW_TYPE'})
                """);
    }

    private JsonNode getJson(String path) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return jsonMapper.readTree(response.body());
    }

    private static List<String> values(JsonNode array, String field) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(
                node.get(field).isNull() ? null : node.get(field).asString()));
        return values;
    }

    @Test
    void incidentTypesWithActiveRulesAreListedByName() throws Exception {
        JsonNode types = getJson("/api/incident-types");

        // Floods have no active rule.
        assertEquals(List.of("STRUCTURE_FIRE", "FOREST_FIRE"), values(types, "code"));
        assertEquals(List.of("Incendio estructural", "Incendio forestal"),
                values(types, "name"));
        assertEquals(List.of("Nivel", "IGP"), values(types, "scale"));
    }

    @Test
    void eachLevelComesWithTheRuleThatAppliesToIt() throws Exception {
        JsonNode forest = getJson("/api/incident-types").get(1);

        JsonNode level = forest.get("levels").get(0);
        assertEquals(1, forest.get("levels").size());
        assertEquals(2, level.get("severity").asInt());
        assertEquals("Regla de prueba", level.get("ruleName").asString());
        assertEquals("Regla de prueba.", level.get("description").asString());
    }

    @Test
    void ruleCoveringSeveralLevelsGivesOneLevelEachAndPriorityWins() throws Exception {
        JsonNode levels = getJson("/api/incident-types").get(0).get("levels");

        // Level 3 only has an inactive rule; level 2 has two active rules.
        assertEquals(List.of("1", "2"), values(levels, "severity"));
        assertEquals(List.of("Estructural leve", "Estructural nivel 2"),
                values(levels, "ruleName"));
        assertEquals(List.of("Niveles 1 y 2.", "Solo el nivel 2."),
                values(levels, "description"));
    }

    @Test
    void resourceTypesAreListedBySpanishNameWithTheAerialFlag() throws Exception {
        JsonNode types = getJson("/api/resource-types");

        assertEquals(List.of("WATER_TENDER", "RURAL_ENGINE", "AERIAL_UNIT", "NEW_TYPE"),
                values(types, "code"));
        assertEquals(Arrays.asList("Autobomba nodriza", "Autobomba rural", "Medio aéreo", null),
                values(types, "name"));
        assertFalse(types.get(0).get("aerial").asBoolean());
        assertTrue(types.get(2).get("aerial").asBoolean());
        assertFalse(types.get(3).get("aerial").asBoolean());
    }
}
