package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.dto.DecisionResponse;
import com.emergencias.emergency_management.service.DecisionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * REST endpoint to query the resource recommendation of an incident. It is a
 * read-only query: it never publishes notifications.
 */
@RestController
@RequestMapping("/api/incidents")
@RequiredArgsConstructor
@Tag(name = "Recomendación",
        description = "Recursos recomendados para un incidente según su regla de decisión.")
public class DecisionController {

    private final DecisionService decisionService;

    @GetMapping("/{incidentId}/recommendations")
    @Operation(operationId = "getRecommendation",
            summary = "Recursos recomendados para el incidente, agrupados por necesidad")
    @ApiResponse(responseCode = "200", description = "Recomendación calculada")
    @ApiResponse(responseCode = "404", description = "No existe el incidente")
    public DecisionResponse recommend(
            @PathVariable String incidentId) {

        return decisionService.recommend(incidentId);
    }
}