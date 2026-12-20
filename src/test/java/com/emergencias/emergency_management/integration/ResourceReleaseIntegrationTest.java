package com.emergencias.emergency_management.integration;

import com.emergencias.emergency_management.dto.CloseIncidentResponse;
import com.emergencias.emergency_management.dto.DecisionResponse;
import com.emergencias.emergency_management.dto.ReleaseResponse;
import com.emergencias.emergency_management.dto.ResourceRecommendation;
import com.emergencias.emergency_management.dto.SurplusResource;
import com.emergencias.emergency_management.exception.ConflictException;
import com.emergencias.emergency_management.messaging.config.KafkaTopics;
import com.emergencias.emergency_management.repository.ResourceRepository;
import com.emergencias.emergency_management.service.DecisionService;
import com.emergencias.emergency_management.service.IncidentLifecycleService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Surplus resources and the release of a single resource against the real
 * graph and Kafka: the release keeps the assignment as history, frees the
 * resource for another incident, is published to {@code resource-released}
 * and changes the recommendation; a release that races a close never
 * releases the resource twice.
 * <p>
 * Every test uses its own incident id, because the records of the topics
 * outlive the graph resets.
 */
@IntegrationTest
class ResourceReleaseIntegrationTest {

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private IncidentLifecycleService incidentLifecycleService;

    @Autowired
    private DecisionService decisionService;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private KafkaContainer kafka;

    @Autowired
    private JsonMapper jsonMapper;

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = new TestGraph(neo4jClient);
        graph.reset();
    }

    private boolean available(String resourceId) {
        return graph.flag("MATCH (r:Resource {id: $id}) RETURN r.available",
                Map.of("id", resourceId));
    }

    private long assignments(String resourceId, String incidentId, String condition) {
        // A text block drops trailing spaces, so the condition is joined with one.
        return graph.count("""
                MATCH (:Resource {id: $resourceId})-[a:ASSIGNED_TO]->(:Incident {id: $incidentId})
                WHERE\s""" + condition + " RETURN count(a)",
                Map.of("resourceId", resourceId, "incidentId", incidentId));
    }

    private static List<String> recommendedIds(DecisionResponse decision) {
        return decision.getRecommendations().stream()
                .map(ResourceRecommendation::getResourceId)
                .toList();
    }

    private static List<String> surplusIds(DecisionResponse decision) {
        return decision.getSurplus().stream()
                .map(SurplusResource::resourceId)
                .toList();
    }

    @Test
    void releasedResourceIsAvailableKeepsItsHistoryAndIsPublished() {
        String id = "INC-REL-FREE";
        graph.incident(id, 2);
        graph.incident("INC-REL-OTHER", 2);
        incidentLifecycleService.assign(id, "ENGINE-ORIGIN");

        try (TopicReader reader = new TopicReader(
                kafka.getBootstrapServers(), KafkaTopics.RESOURCE_RELEASED)) {

            ReleaseResponse release = incidentLifecycleService.release(id, "ENGINE-ORIGIN");

            assertEquals("RURAL_ENGINE", release.getResourceType());
            assertNotNull(release.getAssignedAt());
            assertTrue(release.getReleasedAt().isAfter(release.getAssignedAt()));
            assertTrue(available("ENGINE-ORIGIN"));
            // The relationship is kept, with its release time, as history.
            assertEquals(1, assignments("ENGINE-ORIGIN", id, "a.releasedAt IS NOT NULL"));
            assertEquals(0, assignments("ENGINE-ORIGIN", id, "a.releasedAt IS NULL"));
            assertEquals(List.of(), resourceRepository.findAssignedToIncident(id));

            // Free again, so another incident can have it.
            incidentLifecycleService.assign("INC-REL-OTHER", "ENGINE-ORIGIN");
            assertEquals(1, resourceRepository.findAssignedToIncident("INC-REL-OTHER").size());

            ConsumerRecord<String, String> published =
                    reader.awaitFirst(KafkaTopics.RESOURCE_RELEASED, id);
            JsonNode message = jsonMapper.readTree(published.value());
            assertEquals("RESOURCE_RELEASED", message.get("eventType").asString());
            assertEquals(1, message.get("schemaVersion").asInt());
            assertEquals(id, message.get("incidentId").asString());
            assertEquals("ENGINE-ORIGIN", message.at("/payload/resourceId").asString());
            assertEquals("RURAL_ENGINE", message.at("/payload/resourceType").asString());
            assertTrue(message.at("/payload/releasedAt").isString());
        }
    }

    @Test
    void releasingAResourceThatCoveredANeedRecommendsAnother() {
        String id = "INC-REL-REPLACE";
        graph.incident(id, 2);
        graph.ruralEngine("ENGINE-PASS-2", "00002");
        // The three engines the rule asks for; the one behind the closed road
        // was assigned anyway, the assignment does not check the route.
        incidentLifecycleService.assign(id, "ENGINE-ORIGIN");
        incidentLifecycleService.assign(id, "ENGINE-TARGET");
        incidentLifecycleService.assign(id, "ENGINE-CUT");
        assertTrue(recommendedIds(decisionService.recommend(id)).stream()
                .noneMatch(resourceId -> resourceId.startsWith("ENGINE")));

        ReleaseResponse release = incidentLifecycleService.release(id, "ENGINE-TARGET");

        // The engine of Paso (10 min) is faster than the released one (20 min).
        List<String> recommended = recommendedIds(release.getRecommendation());
        assertTrue(recommended.contains("ENGINE-PASS-2"), recommended.toString());
        assertFalse(recommended.contains("ENGINE-TARGET"), recommended.toString());
        assertTrue(release.getRecommendation().getRuleApplied()
                .contains("3 x RURAL_ENGINE (asignados: 2)"));
    }

    @Test
    void releasingTheSurplusLeavesTheRuleCovered() {
        String id = "INC-REL-SURPLUS";
        graph.incident(id, 2);
        graph.ruralEngine("ENGINE-PASS-2", "00002");
        for (String engine : List.of("ENGINE-ORIGIN", "ENGINE-TARGET", "ENGINE-CUT", "ENGINE-PASS-2")) {
            incidentLifecycleService.assign(id, engine);
        }

        DecisionResponse before = decisionService.recommend(id);
        assertEquals(List.of("ENGINE-PASS-2"), surplusIds(before));
        assertEquals("RURAL_ENGINE", before.getSurplus().getFirst().resourceType());
        assertNotNull(before.getSurplus().getFirst().assignedAt());

        ReleaseResponse release = incidentLifecycleService.release(id, "ENGINE-PASS-2");

        assertEquals(List.of(), release.getRecommendation().getSurplus());
        assertTrue(release.getRecommendation().getRuleApplied()
                .contains("3 x RURAL_ENGINE (asignados: 3)"));
    }

    @Test
    void surplusIsPublishedWithTheRecommendationOfASeverityChange() {
        String id = "INC-REL-SEVERITY";
        graph.incident(id, 2);
        graph.severeRule();
        incidentLifecycleService.assign(id, "HELI");

        try (TopicReader reader = new TopicReader(
                kafka.getBootstrapServers(), KafkaTopics.INCIDENT_RECOMMENDATION)) {

            // The severe rule has no aerial unit, so the helicopter is left over.
            DecisionResponse recommendation =
                    incidentLifecycleService.changeSeverity(id, 3).getRecommendation();
            assertEquals(List.of("HELI"), surplusIds(recommendation));

            JsonNode message = jsonMapper.readTree(
                    reader.awaitFirst(KafkaTopics.INCIDENT_RECOMMENDATION, id).value());
            assertEquals(1, message.get("schemaVersion").asInt());
            assertEquals("HELI", message.at("/payload/surplus/0/resourceId").asString());
            assertEquals("AERIAL_UNIT", message.at("/payload/surplus/0/resourceType").asString());
            assertTrue(message.at("/payload/surplus/0/assignedAt").isString());
        }
    }

    @Test
    void secondReleaseOfTheSameResourceIsAConflict() {
        String id = "INC-REL-TWICE";
        graph.incident(id, 2);
        incidentLifecycleService.assign(id, "ENGINE-ORIGIN");
        incidentLifecycleService.release(id, "ENGINE-ORIGIN");

        ConflictException exception = assertThrows(ConflictException.class,
                () -> incidentLifecycleService.release(id, "ENGINE-ORIGIN"));

        assertEquals("El recurso ENGINE-ORIGIN no está asignado al incidente " + id,
                exception.getMessage());
        assertEquals(1, assignments("ENGINE-ORIGIN", id, "true"));
    }

    /**
     * A release and a close of the same incident at the same moment, many
     * times. The close always succeeds; the resource ends available with a
     * single release time, and the close counts it only if the release had
     * not already freed it. Repeated so that, without the locks, the race
     * would show.
     */
    @Test
    void releaseAndCloseAtTheSameTimeReleaseTheResourceOnce() throws Exception {
        int rounds = 10;
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < rounds; round++) {
                String id = "INC-REL-RACE-" + round;
                graph.incident(id, 2);
                incidentLifecycleService.assign(id, "ENGINE-ORIGIN");
                CountDownLatch start = new CountDownLatch(1);

                Future<ReleaseResponse> release = executor.submit(() -> {
                    start.await();
                    return incidentLifecycleService.release(id, "ENGINE-ORIGIN");
                });
                Future<CloseIncidentResponse> close = executor.submit(() -> {
                    start.await();
                    return incidentLifecycleService.close(id);
                });
                start.countDown();

                long releasedByClose = close.get().getReleasedResources();
                boolean released;
                try {
                    release.get();
                    released = true;
                } catch (ExecutionException exception) {
                    assertInstanceOf(ConflictException.class, exception.getCause(), "round " + round);
                    released = false;
                }

                assertEquals(released ? 0 : 1, releasedByClose, "round " + round);
                assertTrue(available("ENGINE-ORIGIN"), "round " + round);
                assertEquals(1, assignments("ENGINE-ORIGIN", id, "a.releasedAt IS NOT NULL"),
                        "round " + round);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
