package com.emergencias.emergency_management.api.doc;

import com.emergencias.emergency_management.dto.NearbyIncident;
import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;

/**
 * The 409 of a new report close to an open incident, as
 * {@code ApiExceptionHandler} writes it: a Problem Details body with the
 * incident ({@code nearbyIncident}) and the id of the report
 * ({@code reportId}) to reuse in the next request. Only documentation, like
 * {@link ProblemResponse}.
 */
@Schema(name = "NearbyIncidentProblem",
        description = "Hay un incidente abierto del mismo tipo cerca del aviso. "
                + "No se ha registrado nada.")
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
