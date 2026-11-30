package com.emergencias.emergency_management.repository.projection;

/**
 * A resource assigned to an incident right now, with its type.
 */
public record AssignedResourceRow(
        String id,
        String type
) {
}
