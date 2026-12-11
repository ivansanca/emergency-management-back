package com.emergencias.emergency_management.dto;

/**
 * A resource type of the catalog: its code, as the rest of the API uses it,
 * its Spanish name and whether it is dispatched by air, without road routing.
 */
public record ResourceTypeSummary(
        String code,
        String name,
        boolean aerial
) {
}
