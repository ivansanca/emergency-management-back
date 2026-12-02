package com.emergencias.emergency_management.dto;

import lombok.Builder;
import lombok.Getter;

/**
 * Result of changing the severity of an incident: the incident as it is now
 * and its recommendation for the new severity, which already discounts the
 * resources assigned to it.
 * <p>
 * {@code changed} is false when the severity was already the requested one;
 * then nothing was written or published, and the recommendation is the
 * current one.
 */
@Getter
@Builder
public class SeverityChangeResponse {

    private IncidentSummary incident;
    private int previousSeverity;
    private boolean changed;
    private DecisionResponse recommendation;
}
