package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.api.doc.NearbyIncidentProblemResponse;
import com.emergencias.emergency_management.api.dto.IncidentAcceptedResponse;
import com.emergencias.emergency_management.config.OpenApiConfig;
import com.emergencias.emergency_management.exception.NearbyIncidentException;
import com.emergencias.emergency_management.messaging.event.IncidentEvent;
import com.emergencias.emergency_management.messaging.producer.IncidentProducer;
import com.emergencias.emergency_management.model.IncidentSource;
import com.emergencias.emergency_management.model.Zone;
import com.emergencias.emergency_management.service.IncidentEventValidator;
import com.emergencias.emergency_management.service.IncidentGraphService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * REST entry point for incidents reported by an operator.
 * <p>
 * It does not process the incident. It validates the event, publishes it to
 * Kafka and answers 202 once the broker has confirmed it, exactly as any other
 * event source would do. Events received here are always marked as manual.
 * <p>
 * Reports are never grouped with other incidents. Instead, when a report may
 * be the same emergency as an open incident of the same type (close to it or,
 * when the distance cannot be measured, in the same municipality), the API
 * answers 409 with that incident and registers nothing: the operator decides
 * whether it is a new emergency ({@code confirmNew=true}) or the same one,
 * which is added to it with {@code POST /api/incidents/{id}/detections}. The
 * rule lives here and not in a front end so that every client follows it and
 * the radius of each type is configured in one place.
 * <p>
 * The municipality of the report is resolved before publishing, also when
 * confirming: an unknown zone code is rejected here instead of being accepted
 * and then failing in the consumer.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/incidents")
@Tag(name = "Alta de incidentes", description = "Avisos registrados por un operador.")
public class IncidentController {

    private final IncidentProducer incidentProducer;
    private final IncidentGraphService incidentGraphService;

    @PostMapping
    @Operation(operationId = "createIncident",
            summary = "Registra un incidente: lo publica en Kafka y responde cuando Kafka lo confirma")
    @ApiResponse(responseCode = "202",
            description = "Aceptado; el incidente se registra de forma asíncrona con el id devuelto")
    @ApiResponse(responseCode = "400",
            description = "Datos no válidos, ubicación desconocida o sin regla activa para el tipo y la gravedad")
    @ApiResponse(responseCode = "409",
            description = "Puede ser el mismo incendio que un incidente abierto del mismo tipo: "
                    + "está cerca (match DISTANCE) o, si el aviso o el incidente no tienen "
                    + "posición, en el mismo municipio y dentro de la ventana de agrupación "
                    + "(match ZONE). Si es otra emergencia, se repite con confirmNew=true; "
                    + "si es la misma, se añade el aviso a ese incidente",
            content = @Content(mediaType = OpenApiConfig.PROBLEM_MEDIA_TYPE,
                    schema = @Schema(implementation = NearbyIncidentProblemResponse.class)))
    public ResponseEntity<IncidentAcceptedResponse> create(
            @Valid @RequestBody IncidentEvent event,
            @RequestParam(defaultValue = "false") boolean confirmNew) {

        if (event.getId() == null || event.getId().isBlank()) {
            event.setId(UUID.randomUUID().toString());
        }

        event.setSource(IncidentSource.MANUAL);

        if (event.getSchemaVersion() == null) {
            event.setSchemaVersion(IncidentEvent.CURRENT_SCHEMA_VERSION);
        }

        IncidentEventValidator.validate(event);
        incidentGraphService.requireApplicableRule(event);
        Zone zone = incidentGraphService.resolveZone(event);

        if (!confirmNew) {
            incidentGraphService.findNearbyOpenIncident(event, zone)
                    .ifPresent(nearby -> {
                        throw new NearbyIncidentException(nearby, event.getId());
                    });
        }

        incidentProducer.publish(event);

        return ResponseEntity.accepted()
                .body(IncidentAcceptedResponse.builder()
                        .incidentId(event.getId())
                        .message("Evento enviado a Kafka")
                        .build());
    }
}
