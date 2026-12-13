package com.emergencias.emergency_management.dto;

import com.emergencias.emergency_management.model.IncidentSource;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * Open incident that may be the same emergency as a new report, returned to
 * the operator so that they can decide whether it is the same or a new one.
 * It is found by distance when both have a position and, when one of them
 * has none, by municipality ({@link NearbyMatch}).
 */
@Getter
@Builder
public class NearbyIncident {

    private String incidentId;
    private String type;
    private int severity;
    private IncidentSource source;
    private long detectionCount;
    private Instant lastDetectedAt;

    @Schema(description = "Cómo se ha encontrado el incidente")
    private NearbyMatch match;

    @Schema(description = "Municipio del incidente")
    private String zoneName;

    /**
     * Distance from the report to the nearest located detection of the
     * incident; null when it was found by municipality.
     */
    @Schema(description = "Distancia en metros del aviso a la detección más cercana del "
            + "incidente; null si se ha encontrado por municipio (match ZONE)",
            types = {"integer", "null"}, format = "int64")
    private Long distanceMeters;
}
