package com.emergencias.emergency_management.messaging.event;

import com.emergencias.emergency_management.dto.ReleaseResponse;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;

/**
 * Payload of the {@code resource-released} notification: the released
 * assignment, with the same fields as {@code resource-assigned} plus the
 * release time. It does not carry the recommendation, as the assignment does
 * not either: it only goes in the response to the operator.
 */
@Getter
@Builder
public class ResourceReleasedPayload {

    private String incidentId;
    private String resourceId;
    private String resourceName;
    private String resourceType;
    private Instant assignedAt;
    private Instant releasedAt;

    public static ResourceReleasedPayload from(ReleaseResponse release) {
        return ResourceReleasedPayload.builder()
                .incidentId(release.getIncidentId())
                .resourceId(release.getResourceId())
                .resourceName(release.getResourceName())
                .resourceType(release.getResourceType())
                .assignedAt(release.getAssignedAt())
                .releasedAt(release.getReleasedAt())
                .build();
    }
}
