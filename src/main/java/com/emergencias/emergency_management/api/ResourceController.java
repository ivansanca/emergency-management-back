package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.api.dto.ResourceRequest;
import com.emergencias.emergency_management.dto.ResourceResponse;
import com.emergencias.emergency_management.dto.ResourceSummary;
import com.emergencias.emergency_management.service.ResourceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST endpoints to register emergency resources and to list them, filtered
 * by the municipality of their station ({@code zoneCode}), {@code type} and
 * {@code available}.
 */
@RestController
@RequestMapping("/api/resources")
@RequiredArgsConstructor
@Tag(name = "Recursos", description = "Vehículos y equipos de los parques.")
public class ResourceController {

    private final ResourceService resourceService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(operationId = "createResource", summary = "Da de alta un recurso")
    @ApiResponse(responseCode = "201", description = "Recurso creado")
    @ApiResponse(responseCode = "400",
            description = "Datos no válidos, o no existe la zona o el tipo de recurso")
    @ApiResponse(responseCode = "409", description = "Ya existe un recurso con ese id")
    public ResourceResponse create(
            @Valid @RequestBody ResourceRequest request) {

        return resourceService.create(request);
    }

    @GetMapping
    @Operation(operationId = "listResources",
            summary = "Recursos, filtrados por municipio del parque, tipo y disponibilidad")
    @ApiResponse(responseCode = "200", description = "Recursos que cumplen los filtros")
    @ApiResponse(responseCode = "400", description = "Un filtro no tiene un valor válido")
    public List<ResourceSummary> list(
            @RequestParam(required = false) String zoneCode,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Boolean available) {

        return resourceService.list(zoneCode, type, available);
    }
}
