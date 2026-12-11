package com.emergencias.emergency_management.model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.neo4j.core.schema.Id;
import org.springframework.data.neo4j.core.schema.Node;

/**
 * Type of incident, such as {@code FOREST_FIRE}, with its Spanish name and the
 * name of its severity scale ({@code IGP} or {@code Nivel}). Each decision
 * rule is linked to its type with {@code APPLIES_TO}.
 * <p>
 * Rules and incidents still keep the code in their own {@code incidentType}
 * and {@code type} properties, which the recommendation queries use: a graph
 * loaded without these nodes keeps registering and recommending as before,
 * and only the catalog depends on them.
 */
@Node("IncidentType")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class IncidentType {

    @Id
    private String code;

    private String name;
    private String scale;
}
