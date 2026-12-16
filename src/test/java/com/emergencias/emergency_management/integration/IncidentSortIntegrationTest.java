package com.emergencias.emergency_management.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The order of the incident list over HTTP. Six incidents, each with its own
 * latest detection, so that every tie has one answer:
 * <pre>
 *  id   type            sev  status  municipality   detections assigned last   closed
 *  S-1  FOREST_FIRE     0    ACTIVE  Valdáliga      1          0        10:00
 *  S-2  STRUCTURE_FIRE  1    ACTIVE  Valderredible  3          2        12:00
 *  S-3  FOREST_FIRE     3    CLOSED  Peñarrubia     2          0 (1 released) 09:00  13:00
 *  S-4  STRUCTURE_FIRE  4    CLOSED  Penagos        5          0        08:00  11:00
 *  S-5  STRUCTURE_FIRE  3    ACTIVE  Pesaguero      4          1        11:00
 *  S-6  FLOOD           2    ACTIVE  (none)         0          0        07:00
 * </pre>
 * The forest fire levels are 0 to 3, from an active rule of 0 to 3 that
 * overlaps the test rule of 2. The structure fire levels are 1 to 4: from 1
 * to 2 and from 3 to 9, which is cut at 4; an inactive rule of 0 and a rule
 * without severities do not count. Floods have no rules. So IGP 0 ties with
 * level 1, IGP 3 with level 4, level 3 goes in between and the flood has no
 * position.
 */
@IntegrationTest
class IncidentSortIntegrationTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        new TestGraph(neo4jClient).reset();
        neo4jClient.query("""
                MATCH (forest:IncidentType {code: 'FOREST_FIRE'})
                CREATE (structure:IncidentType {code: 'STRUCTURE_FIRE',
                    name: 'Incendio estructural', scale: 'Nivel'})
                CREATE (:DecisionRule {id: 'RULE-SORT-F', incidentType: 'FOREST_FIRE',
                    minSeverity: 0, maxSeverity: 3, priority: 100, active: true})
                    -[:APPLIES_TO]->(forest)
                CREATE (:DecisionRule {id: 'RULE-SORT-BROKEN', incidentType: 'FOREST_FIRE',
                    priority: 100, active: true})-[:APPLIES_TO]->(forest)
                CREATE (:DecisionRule {id: 'RULE-SORT-S12', incidentType: 'STRUCTURE_FIRE',
                    minSeverity: 1, maxSeverity: 2, priority: 100, active: true})
                    -[:APPLIES_TO]->(structure)
                CREATE (:DecisionRule {id: 'RULE-SORT-S39', incidentType: 'STRUCTURE_FIRE',
                    minSeverity: 3, maxSeverity: 9, priority: 100, active: true})
                    -[:APPLIES_TO]->(structure)
                CREATE (:DecisionRule {id: 'RULE-SORT-S0', incidentType: 'STRUCTURE_FIRE',
                    minSeverity: 0, maxSeverity: 0, priority: 100, active: false})
                    -[:APPLIES_TO]->(structure)

                CREATE (valdaliga:Zone {ineCode: '10001', name: 'Valdáliga'})
                CREATE (valderredible:Zone {ineCode: '10002', name: 'Valderredible'})
                CREATE (penarrubia:Zone {ineCode: '10003', name: 'Peñarrubia'})
                CREATE (penagos:Zone {ineCode: '10004', name: 'Penagos'})
                CREATE (pesaguero:Zone {ineCode: '10005', name: 'Pesaguero'})

                CREATE (:Incident {id: 'S-1', type: 'FOREST_FIRE', severity: 0,
                    status: 'ACTIVE', source: 'FIRMS',
                    occurredAt: datetime('2026-03-21T01:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T10:00:00Z'),
                    detectionCount: 1})-[:OCCURRED_IN]->(valdaliga)
                CREATE (s2:Incident {id: 'S-2', type: 'STRUCTURE_FIRE', severity: 1,
                    status: 'ACTIVE', source: 'MANUAL',
                    occurredAt: datetime('2026-03-21T02:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T12:00:00Z'),
                    detectionCount: 3})-[:OCCURRED_IN]->(valderredible)
                CREATE (s3:Incident {id: 'S-3', type: 'FOREST_FIRE', severity: 3,
                    status: 'CLOSED', source: 'SENSOR',
                    occurredAt: datetime('2026-03-21T03:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T09:00:00Z'),
                    closedAt: datetime('2026-03-21T13:00:00Z'),
                    detectionCount: 2})-[:OCCURRED_IN]->(penarrubia)
                CREATE (:Incident {id: 'S-4', type: 'STRUCTURE_FIRE', severity: 4,
                    status: 'CLOSED', source: 'MANUAL',
                    occurredAt: datetime('2026-03-21T04:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T08:00:00Z'),
                    closedAt: datetime('2026-03-21T11:00:00Z'),
                    detectionCount: 5})-[:OCCURRED_IN]->(penagos)
                CREATE (s5:Incident {id: 'S-5', type: 'STRUCTURE_FIRE', severity: 3,
                    status: 'ACTIVE', source: 'MANUAL',
                    occurredAt: datetime('2026-03-21T05:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T11:00:00Z'),
                    detectionCount: 4})-[:OCCURRED_IN]->(pesaguero)
                CREATE (:Incident {id: 'S-6', type: 'FLOOD', severity: 2,
                    status: 'ACTIVE', source: 'SENSOR',
                    occurredAt: datetime('2026-03-21T06:00:00Z'),
                    lastDetectedAt: datetime('2026-03-21T07:00:00Z'),
                    detectionCount: 0})

                CREATE (:Resource {id: 'R-1'})-[:ASSIGNED_TO
                    {assignedAt: datetime('2026-03-21T12:00:00Z')}]->(s2)
                CREATE (:Resource {id: 'R-2'})-[:ASSIGNED_TO
                    {assignedAt: datetime('2026-03-21T12:00:00Z')}]->(s2)
                CREATE (:Resource {id: 'R-3'})-[:ASSIGNED_TO
                    {assignedAt: datetime('2026-03-21T11:00:00Z')}]->(s5)
                CREATE (:Resource {id: 'R-4'})-[:ASSIGNED_TO
                    {assignedAt: datetime('2026-03-21T09:00:00Z'),
                     releasedAt: datetime('2026-03-21T13:00:00Z')}]->(s3)
                """).run();
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return client.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode page(String query) throws IOException, InterruptedException {
        HttpResponse<String> response = get("/api/incidents?" + query);
        assertEquals(200, response.statusCode(), response.body());
        return jsonMapper.readTree(response.body());
    }

    private List<String> ids(String query) throws IOException, InterruptedException {
        List<String> ids = new ArrayList<>();
        page(query).get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = ';', value = {
            // IGP 0 ties with level 1 and IGP 3 with level 4; the flood has no position.
            "severity,asc;           S-2 S-1 S-5 S-3 S-4 S-6",
            "severity,desc;          S-3 S-4 S-5 S-2 S-1 S-6",
            // Without case nor accents, and ñ after n: Penagos, Peñarrubia, Pesaguero.
            "zoneName,asc;           S-4 S-3 S-5 S-1 S-2 S-6",
            "zoneName,desc;          S-2 S-1 S-5 S-3 S-4 S-6",
            "status,asc;             S-2 S-5 S-1 S-6 S-3 S-4",
            "status,desc;            S-3 S-4 S-2 S-5 S-1 S-6",
            "detectionCount,asc;     S-6 S-1 S-3 S-2 S-5 S-4",
            "detectionCount,desc;    S-4 S-5 S-2 S-3 S-1 S-6",
            // The released resource of S-3 does not count.
            "assignedResources,asc;  S-1 S-3 S-4 S-6 S-5 S-2",
            "assignedResources,desc; S-2 S-5 S-1 S-3 S-4 S-6",
            "lastDetectedAt,asc;     S-6 S-4 S-3 S-1 S-5 S-2",
            "lastDetectedAt,desc;    S-2 S-5 S-1 S-3 S-4 S-6",
            // The open ones have no closing time: last in both directions.
            "closedAt,asc;           S-4 S-3 S-2 S-5 S-1 S-6",
            "closedAt,desc;          S-3 S-4 S-2 S-5 S-1 S-6"})
    void eachFieldSortsInBothDirections(String sort, String expected) throws Exception {
        assertEquals(Arrays.asList(expected.trim().split(" +")), ids("sort=" + sort));
    }

    @Test
    void withoutSortTheLatestDetectionGoesFirst() throws Exception {
        assertEquals(List.of("S-2", "S-5", "S-1", "S-3", "S-4", "S-6"), ids("page=0"));
    }

    @Test
    void aSeverityOutsideTheScaleTakesItsNearestEnd() throws Exception {
        // IGP 4 does not exist: it goes with the highest level. Level 0 neither: the lowest.
        neo4jClient.query("""
                MATCH (s1:Incident {id: 'S-1'}), (s2:Incident {id: 'S-2'})
                SET s1.severity = 4, s2.severity = 0
                """).run();

        assertEquals(List.of("S-1", "S-3", "S-4", "S-5", "S-2", "S-6"),
                ids("sort=severity,desc"));
    }

    @Test
    void sortIsAppliedAfterTheFilters() throws Exception {
        JsonNode active = page("status=ACTIVE&sort=detectionCount,desc");

        List<String> ids = new ArrayList<>();
        active.get("items").forEach(item -> ids.add(item.get("id").asString()));
        assertEquals(List.of("S-5", "S-2", "S-1", "S-6"), ids);
        assertEquals(4, active.get("totalElements").asLong());
    }

    @Test
    void tiesGoByIdSoThatPagesNeitherRepeatNorSkip() throws Exception {
        neo4jClient.query("""
                MATCH (i:Incident)
                SET i.lastDetectedAt = datetime('2026-03-21T10:00:00Z')
                """).run();

        List<String> pages = new ArrayList<>();
        for (int number = 0; number < 3; number++) {
            pages.addAll(ids("sort=status,asc&size=2&page=" + number));
        }

        assertEquals(List.of("S-1", "S-2", "S-5", "S-6", "S-3", "S-4"), pages);
        // The id breaks ties upwards, whatever the direction of the field.
        assertEquals(List.of("S-3", "S-4"), ids("sort=status,desc&size=2"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"source,asc", "severity", "severity,up", "SEVERITY,asc",
            "severity,asc,id", "id,asc"})
    void anInvalidSortIsAProblem(String sort) throws Exception {
        HttpResponse<String> response = get("/api/incidents?sort=" + sort);

        assertEquals(400, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("")
                .startsWith("application/problem+json"));
        assertTrue(jsonMapper.readTree(response.body()).get("detail").asString()
                .startsWith("Orden no válido."));
    }
}
