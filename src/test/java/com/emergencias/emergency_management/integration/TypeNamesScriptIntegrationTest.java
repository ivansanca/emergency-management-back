package com.emergencias.emergency_management.integration;

import com.emergencias.emergency_management.dto.IncidentTypeSummary;
import com.emergencias.emergency_management.dto.ResourceTypeSummary;
import com.emergencias.emergency_management.dto.SeverityLevel;
import com.emergencias.emergency_management.service.CatalogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loads the real rules ({@code 01-decision-rules.cypher}) and names
 * ({@code 07-type-names.cypher}) into an empty graph, twice, and reads the
 * catalogs from the result.
 */
@IntegrationTest
class TypeNamesScriptIntegrationTest {

    private static final Path SCRIPTS = Path.of("neo4j");

    @Autowired
    private Neo4jClient neo4jClient;

    @Autowired
    private CatalogService catalogService;

    private TestGraph graph;

    @BeforeEach
    void setUp() throws IOException {
        graph = new TestGraph(neo4jClient);
        graph.run("MATCH (n) DETACH DELETE n");
        for (int run = 0; run < 2; run++) {
            runScript("01-decision-rules.cypher");
            runScript("07-type-names.cypher");
        }
    }

    /** The scripts separate their statements with a semicolon at the end of a line. */
    private void runScript(String fileName) throws IOException {
        String script = Files.readString(SCRIPTS.resolve(fileName), StandardCharsets.UTF_8);
        Arrays.stream(script.split(";\\s*(\\r?\\n|$)"))
                .filter(statement -> statement.lines()
                        .anyMatch(line -> !line.isBlank() && !line.strip().startsWith("//")))
                .forEach(graph::run);
    }

    private long count(String cypher) {
        return graph.count(cypher, Map.of());
    }

    @Test
    void runningTheScriptsAgainLeavesOneTypeNodeAndOneLinkPerRule() {
        assertEquals(2, count("MATCH (it:IncidentType) RETURN count(it)"));
        assertEquals(8, count("MATCH (r:DecisionRule) RETURN count(r)"));
        assertEquals(8, count("MATCH (:DecisionRule)-[l:APPLIES_TO]->() RETURN count(l)"));
        assertEquals(0, count("""
                MATCH (r:DecisionRule)-[:APPLIES_TO]->(it:IncidentType)
                WHERE it.code <> r.incidentType
                RETURN count(r)
                """));
    }

    @Test
    void ruleThatChangesTypeIsLinkedOnlyToTheNewOne() throws IOException {
        graph.run("""
                MATCH (r:DecisionRule {id: 'RULE-STRUCTURE-L4'})
                SET r.incidentType = 'FOREST_FIRE'
                """);

        runScript("07-type-names.cypher");

        assertEquals(1, count("""
                MATCH (:DecisionRule {id: 'RULE-STRUCTURE-L4'})-[:APPLIES_TO]->
                      (:IncidentType {code: 'FOREST_FIRE'})
                RETURN count(*)
                """));
        assertEquals(1, count("""
                MATCH (:DecisionRule {id: 'RULE-STRUCTURE-L4'})-[l:APPLIES_TO]->()
                RETURN count(l)
                """));
    }

    @Test
    void catalogOfIncidentTypesComesFromTheRulesAndTheTypeNodes() {
        List<IncidentTypeSummary> types = catalogService.incidentTypes();

        assertEquals(List.of("STRUCTURE_FIRE", "FOREST_FIRE"),
                types.stream().map(IncidentTypeSummary::code).toList());

        IncidentTypeSummary structure = types.get(0);
        assertEquals("Incendio estructural", structure.name());
        assertEquals("Nivel", structure.scale());
        assertEquals(List.of(1, 2, 3, 4), severities(structure));

        IncidentTypeSummary forest = types.get(1);
        assertEquals("Incendio forestal", forest.name());
        assertEquals("IGP", forest.scale());
        assertEquals(List.of(0, 1, 2, 3), severities(forest));
        SeverityLevel igp2 = forest.levels().get(2);
        assertEquals("Incendio forestal - IGP 2", igp2.ruleName());
        assertEquals("Amenaza seria a núcleos de población o infraestructuras "
                + "de especial importancia.", igp2.description());
    }

    @Test
    void everyResourceTypeHasASpanishName() {
        List<ResourceTypeSummary> types = catalogService.resourceTypes();

        assertEquals(14, types.size());
        assertTrue(types.stream().allMatch(type -> type.name() != null));
        assertEquals(List.of("AERIAL_UNIT"), types.stream()
                .filter(ResourceTypeSummary::aerial)
                .map(ResourceTypeSummary::code)
                .toList());
        assertTrue(types.contains(
                new ResourceTypeSummary("FOREST_ENGINE", "Autobomba forestal", false)));
    }

    private static List<Integer> severities(IncidentTypeSummary type) {
        return type.levels().stream().map(SeverityLevel::severity).toList();
    }
}
