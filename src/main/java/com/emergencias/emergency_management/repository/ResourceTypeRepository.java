package com.emergencias.emergency_management.repository;

import com.emergencias.emergency_management.dto.ResourceTypeSummary;
import com.emergencias.emergency_management.model.ResourceType;
import org.springframework.data.neo4j.repository.Neo4jRepository;
import org.springframework.data.neo4j.repository.query.Query;

import java.util.List;

/**
 * Queries over resource types.
 */
public interface ResourceTypeRepository
        extends Neo4jRepository<ResourceType, String> {

    /**
     * Every resource type with its Spanish name, ordered by that name. The
     * code is the {@code name} property, the id of the node; a type without
     * {@code displayName} comes last, with a null name.
     */
    @Query("""
        MATCH (rt:ResourceType)
        RETURN rt.name AS code,
               rt.displayName AS name,
               coalesce(rt.aerial, false) AS aerial
        ORDER BY name IS NULL, name, code
        """)
    List<ResourceTypeSummary> findCatalog();
}
