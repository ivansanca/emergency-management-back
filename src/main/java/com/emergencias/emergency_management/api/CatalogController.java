package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.dto.IncidentTypeSummary;
import com.emergencias.emergency_management.dto.ResourceTypeSummary;
import com.emergencias.emergency_management.service.CatalogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Read-only catalogs of incident and resource types, with their Spanish names
 * taken from the graph, so that clients never show the codes.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api")
@Tag(name = "Catálogo",
        description = "Tipos de incidente y de recurso con sus nombres en español.")
public class CatalogController {

    private final CatalogService catalogService;

    @GetMapping("/incident-types")
    @Operation(operationId = "listIncidentTypes",
            summary = "Tipos de incidente con reglas activas, su escala de "
                    + "gravedad y los niveles válidos")
    public List<IncidentTypeSummary> incidentTypes() {
        return catalogService.incidentTypes();
    }

    @GetMapping("/resource-types")
    @Operation(operationId = "listResourceTypes",
            summary = "Tipos de recurso y si son medios aéreos")
    public List<ResourceTypeSummary> resourceTypes() {
        return catalogService.resourceTypes();
    }
}
