package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.api.dto.AssignmentRequest;
import com.emergencias.emergency_management.api.dto.DetectionRequest;
import com.emergencias.emergency_management.api.dto.SeverityRequest;
import com.emergencias.emergency_management.dto.AssignmentResponse;
import com.emergencias.emergency_management.dto.CloseIncidentResponse;
import com.emergencias.emergency_management.dto.DetectionAddedResponse;
import com.emergencias.emergency_management.dto.ReleaseResponse;
import com.emergencias.emergency_management.dto.SeverityChangeResponse;
import com.emergencias.emergency_management.service.IncidentLifecycleService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST endpoints for the decisions an operator takes on an incident: assigning
 * and releasing resources, adding a report to it, changing its severity and
 * closing it.
 */
@RestController
@RequestMapping("/api/incidents")
@RequiredArgsConstructor
@Tag(name = "Gestión de incidentes",
        description = "Decisiones del operador: asignar y liberar recursos, añadir avisos, cambiar la gravedad y cerrar.")
public class IncidentLifecycleController {

    private final IncidentLifecycleService incidentLifecycleService;

    @PostMapping("/{incidentId}/assignments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "assignResource", summary = "Asigna un recurso al incidente")
    @ApiResponse(responseCode = "201", description = "Recurso asignado")
    @ApiResponse(responseCode = "400", description = "Falta el id del recurso")
    @ApiResponse(responseCode = "404", description = "No existe el incidente o el recurso")
    @ApiResponse(responseCode = "409",
            description = "El incidente está cerrado, o el recurso no está disponible o no es compatible")
    public AssignmentResponse assign(
            @PathVariable String incidentId,
            @Valid @RequestBody AssignmentRequest request) {

        return incidentLifecycleService.assign(
                incidentId, request.getResourceId());
    }

    /**
     * Releases one resource without closing the incident. Answers 200 with
     * the released assignment and the recommendation computed afterwards.
     */
    @PostMapping("/{incidentId}/assignments/{resourceId}/release")
    @Operation(operationId = "releaseResource",
            summary = "Libera un recurso asignado sin cerrar el incidente")
    @ApiResponse(responseCode = "200",
            description = "Recurso liberado, con la recomendación recalculada")
    @ApiResponse(responseCode = "404", description = "No existe el incidente o el recurso")
    @ApiResponse(responseCode = "409",
            description = "El incidente está cerrado o el recurso no está asignado ahora a ese incidente")
    public ReleaseResponse release(
            @PathVariable String incidentId,
            @PathVariable String resourceId) {

        return incidentLifecycleService.release(incidentId, resourceId);
    }

    /**
     * Adds a report to the incident. Answers 201 when it is added and 200
     * when the same report had already been added.
     */
    @PostMapping("/{incidentId}/detections")
    @Operation(operationId = "addDetection", summary = "Añade un aviso al incidente")
    @ApiResponse(responseCode = "201", description = "Aviso añadido")
    @ApiResponse(responseCode = "200", description = "El aviso ya estaba añadido; no cambia nada")
    @ApiResponse(responseCode = "400", description = "Coordenadas incompletas o fuera de Cantabria")
    @ApiResponse(responseCode = "404", description = "No existe el incidente")
    @ApiResponse(responseCode = "409",
            description = "El incidente está cerrado o el aviso pertenece a otro incidente")
    public ResponseEntity<DetectionAddedResponse> addReport(
            @PathVariable String incidentId,
            @RequestBody DetectionRequest request) {

        DetectionAddedResponse response = incidentLifecycleService.addReport(
                incidentId,
                request.getId(),
                request.getLatitude(),
                request.getLongitude(),
                request.getOccurredAt());

        return ResponseEntity
                .status(response.isAdded() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(response);
    }

    /**
     * Sets the severity assessed by an operator. Answers 200 with the
     * incident and its recommendation for the new severity, also when the
     * severity was already that one ({@code changed=false}).
     */
    @PatchMapping("/{incidentId}/severity")
    @Operation(operationId = "changeSeverity",
            summary = "Cambia la gravedad y recalcula la recomendación")
    @ApiResponse(responseCode = "200",
            description = "Gravedad cambiada, o ya era esa (changed=false)")
    @ApiResponse(responseCode = "400",
            description = "Gravedad fuera de 0-4 o sin regla activa para el tipo del incidente")
    @ApiResponse(responseCode = "404", description = "No existe el incidente")
    @ApiResponse(responseCode = "409", description = "El incidente está cerrado")
    public SeverityChangeResponse changeSeverity(
            @PathVariable String incidentId,
            @RequestBody SeverityRequest request) {

        return incidentLifecycleService.changeSeverity(
                incidentId, request.getSeverity());
    }

    @PostMapping("/{incidentId}/close")
    @Operation(operationId = "closeIncident", summary = "Cierra el incidente y libera sus recursos")
    @ApiResponse(responseCode = "200", description = "Incidente cerrado")
    @ApiResponse(responseCode = "404", description = "No existe el incidente")
    @ApiResponse(responseCode = "409", description = "El incidente ya está cerrado")
    public CloseIncidentResponse close(
            @PathVariable String incidentId) {

        return incidentLifecycleService.close(incidentId);
    }
}
