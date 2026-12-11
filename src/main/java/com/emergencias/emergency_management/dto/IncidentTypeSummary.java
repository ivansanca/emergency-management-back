package com.emergencias.emergency_management.dto;

import java.util.List;

/**
 * An incident type of the catalog: its code, as the rest of the API uses it,
 * its Spanish name, the name of its severity scale and the severities an
 * active rule covers, from lowest to highest.
 */
public record IncidentTypeSummary(
        String code,
        String name,
        String scale,
        List<SeverityLevel> levels
) {
}
