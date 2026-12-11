package com.emergencias.emergency_management.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * A need of the rule applied to an incident and how it is covered.
 * <p>
 * {@code resourceTypes} are the codes of the types that can cover it; any of
 * them counts. {@code quantity} is what the rule asks for and
 * {@code assigned} how many resources the incident already has for it. The
 * {@code recommendations} are for the rest: when they are fewer than
 * {@code quantity - assigned}, the need is also in the shortfalls.
 * <p>
 * {@code quantity} is not called {@code requested} because, in a shortfall,
 * {@code requested} is what was still missing after the assigned resources.
 */
@Getter
@Builder
public class ResourceNeed {

    private String label;
    private List<String> resourceTypes;
    private int quantity;
    private int assigned;
    private List<ResourceRecommendation> recommendations;
}
