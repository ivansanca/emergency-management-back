package com.emergencias.emergency_management.dto;

import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * Result of releasing a resource assigned to an open incident: the released
 * assignment and the recommendation computed after the release. If the
 * resource covered a need, the recommendation proposes a replacement; if it
 * was surplus, it is no longer in {@code surplus}.
 */
@Getter
@Builder
public class ReleaseResponse {

    private String incidentId;
    private String resourceId;
    private String resourceName;
    private String resourceType;
    private Instant assignedAt;
    private Instant releasedAt;
    private DecisionResponse recommendation;
}
