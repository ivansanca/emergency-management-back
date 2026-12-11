package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.config.DecisionProperties;
import com.emergencias.emergency_management.dto.DecisionResponse;
import com.emergencias.emergency_management.dto.ResourceNeed;
import com.emergencias.emergency_management.dto.ResourceRecommendation;
import com.emergencias.emergency_management.dto.ResourceShortfall;
import com.emergencias.emergency_management.exception.NotFoundException;
import com.emergencias.emergency_management.model.Incident;
import com.emergencias.emergency_management.repository.DecisionRuleRepository;
import com.emergencias.emergency_management.repository.IncidentRepository;
import com.emergencias.emergency_management.repository.ResourceRepository;
import com.emergencias.emergency_management.repository.projection.ApplicableRuleRow;
import com.emergencias.emergency_management.repository.projection.AssignedResourceRow;
import com.emergencias.emergency_management.repository.projection.ResourceCandidateRow;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Deterministic recommendation engine.
 * <p>
 * It selects the rule that applies to the incident and, for each requirement
 * of the rule, picks the fastest available resources. Requirements that cannot
 * be covered are reported instead of failing. The same incident over the same
 * graph always produces the same recommendation.
 * <p>
 * Resources already assigned to the incident, and not released, are counted
 * first: each one covers a single requirement, in the order of the
 * requirements, and only what is still missing is recommended and, if it
 * cannot be found, reported as a shortfall. A new incident has no assignments,
 * so the automatic recommendation at registration takes the same path and
 * asks for the full rule.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DecisionService {

    private final DecisionProperties decisionProperties;
    private final IncidentRepository incidentRepository;
    private final ResourceRepository resourceRepository;
    private final DecisionRuleRepository decisionRuleRepository;

    @Transactional(readOnly = true)
    public DecisionResponse recommend(String incidentId) {

        Incident incident = incidentRepository.findById(incidentId)
                .orElseThrow(() -> new NotFoundException(
                        "No existe el incidente " + incidentId));

        List<ApplicableRuleRow> applicableRules =
                decisionRuleRepository.findApplicableRules(incidentId);

        Optional<ApplicableRuleRow> rule = selectRule(applicableRules);

        if (rule.isEmpty()) {
            log.warn(
                    "No hay reglas aplicables para el incidente {}",
                    incidentId);

            return DecisionResponse.builder()
                    .incidentId(incident.getId())
                    .incidentType(incident.getType())
                    .severity(incident.getSeverity())
                    .ruleApplied(
                            "No hay una regla activa para este tipo "
                                    + "de incidente y gravedad.")
                    .recommendations(List.of())
                    .shortfalls(List.of())
                    .needs(List.of())
                    .build();
        }

        ApplicableRuleRow selectedRule = rule.get();

        // Assigned resources are no longer available, so without this the
        // same need would be recommended again in full after every assignment.
        List<Requirement> requirements = discountAssigned(
                requirementsOf(selectedRule, applicableRules),
                resourceRepository.findAssignedToIncident(incidentId));

        // Only the types still missing are searched: a need that is already
        // covered does not pay for the routing query.
        List<String> missingTypes = requirements.stream()
                .filter(requirement -> requirement.missing() > 0)
                .flatMap(requirement -> requirement.types().stream())
                .distinct()
                .sorted()
                .toList();

        List<ResourceCandidateRow> candidates = new ArrayList<>();
        if (!missingTypes.isEmpty()) {
            candidates.addAll(resourceRepository.findAvailableForIncident(
                    incidentId,
                    missingTypes,
                    decisionProperties.getMaxDistanceKm(),
                    decisionProperties.getMaxTravelTimeMinutes()));
            candidates.addAll(
                    resourceRepository.findAvailableAerialResources(
                            missingTypes));
        }

        Set<String> selectedIds = new HashSet<>();
        List<ResourceShortfall> shortfalls = new ArrayList<>();
        List<CoveredRequirement> covered = new ArrayList<>();

        for (Requirement requirement : requirements) {
            List<ResourceCandidateRow> picked = candidates.stream()
                    .filter(candidate -> requirement.types()
                            .contains(candidate.type()))
                    .filter(candidate -> !selectedIds.contains(candidate.id()))
                    .limit(requirement.missing())
                    .toList();

            picked.forEach(candidate -> selectedIds.add(candidate.id()));
            covered.add(new CoveredRequirement(requirement, picked));

            if (picked.size() < requirement.missing()) {
                shortfalls.add(ResourceShortfall.builder()
                        .requirement(requirement.label())
                        .requested(requirement.missing())
                        .found(picked.size())
                        .build());
            }
        }

        List<ResourceRecommendation> recommendations = candidates.stream()
                .filter(candidate -> selectedIds.contains(candidate.id()))
                .map(candidate -> toRecommendation(
                        candidate, selectedRule.ruleName()))
                .toList();

        // The needs reuse the recommendations of the flat list, so that both
        // always describe a resource in the same way.
        Map<String, ResourceRecommendation> recommendationById = new HashMap<>();
        recommendations.forEach(recommendation -> recommendationById.putIfAbsent(
                recommendation.getResourceId(), recommendation));

        List<ResourceNeed> needs = covered.stream()
                .map(need -> toNeed(need, recommendationById))
                .toList();

        String ruleDescription =
                selectedRule.ruleName()
                        + (selectedRule.description() != null
                                ? ": " + selectedRule.description()
                                : ".")
                        + " Necesidades: "
                        + requirements.stream()
                        .map(Requirement::describe)
                        .collect(Collectors.joining(", "));

        log.info(
                "Decisión para incidente {} mediante regla {}: "
                        + "{} recursos ya asignados, {} recomendados, "
                        + "{} necesidades sin cubrir",
                incidentId,
                selectedRule.ruleId(),
                requirements.stream().mapToInt(Requirement::assigned).sum(),
                recommendations.size(),
                shortfalls.size());

        return DecisionResponse.builder()
                .incidentId(incident.getId())
                .incidentType(incident.getType())
                .severity(incident.getSeverity())
                .ruleApplied(ruleDescription)
                .recommendations(recommendations)
                .shortfalls(shortfalls)
                .needs(needs)
                .build();
    }

    private static ResourceNeed toNeed(
            CoveredRequirement need,
            Map<String, ResourceRecommendation> recommendationById) {

        Requirement requirement = need.requirement();
        return ResourceNeed.builder()
                .label(requirement.label())
                .resourceTypes(List.copyOf(requirement.types()))
                .quantity(requirement.quantity())
                .assigned(requirement.assigned())
                .recommendations(need.picked().stream()
                        .map(candidate -> recommendationById.get(candidate.id()))
                        .toList())
                .build();
    }

    public List<String> eligibleResourceTypes(String incidentId) {

        List<ApplicableRuleRow> applicableRules =
                decisionRuleRepository.findApplicableRules(incidentId);

        return selectRule(applicableRules)
                .map(rule -> resourceTypesOf(rule, applicableRules))
                .orElse(List.of());
    }

    private ResourceRecommendation toRecommendation(
            ResourceCandidateRow candidate, String ruleName) {

        if (candidate.travelTimeMinutes() == null) {
            String reason = String.format(
                    Locale.ROOT,
                    "Medio aéreo con base en %s. Se moviliza sin cálculo "
                            + "de ruta por carretera. Recurso disponible "
                            + "y compatible con la regla %s.",
                    candidate.zoneName(),
                    ruleName);

            return ResourceRecommendation.builder()
                    .resourceId(candidate.id())
                    .name(candidate.name())
                    .type(candidate.type())
                    .zoneName(candidate.zoneName())
                    .route(List.of())
                    .reason(reason)
                    .build();
        }

        double distanceKm = roundToOneDecimal(candidate.distanceKm());
        double travelTimeMinutes =
                roundToOneDecimal(candidate.travelTimeMinutes());

        String routeDescription =
                candidate.route() == null
                        ? candidate.zoneName()
                        : String.join(" → ", candidate.route());

        String reason = String.format(
                Locale.ROOT,
                "Ruta: %s. Distancia estimada: %.1f km. "
                        + "Tiempo estimado: %.0f min. "
                        + "Recurso disponible y compatible "
                        + "con la regla %s.",
                routeDescription,
                distanceKm,
                travelTimeMinutes,
                ruleName);

        return ResourceRecommendation.builder()
                .resourceId(candidate.id())
                .name(candidate.name())
                .type(candidate.type())
                .zoneName(candidate.zoneName())
                .distanceKm(distanceKm)
                .travelTimeMinutes(travelTimeMinutes)
                .route(candidate.route())
                .reason(reason)
                .build();
    }

    private static double roundToOneDecimal(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private Optional<ApplicableRuleRow> selectRule(
            List<ApplicableRuleRow> applicableRules) {

        return applicableRules.stream()
                .max(
                        Comparator.comparingInt(
                                        ApplicableRuleRow::priority)
                                .thenComparing(
                                        ApplicableRuleRow::ruleId));
    }

    private List<String> resourceTypesOf(
            ApplicableRuleRow selectedRule,
            List<ApplicableRuleRow> applicableRules) {

        return applicableRules.stream()
                .filter(rule -> rule.ruleId()
                        .equals(selectedRule.ruleId()))
                .map(ApplicableRuleRow::resourceType)
                .distinct()
                .sorted()
                .toList();
    }

    private List<Requirement> requirementsOf(
            ApplicableRuleRow selectedRule,
            List<ApplicableRuleRow> applicableRules) {

        Map<String, Set<String>> typesByGroup = new TreeMap<>();
        Map<String, Integer> quantityByGroup = new TreeMap<>();

        applicableRules.stream()
                .filter(rule -> rule.ruleId()
                        .equals(selectedRule.ruleId()))
                .forEach(rule -> {
                    typesByGroup
                            .computeIfAbsent(
                                    rule.requirementGroup(),
                                    group -> new TreeSet<>())
                            .add(rule.resourceType());
                    quantityByGroup.merge(
                            rule.requirementGroup(),
                            rule.quantity(),
                            Math::max);
                });

        return typesByGroup.entrySet().stream()
                .map(entry -> new Requirement(
                        entry.getValue(),
                        quantityByGroup.get(entry.getKey()),
                        0))
                .sorted(Comparator.comparing(Requirement::label))
                .toList();
    }

    /**
     * Counts the assigned resources against the requirements, in the order of
     * the requirements. Each resource covers the first requirement that
     * accepts its type and still has room, so a type that appears in two
     * requirements is never counted twice, and a requirement never counts
     * more resources than it asks for.
     */
    private static List<Requirement> discountAssigned(
            List<Requirement> requirements,
            List<AssignedResourceRow> assignedResources) {

        // A resource without a type cannot cover anything, and the TreeSet of
        // the requirement types rejects null lookups.
        List<String> uncountedTypes = new ArrayList<>(assignedResources.stream()
                .map(AssignedResourceRow::type)
                .filter(Objects::nonNull)
                .toList());

        List<Requirement> discounted = new ArrayList<>();
        for (Requirement requirement : requirements) {
            int assigned = 0;
            Iterator<String> types = uncountedTypes.iterator();
            while (assigned < requirement.quantity() && types.hasNext()) {
                if (requirement.types().contains(types.next())) {
                    types.remove();
                    assigned++;
                }
            }
            discounted.add(new Requirement(
                    requirement.types(), requirement.quantity(), assigned));
        }
        return discounted;
    }

    /**
     * A need of the rule: how many resources of any of its types it asks for
     * and how many of them the incident already has.
     */
    private record Requirement(Set<String> types, int quantity, int assigned) {

        String label() {
            return String.join("/", types);
        }

        int missing() {
            return quantity - assigned;
        }

        String describe() {
            return quantity + " x " + label()
                    + (assigned > 0 ? " (asignados: " + assigned + ")" : "");
        }
    }

    /** A need with the candidates picked for what it is still missing. */
    private record CoveredRequirement(
            Requirement requirement, List<ResourceCandidateRow> picked) {
    }
}
