package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.dto.IncidentTypeSummary;
import com.emergencias.emergency_management.dto.ResourceTypeSummary;
import com.emergencias.emergency_management.dto.SeverityLevel;
import com.emergencias.emergency_management.repository.IncidentTypeRepository;
import com.emergencias.emergency_management.repository.ResourceTypeRepository;
import com.emergencias.emergency_management.repository.projection.RuleLevelsRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Catalogs that let a client show the incident and resource types by their
 * Spanish names, read from the graph, instead of their codes.
 */
@Service
@RequiredArgsConstructor
public class CatalogService {

    /**
     * The rule the recommendation engine applies when several cover the same
     * severity, as in {@code DecisionService}: highest priority, then highest
     * id.
     */
    private static final Comparator<RuleLevelsRow> RULE_PRECEDENCE =
            Comparator.comparingInt(RuleLevelsRow::priority)
                    .thenComparing(RuleLevelsRow::ruleId);

    private final IncidentTypeRepository incidentTypeRepository;
    private final ResourceTypeRepository resourceTypeRepository;

    /**
     * Incident types with at least one active rule, each with the severities
     * those rules cover. A rule that covers several severities gives one level
     * per severity, so that a client can offer each of them on its own.
     */
    @Transactional(readOnly = true)
    public List<IncidentTypeSummary> incidentTypes() {
        Map<String, List<RuleLevelsRow>> rulesByType = new LinkedHashMap<>();
        incidentTypeRepository.findActiveRuleLevels().forEach(row ->
                rulesByType.computeIfAbsent(row.typeCode(), code -> new ArrayList<>())
                        .add(row));

        return rulesByType.values().stream()
                .map(CatalogService::toIncidentType)
                .filter(type -> !type.levels().isEmpty())
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ResourceTypeSummary> resourceTypes() {
        return resourceTypeRepository.findCatalog();
    }

    private static IncidentTypeSummary toIncidentType(List<RuleLevelsRow> rules) {
        Map<Integer, RuleLevelsRow> ruleBySeverity = new TreeMap<>();

        for (RuleLevelsRow rule : rules) {
            // Only the severities an incident can have: a rule with a wider
            // range would offer levels that the API then rejects.
            int from = Math.max(rule.minSeverity(), IncidentEventValidator.MIN_SEVERITY);
            int to = Math.min(rule.maxSeverity(), IncidentEventValidator.MAX_SEVERITY);

            for (int severity = from; severity <= to; severity++) {
                ruleBySeverity.merge(severity, rule,
                        (current, candidate) ->
                                RULE_PRECEDENCE.compare(candidate, current) > 0
                                        ? candidate
                                        : current);
            }
        }

        RuleLevelsRow first = rules.getFirst();
        List<SeverityLevel> levels = ruleBySeverity.entrySet().stream()
                .map(entry -> new SeverityLevel(
                        entry.getKey(),
                        entry.getValue().ruleName(),
                        entry.getValue().description()))
                .toList();

        return new IncidentTypeSummary(
                first.typeCode(), first.typeName(), first.scale(), levels);
    }
}
