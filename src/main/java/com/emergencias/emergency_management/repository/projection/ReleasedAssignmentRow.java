package com.emergencias.emergency_management.repository.projection;

import java.time.Instant;

/**
 * The times of an assignment that has just been released.
 */
public record ReleasedAssignmentRow(
        Instant assignedAt,
        Instant releasedAt
) {
}
