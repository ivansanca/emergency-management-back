package com.emergencias.emergency_management.dto;

import lombok.Builder;
import lombok.Getter;

import java.util.List;

/**
 * Recommendation for an incident: the rule applied, the recommended resources
 * and the requirements that could not be covered. It is also the payload of
 * the {@code incident-recommendation} notification.
 * <p>
 * {@code needs} groups the same recommendations by need of the rule, with what
 * each one asks for and what the incident already has. {@code recommendations}
 * and {@code shortfalls} stay as they were for the existing consumers.
 */
@Getter
@Builder
public class DecisionResponse {

    private String incidentId;
    private String incidentType;
    private int severity;
    private String ruleApplied;
    private List<ResourceRecommendation> recommendations;
    private List<ResourceShortfall> shortfalls;
    private List<ResourceNeed> needs;
}