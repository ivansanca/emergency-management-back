package com.emergencias.emergency_management.dto;

import lombok.Builder;
import lombok.Getter;

/**
 * A requirement of the rule that the available resources could not fully
 * cover. {@code requested} is what was still missing after counting the
 * resources already assigned to the incident, and {@code found} how many of
 * those could be recommended.
 */
@Getter
@Builder
public class ResourceShortfall {

    private String requirement;
    private int requested;
    private int found;
}
