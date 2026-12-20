package com.emergencias.emergency_management.repository.projection;

import java.time.Instant;

/**
 * A resource assigned to an incident right now, with its type and the time
 * it was assigned.
 */
public record AssignedResourceRow(
        String id,
        String type,
        Instant assignedAt
) {
}
