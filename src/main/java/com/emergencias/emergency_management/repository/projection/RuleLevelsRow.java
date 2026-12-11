package com.emergencias.emergency_management.repository.projection;

/**
 * An active rule of an incident type, with the range of severities it covers.
 */
public record RuleLevelsRow(
        String typeCode,
        String typeName,
        String scale,
        String ruleId,
        String ruleName,
        String description,
        int priority,
        int minSeverity,
        int maxSeverity
) {
}
