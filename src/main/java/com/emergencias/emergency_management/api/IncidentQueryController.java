package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.dto.IncidentDetail;
import com.emergencias.emergency_management.dto.IncidentFilter;
import com.emergencias.emergency_management.dto.IncidentSummary;
import com.emergencias.emergency_management.dto.PageResponse;
import com.emergencias.emergency_management.service.IncidentQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST queries over incidents: the list, with optional filters
 * ({@code status}, {@code type}, {@code source}, {@code zoneCode},
 * {@code from}, {@code to}), an optional order ({@code sort}) and pages, and the detail of one incident with its
 * detections and assignments. They only read; nothing is published.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/incidents")
@Tag(name = "Consulta de incidentes",
        description = "Lista paginada de incidentes y detalle de cada uno.")
public class IncidentQueryController {

    private final IncidentQueryService incidentQueryService;

    /** The filters are bound from the query string into the record. */
    @GetMapping
    @Operation(operationId = "listIncidents",
            summary = "Incidentes filtrados, ordenados y paginados; sin orden, "
                    + "el de detección más reciente primero")
    @ApiResponse(responseCode = "200", description = "Página de incidentes")
    @ApiResponse(responseCode = "400",
            description = "Filtro, orden, página o tamaño no válidos, "
                    + "o intervalo con from posterior a to")
    public PageResponse<IncidentSummary> search(
            @ParameterObject IncidentFilter filter,
            @Parameter(description = "Campo y dirección del orden. La gravedad se ordena por "
                    + "la posición del nivel en la escala de su tipo (IGP 0 a la par que el "
                    + "nivel 1). Los incidentes sin valor van al final en las dos direcciones, y "
                    + "los empates, por la última detección (la más reciente primero) y el id. "
                    + "Sin orden, por la última detección.",
                    schema = @Schema(type = "string", allowableValues = {
                            "severity,asc", "severity,desc",
                            "zoneName,asc", "zoneName,desc",
                            "status,asc", "status,desc",
                            "detectionCount,asc", "detectionCount,desc",
                            "assignedResources,asc", "assignedResources,desc",
                            "lastDetectedAt,asc", "lastDetectedAt,desc",
                            "closedAt,asc", "closedAt,desc"}))
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {

        return incidentQueryService.search(filter, sort, page, size);
    }

    @GetMapping("/{incidentId}")
    @Operation(operationId = "getIncident",
            summary = "Detalle del incidente con sus detecciones y asignaciones")
    @ApiResponse(responseCode = "200", description = "Detalle del incidente")
    @ApiResponse(responseCode = "404", description = "No existe el incidente")
    public IncidentDetail detail(@PathVariable String incidentId) {
        return incidentQueryService.detail(incidentId);
    }
}
