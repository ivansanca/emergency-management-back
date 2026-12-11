package com.emergencias.emergency_management.api;

import com.emergencias.emergency_management.dto.ZoneSummary;
import com.emergencias.emergency_management.service.ZoneService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * REST query of the municipalities, ordered by name.
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/zones")
@Tag(name = "Municipios", description = "Municipios de Cantabria.")
public class ZoneController {

    private final ZoneService zoneService;

    @GetMapping
    @Operation(operationId = "listZones",
            summary = "Municipios por orden alfabético, con las coordenadas de su capital")
    public List<ZoneSummary> list() {
        return zoneService.list();
    }
}
