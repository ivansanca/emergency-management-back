package com.emergencias.emergency_management.dto;

/**
 * A severity of an incident type with the rule that applies to it: the one
 * the recommendation engine would choose for an incident of that severity.
 */
public record SeverityLevel(
        int severity,
        String ruleName,
        String description
) {
}
