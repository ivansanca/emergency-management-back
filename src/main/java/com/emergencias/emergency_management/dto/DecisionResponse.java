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
 * <p>
 * {@code surplus} lists the assigned resources that the rule no longer counts,
 * for instance after lowering the severity. It is never null: it is empty
 * when nothing is left over and when no rule applies. It was added without a
 * new schema version, because adding a field is compatible.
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

    @Builder.Default
    private List<SurplusResource> surplus = List.of();
}
