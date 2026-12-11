package com.emergencias.emergency_management.repository;

import com.emergencias.emergency_management.model.IncidentType;
import com.emergencias.emergency_management.repository.projection.RuleLevelsRow;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.data.neo4j.repository.query.Query;

import java.util.List;

/**
 * Queries over incident types.
 */
public interface IncidentTypeRepository
        extends Neo4jRepository<IncidentType, String> {

    /**
     * The active rules of every incident type, one row per rule. A type
     * without active rules has no rows, and a rule not linked to a type node
     * is not listed.
     */
    @Query("""
        MATCH (rule:DecisionRule)-[:APPLIES_TO]->(type:IncidentType)
        WHERE rule.active = true

        RETURN type.code AS typeCode,
               type.name AS typeName,
               type.scale AS scale,
               rule.id AS ruleId,
               rule.name AS ruleName,
               rule.description AS description,
               rule.priority AS priority,
               rule.minSeverity AS minSeverity,
               rule.maxSeverity AS maxSeverity

        ORDER BY typeName, typeCode, rule.minSeverity, rule.id
        """)
    List<RuleLevelsRow> findActiveRuleLevels();
}
