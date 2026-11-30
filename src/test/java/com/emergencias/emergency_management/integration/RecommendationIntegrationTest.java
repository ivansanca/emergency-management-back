package com.emergencias.emergency_management.integration;

import com.emergencias.emergency_management.dto.DecisionResponse;
import com.emergencias.emergency_management.dto.ResourceRecommendation;
import com.emergencias.emergency_management.dto.ResourceShortfall;
import com.emergencias.emergency_management.repository.ResourceRepository;
import com.emergencias.emergency_management.service.DecisionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;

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
    }
}
