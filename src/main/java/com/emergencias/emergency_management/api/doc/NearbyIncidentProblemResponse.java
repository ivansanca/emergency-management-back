package com.emergencias.emergency_management.api.doc;

import com.emergencias.emergency_management.dto.NearbyIncident;
import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;

/**
 * The 409 of a new report that may be the same emergency as an open
 * incident, as
 * {@code ApiExceptionHandler} writes it: a Problem Details body with the
 * incident ({@code nearbyIncident}) and the id of the report
 * ({@code reportId}) to reuse in the next request. Only documentation, like
 * {@link ProblemResponse}.
 */
@Schema(name = "NearbyIncidentProblem",
        description = "Hay un incidente abierto del mismo tipo que puede ser la misma "
                + "emergencia: cerca del aviso o, si no se puede medir la distancia, en el "
                + "mismo municipio. No se ha registrado nada.")
public record NearbyIncidentProblemResponse(
        URI type,
        String title,
        int status,
        String detail,
        URI instance,
        String reportId,
        NearbyIncident nearbyIncident
) {
}
