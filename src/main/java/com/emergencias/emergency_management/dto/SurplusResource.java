package com.emergencias.emergency_management.dto;

import java.time.Instant;

/**
 * A resource assigned to an incident, and not released, that the rule applied
 * no longer counts in any of its needs: its type is not in the rule or its
 * need is already complete. The operator decides whether to release it.
 * <p>
 * Only the code of the type is given; the console translates it with the
 * catalogue of resource types.
 */
public record SurplusResource(
        String resourceId,
        String resourceType,
        Instant assignedAt
) {
}
