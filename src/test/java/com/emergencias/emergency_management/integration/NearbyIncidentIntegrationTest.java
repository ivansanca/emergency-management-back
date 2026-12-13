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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The question of a possible duplicate when registering a report
 * ({@code POST /api/incidents}): by distance when the report and the
 * incident have a position, and by municipality when one of them has none.
 * <p>
 * The test graph has the municipalities Origen (00001, capital at 43.40,
 * -4.00) and Paso (00002, 43.40, -3.90), among others. Forest fires are
 * grouped within 2 km and 24 hours.
 */
@IntegrationTest
class NearbyIncidentIntegrationTest {

    private static final String ORIGIN = "00001";
    private static final String PASS = "00002";
    private static final Duration REGISTRATION_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration POLL_INTERVAL = Duration.ofMillis(100);

    /** A forest fire reported by municipality, in Origen. */
    private static final String ZONE_REPORT = """
            {"type": "FOREST_FIRE", "severity": 2, "zoneCode": "00001"}
            """;

    /** A forest fire about 1.4 km from the capital of Origen, its nearest one. */
    private static final String POINT_REPORT = """
            {"type": "FOREST_FIRE", "severity": 2, "latitude": 43.41, "longitude": -3.99}
            """;

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private JsonMapper jsonMapper;

    private TestGraph graph;

    @BeforeEach
    void setUp() {
        graph = new TestGraph(neo4jClient);
        graph.reset();
    }

    /**
     * An open incident with one detection, as the consumer registers it: with
     * a position when it was reported with coordinates, without one when it
     * was reported by municipality.
     */
    private void incident(String id, String type, String zoneCode, Double latitude,
                          Double longitude, Duration detectedAgo) {
        Map<String, Object> parameters = new HashMap<>();
        parameters.put("id", id);
        parameters.put("type", type);
        parameters.put("zone", zoneCode);
        parameters.put("latitude", latitude);
        parameters.put("longitude", longitude);
        // Neo4jClient converts a ZonedDateTime, not an Instant, to a datetime.
        parameters.put("observedAt", Instant.now().minus(detectedAgo).atZone(ZoneOffset.UTC));
        neo4jClient.query("""
                MATCH (z:Zone {ineCode: $zone})
                CREATE (i:Incident {id: $id, type: $type, severity: 2,
                                    status: 'ACTIVE', source: 'MANUAL',
                                    latitude: $latitude, longitude: $longitude,
                                    occurredAt: $observedAt, receivedAt: $observedAt,
                                    lastDetectedAt: $observedAt, detectionCount: 1,
                                    notified: true})
                       -[:OCCURRED_IN]->(z)
                CREATE (:Detection {id: $id, latitude: $latitude, longitude: $longitude,
                                    location: point({latitude: $latitude,
                                                     longitude: $longitude}),
                                    observedAt: $observedAt, receivedAt: $observedAt,
                                    source: 'MANUAL'})
                       -[:DETECTION_OF]->(i)
                """).bindAll(parameters).run();
    }

    private void incidentByZone(String id, String zoneCode) {
        incident(id, "FOREST_FIRE", zoneCode, null, null, Duration.ofMinutes(10));
    }

    private void incidentAt(String id, double latitude, double longitude) {
        incident(id, "FOREST_FIRE", ORIGIN, latitude, longitude, Duration.ofMinutes(10));
    }

    private HttpResponse<String> post(String path, String body)
            throws IOException, InterruptedException {

        return client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> report(String body) throws IOException, InterruptedException {
        return post("/api/incidents", body);
    }

    /** The incident of a 409, after checking that it is one. */
    private JsonNode nearbyOf(HttpResponse<String> response) {
        assertEquals(409, response.statusCode(), response.body());
        return jsonMapper.readTree(response.body()).get("nearbyIncident");
    }

    /**
     * Asserts that the report was accepted and waits until the consumer has
     * registered it: otherwise its registration would still be running when
     * the next test resets the graph, and the two transactions can deadlock.
     */
    private void assertAccepted(HttpResponse<String> response) throws InterruptedException {
        assertEquals(202, response.statusCode(), response.body());
        String incidentId = jsonMapper.readTree(response.body()).get("incidentId").asString();
        Instant deadline = Instant.now().plus(REGISTRATION_TIMEOUT);

        while (graph.count("""
                MATCH (i:Incident) WHERE i.id = $id
                   OR EXISTS { (:Detection {id: $id})-[:DETECTION_OF]->(i) }
                RETURN count(i)
                """, Map.of("id", incidentId)) == 0) {
            assertTrue(Instant.now().isBefore(deadline),
                    "report " + incidentId + " was not registered");
            Thread.sleep(POLL_INTERVAL.toMillis());
        }
    }

    @Test
    void reportByMunicipalityIsAskedAboutAnIncidentOfTheSameMunicipality() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);

        HttpResponse<String> response = report(ZONE_REPORT);

        JsonNode nearby = nearbyOf(response);
        assertEquals("ZONE-INC", nearby.get("incidentId").asString());
        assertEquals("ZONE", nearby.get("match").asString());
        assertEquals("Origen", nearby.get("zoneName").asString());
        assertTrue(nearby.get("distanceMeters").isNull());
        assertTrue(jsonMapper.readTree(response.body()).get("detail").asString()
                .contains("abierto en Origen (ZONE-INC, 1 detección) "
                        + "y no se puede medir la distancia"));
    }

    @Test
    void reportByMunicipalityIsAskedAboutALocatedIncidentOfTheSameMunicipality()
            throws Exception {
        incidentAt("POINT-INC", 43.40, -4.00);

        JsonNode nearby = nearbyOf(report(ZONE_REPORT));

        assertEquals("POINT-INC", nearby.get("incidentId").asString());
        assertEquals("ZONE", nearby.get("match").asString());
        assertTrue(nearby.get("distanceMeters").isNull());
    }

    @Test
    void reportWithCoordinatesIsAskedAboutAnIncidentWithoutPositionOfItsMunicipality()
            throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);

        JsonNode nearby = nearbyOf(report(POINT_REPORT));

        assertEquals("ZONE-INC", nearby.get("incidentId").asString());
        assertEquals("ZONE", nearby.get("match").asString());
        assertTrue(nearby.get("distanceMeters").isNull());
    }

    @Test
    void reportWithCoordinatesIsAskedByDistanceFirst() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);
        incident("POINT-INC", "FOREST_FIRE", ORIGIN, 43.40, -4.00, Duration.ofHours(5));

        JsonNode nearby = nearbyOf(report(POINT_REPORT));

        assertEquals("POINT-INC", nearby.get("incidentId").asString());
        assertEquals("DISTANCE", nearby.get("match").asString());
        assertEquals("Origen", nearby.get("zoneName").asString());
        long distance = nearby.get("distanceMeters").asLong();
        assertTrue(distance > 1300 && distance < 1500, "distance " + distance);
    }

    @Test
    void theMostRecentlyDetectedIncidentOfTheMunicipalityIsTheOneAsked() throws Exception {
        incident("OLDER", "FOREST_FIRE", ORIGIN, null, null, Duration.ofHours(3));
        incident("NEWER", "FOREST_FIRE", ORIGIN, null, null, Duration.ofMinutes(5));

        assertEquals("NEWER", nearbyOf(report(ZONE_REPORT)).get("incidentId").asString());
    }

    @Test
    void reportWithCoordinatesFarFromALocatedIncidentOfItsMunicipalityIsNotAsked()
            throws Exception {
        // Both have a position and they are about 4 km apart: another fire.
        incidentAt("POINT-INC", 43.40, -4.00);

        assertAccepted(report("""
                {"type": "FOREST_FIRE", "severity": 2, "latitude": 43.43, "longitude": -3.97}
                """));
    }

    @Test
    void incidentOfAnotherTypeIsNotAsked() throws Exception {
        incident("STRUCTURE", "STRUCTURE_FIRE", ORIGIN, null, null, Duration.ofMinutes(10));

        assertAccepted(report(ZONE_REPORT));
    }

    @Test
    void incidentOfAnotherMunicipalityIsNotAsked() throws Exception {
        incidentByZone("PASS-INC", PASS);

        assertAccepted(report(ZONE_REPORT));
    }

    @Test
    void closedIncidentIsNotAsked() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);
        graph.run("MATCH (i:Incident {id: 'ZONE-INC'}) SET i.status = 'CLOSED'");

        assertAccepted(report(ZONE_REPORT));
    }

    @Test
    void incidentDetectedOutsideTheGroupingWindowIsNotAsked() throws Exception {
        incident("OLD-INC", "FOREST_FIRE", ORIGIN, null, null, Duration.ofHours(30));

        assertAccepted(report(ZONE_REPORT));
    }

    @Test
    void confirmedReportIsNotAsked() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);

        assertAccepted(post("/api/incidents?confirmNew=true", ZONE_REPORT));
    }

    @Test
    void reportSentAgainAfterItWasRegisteredIsNotAskedAboutItsOwnIncident() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);

        assertAccepted(report("""
                {"id": "ZONE-INC", "type": "FOREST_FIRE", "severity": 2, "zoneCode": "00001"}
                """));
    }

    @Test
    void unknownMunicipalityIsRejectedBeforePublishingEvenWhenConfirmed() throws Exception {
        String body = """
                {"id": "UNKNOWN-ZONE", "type": "FOREST_FIRE", "severity": 2,
                 "zoneCode": "99999"}
                """;

        for (String path : new String[] {"/api/incidents", "/api/incidents?confirmNew=true"}) {
            HttpResponse<String> response = post(path, body);

            assertEquals(400, response.statusCode(), response.body());
            assertTrue(response.headers().firstValue("Content-Type").orElse("")
                    .startsWith("application/problem+json"));
            assertEquals("Ubicación desconocida: no existe el municipio 99999",
                    jsonMapper.readTree(response.body()).get("detail").asString());
        }
        assertEquals(0, graph.count("MATCH (i:Incident {id: 'UNKNOWN-ZONE'}) RETURN count(i)",
                Map.of()));
    }

    @Test
    void reportAddedWithoutCoordinatesIsStoredAsADetectionWithoutLocation() throws Exception {
        incidentByZone("ZONE-INC", ORIGIN);

        HttpResponse<String> response = post("/api/incidents/ZONE-INC/detections",
                """
                {"id": "REPORT-NO-POSITION"}
                """);

        assertEquals(201, response.statusCode(), response.body());
        assertEquals(2, jsonMapper.readTree(response.body()).get("detectionCount").asLong());
        assertEquals(1, graph.count("""
                MATCH (d:Detection {id: 'REPORT-NO-POSITION', source: 'MANUAL'})
                      -[:DETECTION_OF]->(:Incident {id: 'ZONE-INC'})
                WHERE d.location IS NULL AND d.latitude IS NULL AND d.longitude IS NULL
                  AND d.observedAt IS NOT NULL
                RETURN count(d)
                """, Map.of()));
    }
}
