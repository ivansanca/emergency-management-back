package com.emergencias.emergency_management.integration;

import com.emergencias.emergency_management.dto.SeverityChangeResponse;
import com.emergencias.emergency_management.exception.ConflictException;
import com.emergencias.emergency_management.exception.InvalidIncidentEventException;
import com.emergencias.emergency_management.exception.NotFoundException;
import com.emergencias.emergency_management.messaging.config.KafkaTopics;
import com.emergencias.emergency_management.repository.ResourceRepository;
import com.emergencias.emergency_management.service.IncidentLifecycleService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.testcontainers.kafka.KafkaContainer;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Changing the severity of an incident against the real graph and Kafka: the
 * rule and the recommendation follow the new severity, the recommendation is
 * published once per change, and a change that races a close never leaves the
 * incident in a state that contradicts the answers.
 * <p>
 * Every test uses its own incident id, because the records of
 * {@code incident-recommendation} outlive the graph resets.
 */
@IntegrationTest
class SeverityChangeIntegrationTest {

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private IncidentLifecycleService incidentLifecycleService;

    @Autowired
    private ResourceRepository resourceRepository;

    @Autowired
    private KafkaContainer kafka;

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = new TestGraph(neo4jClient);
        graph.reset();
        graph.severeRule();
    }

    private long severity(String incidentId) {
        return graph.count("MATCH (i:Incident {id: $id}) RETURN i.severity",
                Map.of("id", incidentId));
    }

    @Test
    void raisingTheSeverityChangesTheRuleAndTheRecommendation() {
        String id = "INC-SEV-RAISE";
        graph.incident(id, 2);
        // Assigned while the rule asks for 1 tender; the severe one asks for 2.
        assertTrue(resourceRepository.assignToIncident("TENDER-PASS", id).isPresent());

        try (TopicReader reader = new TopicReader(
                kafka.getBootstrapServers(), KafkaTopics.INCIDENT_RECOMMENDATION)) {

            SeverityChangeResponse response = incidentLifecycleService.changeSeverity(id, 3);

            assertTrue(response.isChanged());
            assertEquals(2, response.getPreviousSeverity());
            assertEquals(3, response.getIncident().severity());
            assertEquals(3, severity(id));
            assertTrue(response.getRecommendation().getRuleApplied().startsWith("Regla grave"));
            assertTrue(response.getRecommendation().getRuleApplied()
                    .contains("2 x WATER_TENDER (asignados: 1)"));
            // Only what is missing: the fastest engine; the second tender does not exist.
            assertEquals("ENGINE-ORIGIN",
                    response.getRecommendation().getRecommendations().getFirst().getResourceId());
            assertEquals(1, response.getRecommendation().getRecommendations().size());
            assertEquals(1, response.getRecommendation().getShortfalls().getFirst().getRequested());

            ConsumerRecord<String, String> published =
                    reader.awaitFirst(KafkaTopics.INCIDENT_RECOMMENDATION, id);
            assertTrue(published.value().contains("\"eventType\":\"INCIDENT_RECOMMENDATION\""));
            assertTrue(published.value().contains("\"severity\":3"));
            assertTrue(published.value().contains("Regla grave"));
        }
    }

    @Test
    void sameSeverityPublishesNothing() {
        String id = "INC-SEV-SAME";
        graph.incident(id, 2);

        try (TopicReader reader = new TopicReader(
                kafka.getBootstrapServers(), KafkaTopics.INCIDENT_RECOMMENDATION)) {

            SeverityChangeResponse unchanged = incidentLifecycleService.changeSeverity(id, 2);
            assertFalse(unchanged.isChanged());
            assertTrue(unchanged.getRecommendation().getRuleApplied().startsWith("Regla de prueba"));

            // A real change afterwards goes to the same partition (same key),
            // so once it has arrived anything published before would have too.
            incidentLifecycleService.changeSeverity(id, 3);
            reader.awaitFirst(KafkaTopics.INCIDENT_RECOMMENDATION, id);

            assertEquals(1, reader.recordsFor(KafkaTopics.INCIDENT_RECOMMENDATION, id).size());
            assertTrue(reader.recordsFor(KafkaTopics.INCIDENT_RECOMMENDATION, id)
                    .getFirst().value().contains("\"severity\":3"));
        }
    }

    @Test
    void severityWithoutARuleIsRejectedAndNothingChanges() {
        String id = "INC-SEV-NO-RULE";
        graph.incident(id, 2);

        InvalidIncidentEventException exception = assertThrows(InvalidIncidentEventException.class,
                () -> incidentLifecycleService.changeSeverity(id, 4));

        assertEquals("No hay ninguna regla activa para FOREST_FIRE con gravedad 4", exception.getMessage());
        assertEquals(2, severity(id));
    }

    @Test
    void closedIncidentKeepsItsSeverity() {
        String id = "INC-SEV-CLOSED";
        graph.incident(id, 2);
        incidentLifecycleService.close(id);

        assertThrows(ConflictException.class, () -> incidentLifecycleService.changeSeverity(id, 3));
        assertEquals(2, severity(id));
    }

    @Test
    void unknownIncidentIsNotFound() {
        assertThrows(NotFoundException.class,
                () -> incidentLifecycleService.changeSeverity("INC-SEV-MISSING", 3));
    }

    /**
     * A change and a close of the same incident at the same moment, many
     * times. The close always succeeds; the change either succeeded before it
     * (and the closed incident keeps the new severity) or saw it closed and
     * changed nothing. Repeated so that, without the lock, the race would show.
     */
    @Test
    void changeAndCloseAtTheSameTimeLeaveACoherentIncident() throws Exception {
        int rounds = 10;
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < rounds; round++) {
                String id = "INC-SEV-RACE-" + round;
                graph.incident(id, 2);
                CountDownLatch start = new CountDownLatch(1);

                Future<SeverityChangeResponse> change = executor.submit(() -> {
                    start.await();
                    return incidentLifecycleService.changeSeverity(id, 3);
                });
                Future<?> close = executor.submit(() -> {
                    start.await();
                    return incidentLifecycleService.close(id);
                });
                start.countDown();

                close.get();
                boolean changed;
                try {
                    changed = change.get().isChanged();
                } catch (ExecutionException exception) {
                    assertInstanceOf(ConflictException.class, exception.getCause(), "round " + round);
                    changed = false;
                }

                assertTrue(graph.flag("MATCH (i:Incident {id: $id}) RETURN i.status = 'CLOSED'",
                        Map.of("id", id)), "round " + round);
                assertEquals(changed ? 3 : 2, severity(id), "round " + round);
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
