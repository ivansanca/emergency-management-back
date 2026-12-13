package com.emergencias.emergency_management.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * How the open incident close to a new report was found.
 */
@Schema(description = "Cómo se ha encontrado el incidente: DISTANCE, por la distancia a "
        + "alguna de sus detecciones; ZONE, por estar en el mismo municipio porque no se "
        + "puede medir la distancia (el aviso o el incidente no tienen posición).")
public enum NearbyMatch {

    /** A detection of the incident is within the radius of the type. */
    DISTANCE,

    /**
     * Same municipality: the report or the incident has no position, so the
     * distance cannot be measured and the operator is asked anyway.
     */
    ZONE
}
