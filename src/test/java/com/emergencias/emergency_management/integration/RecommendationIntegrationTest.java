package com.emergencias.emergency_management.integration;

import com.emergencias.emergency_management.dto.DecisionResponse;
import com.emergencias.emergency_management.dto.ResourceNeed;
import com.emergencias.emergency_management.dto.ResourceRecommendation;
import com.emergencias.emergency_management.dto.ResourceShortfall;
import com.emergencias.emergency_management.repository.ResourceRepository;
import com.emergencias.emergency_management.service.DecisionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.neo4j.core.Neo4jClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the real recommendation queries over the test road network.
 */
@IntegrationTest
class RecommendationIntegrationTest {

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private DecisionService decisionService;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private JsonMapper jsonMapper;

    @Value("${local.server.port}")
    private int port;

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = new TestGraph(neo4jClient);
        graph.reset();
        graph.incident(TestGraph.INCIDENT_ID, 2);
    }

    private Map<String, ResourceRecommendation> recommend() {
        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);
        return response.getRecommendations().stream()
                .collect(Collectors.toMap(
                        ResourceRecommendation::getResourceId,
                        Function.identity()));
    }

    @Test
    void recommendsOnlyReachableAvailableResourcesWithinLimits() {
        assertEquals(
                Set.of(
                        "ENGINE-ORIGIN", "ENGINE-TARGET", "TENDER-PASS", "HELI"),
                recommend().keySet());
    }

    @Test
    void resourceInTheSameZoneIsAtDistanceZero() {
        ResourceRecommendation engine = recommend().get("ENGINE-ORIGIN");

        assertEquals(0.0, engine.getDistanceKm());
        assertEquals(0.0, engine.getTravelTimeMinutes());
        assertEquals(List.of("Origen"), engine.getRoute());
    }

    @Test
    void picksTheFastestRouteEvenIfItHasMoreHops() {
        ResourceRecommendation engine = recommend().get("ENGINE-TARGET");

        assertEquals(20.0, engine.getDistanceKm());
        assertEquals(20.0, engine.getTravelTimeMinutes());
        assertEquals(List.of("Origen", "Paso", "Destino"), engine.getRoute());
    }

    @Test
    void aerialResourceIsDispatchedWithoutRoute() {
        ResourceRecommendation helicopter = recommend().get("HELI");

        assertNull(helicopter.getDistanceKm());
        assertNull(helicopter.getTravelTimeMinutes());
        assertTrue(helicopter.getRoute().isEmpty());
    }

    @Test
    void reportsRequirementsThatCannotBeCovered() {
        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertEquals(1, response.getShortfalls().size());
        ResourceShortfall shortfall = response.getShortfalls().getFirst();
        assertEquals("RURAL_ENGINE", shortfall.getRequirement());
        assertEquals(3, shortfall.getRequested());
        assertEquals(2, shortfall.getFound());
        assertTrue(response.getRuleApplied().startsWith("Regla de prueba"));
    }

    // ---- Resources already assigned to the incident ----

    private void assign(String resourceId, String incidentId) {
        assertTrue(resourceRepository.assignToIncident(resourceId, incidentId)
                .isPresent());
    }

    private static List<String> shortfallsOf(DecisionResponse response) {
        return response.getShortfalls().stream()
                .map(shortfall -> shortfall.getRequirement() + " "
                        + shortfall.getFound() + "/" + shortfall.getRequested())
                .toList();
    }

    @Test
    void partiallyCoveredNeedRecommendsOnlyWhatIsMissing() {
        graph.ruralEngine("ENGINE-EXTRA", "00002");
        assign("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);
        assign("ENGINE-TARGET", TestGraph.INCIDENT_ID);

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertEquals(Set.of("ENGINE-EXTRA", "TENDER-PASS", "HELI"),
                recommend().keySet());
        assertEquals(List.of(), shortfallsOf(response));
        assertTrue(response.getRuleApplied().contains(
                "3 x RURAL_ENGINE (asignados: 2)"));
    }

    @Test
    void coveredNeedsAreNeitherRecommendedNorReported() {
        assign("TENDER-PASS", TestGraph.INCIDENT_ID);
        assign("HELI", TestGraph.INCIDENT_ID);

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertEquals(Set.of("ENGINE-ORIGIN", "ENGINE-TARGET"),
                recommend().keySet());
        // Only the engines are short, as before the assignments.
        assertEquals(List.of("RURAL_ENGINE 2/3"), shortfallsOf(response));
        assertTrue(response.getRuleApplied().endsWith(
                "1 x AERIAL_UNIT (asignados: 1), 3 x RURAL_ENGINE, "
                        + "1 x WATER_TENDER (asignados: 1)"));
    }

    @Test
    void releasedAssignmentDoesNotCount() {
        assign("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);
        graph.release("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertTrue(recommend().containsKey("ENGINE-ORIGIN"));
        assertEquals(List.of("RURAL_ENGINE 2/3"), shortfallsOf(response));
        assertFalse(response.getRuleApplied().contains("asignados:"));
    }

    @Test
    void resourcesAssignedToAnotherIncidentDoNotCount() {
        graph.incident("INC-2", 2);
        assign("ENGINE-ORIGIN", "INC-2");

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        // The engine is busy elsewhere: it is neither recommended nor counted.
        assertFalse(recommend().containsKey("ENGINE-ORIGIN"));
        assertEquals(List.of("RURAL_ENGINE 1/3"), shortfallsOf(response));
        assertFalse(response.getRuleApplied().contains("asignados:"));
    }

    @Test
    void assignedResourceIsNotDiscountedFromTwoNeeds() {
        // ENGINES becomes FOREST_ENGINE/RURAL_ENGINE and a second need asks
        // for one more rural engine, so RURAL_ENGINE is in both.
        graph.allowInTestRule("FOREST_ENGINE", "ENGINES", 3);
        graph.allowInTestRule("RURAL_ENGINE", "RURAL", 1);
        graph.ruralEngine("ENGINE-EXTRA", "00002");
        assign("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertTrue(response.getRuleApplied().contains(
                "3 x FOREST_ENGINE/RURAL_ENGINE (asignados: 1), "
                        + "1 x RURAL_ENGINE,"));
        assertTrue(recommend().keySet().containsAll(
                Set.of("ENGINE-TARGET", "ENGINE-EXTRA")));
        // Counted twice, the assigned engine would also cover RURAL.
        assertEquals(List.of("RURAL_ENGINE 0/1"), shortfallsOf(response));
    }

    @Test
    void incidentWithoutRuleGetsNoRecommendation() {
        graph.incident("INC-NO-RULE", 3);

        DecisionResponse response = decisionService.recommend("INC-NO-RULE");

        assertTrue(response.getRecommendations().isEmpty());
        assertTrue(response.getShortfalls().isEmpty());
        assertTrue(response.getNeeds().isEmpty());
    }

    // ---- Recommendation grouped by need ----

    private Map<String, ResourceNeed> needs() {
        return decisionService.recommend(TestGraph.INCIDENT_ID).getNeeds().stream()
                .collect(Collectors.toMap(
                        ResourceNeed::getLabel, Function.identity()));
    }

    private static List<String> idsOf(ResourceNeed need) {
        return need.getRecommendations().stream()
                .map(ResourceRecommendation::getResourceId)
                .toList();
    }

    @Test
    void everyRecommendedResourceIsInTheNeedItCovers() {
        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);

        assertEquals(List.of("AERIAL_UNIT", "RURAL_ENGINE", "WATER_TENDER"),
                response.getNeeds().stream().map(ResourceNeed::getLabel).toList());
        assertEquals(
                response.getRecommendations().stream()
                        .map(ResourceRecommendation::getResourceId)
                        .sorted().toList(),
                response.getNeeds().stream()
                        .flatMap(need -> idsOf(need).stream())
                        .sorted().toList());
    }

    @Test
    void needWithoutEnoughResourcesKeepsTheOnesFound() {
        ResourceNeed engines = needs().get("RURAL_ENGINE");

        assertEquals(List.of("RURAL_ENGINE"), engines.getResourceTypes());
        assertEquals(3, engines.getQuantity());
        assertEquals(0, engines.getAssigned());
        assertEquals(List.of("ENGINE-ORIGIN", "ENGINE-TARGET"), idsOf(engines));
    }

    @Test
    void needThatNothingCanCoverIsEmptyAndReported() {
        graph.allowInTestRule("COMMAND_UNIT", "COMMAND_UNIT", 1);

        DecisionResponse response =
                decisionService.recommend(TestGraph.INCIDENT_ID);
        ResourceNeed command = response.getNeeds().stream()
                .filter(need -> need.getLabel().equals("COMMAND_UNIT"))
                .findFirst()
                .orElseThrow();

        assertEquals(1, command.getQuantity());
        assertEquals(0, command.getAssigned());
        assertTrue(command.getRecommendations().isEmpty());
        assertTrue(shortfallsOf(response).contains("COMMAND_UNIT 0/1"));
    }

    @Test
    void needCountsTheResourcesAlreadyAssigned() {
        graph.ruralEngine("ENGINE-EXTRA", "00002");
        assign("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);

        ResourceNeed engines = needs().get("RURAL_ENGINE");

        assertEquals(3, engines.getQuantity());
        assertEquals(1, engines.getAssigned());
        // Only the two that are missing, the fastest first.
        assertEquals(List.of("ENGINE-EXTRA", "ENGINE-TARGET"), idsOf(engines));
    }

    @Test
    void coveredNeedHasNoRecommendations() {
        assign("TENDER-PASS", TestGraph.INCIDENT_ID);

        ResourceNeed tender = needs().get("WATER_TENDER");

        assertEquals(1, tender.getQuantity());
        assertEquals(1, tender.getAssigned());
        assertTrue(tender.getRecommendations().isEmpty());
    }

    @Test
    void aerialNeedRecommendsTheAerialResourceWithoutRoute() {
        ResourceNeed aerial = needs().get("AERIAL_UNIT");

        assertEquals(List.of("AERIAL_UNIT"), aerial.getResourceTypes());
        assertEquals(List.of("HELI"), idsOf(aerial));
        assertNull(aerial.getRecommendations().getFirst().getTravelTimeMinutes());
        assertTrue(aerial.getRecommendations().getFirst().getRoute().isEmpty());
    }

    @Test
    void recommendationOverHttpKeepsTheOldFieldsAndAddsTheNeeds() throws Exception {
        assign("ENGINE-ORIGIN", TestGraph.INCIDENT_ID);

        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port
                        + "/api/incidents/" + TestGraph.INCIDENT_ID + "/recommendations"))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(), response.body());
        JsonNode body = jsonMapper.readTree(response.body());
        assertEquals(3, body.get("recommendations").size());
        assertEquals(1, body.get("shortfalls").size());

        JsonNode engines = body.get("needs").get(1);
        assertEquals("RURAL_ENGINE", engines.get("label").asString());
        assertEquals("RURAL_ENGINE", engines.get("resourceTypes").get(0).asString());
        assertEquals(3, engines.get("quantity").asInt());
        assertEquals(1, engines.get("assigned").asInt());
        assertEquals("ENGINE-TARGET",
                engines.get("recommendations").get(0).get("resourceId").asString());
    }

    @Test
    void needWithSeveralTypesListsEachCode() {
        graph.allowInTestRule("FOREST_ENGINE", "ENGINES", 3);

        ResourceNeed engines = needs().get("FOREST_ENGINE/RURAL_ENGINE");

        assertEquals(List.of("FOREST_ENGINE", "RURAL_ENGINE"),
                engines.getResourceTypes());
    }
}
