package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.dto.IncidentTypeSummary;
import com.emergencias.emergency_management.dto.SeverityLevel;
import com.emergencias.emergency_management.repository.IncidentTypeRepository;
import com.emergencias.emergency_management.repository.ResourceTypeRepository;
import com.emergencias.emergency_management.repository.projection.RuleLevelsRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {

    @Mock
    private IncidentTypeRepository incidentTypeRepository;

    @Mock
    private ResourceTypeRepository resourceTypeRepository;

    @InjectMocks
    private CatalogService catalogService;

    private static RuleLevelsRow rule(
            String type, String id, int priority, int min, int max) {
        return new RuleLevelsRow(type, "Tipo " + type, "Nivel", id, "Regla " + id,
                "Descripción " + id, priority, min, max);
    }

    private static List<String> rulesOf(IncidentTypeSummary type) {
        return type.levels().stream().map(SeverityLevel::ruleName).toList();
    }

    @Test
    void levelsOutsideTheSeverityScaleAreLeftOut() {
        when(incidentTypeRepository.findActiveRuleLevels())
                .thenReturn(List.of(rule("WIDE", "A", 100, -2, 9)));

        IncidentTypeSummary type = catalogService.incidentTypes().getFirst();

        assertEquals(List.of(0, 1, 2, 3, 4),
                type.levels().stream().map(SeverityLevel::severity).toList());
    }

    @Test
    void typeWhoseRulesCoverNoValidSeverityIsNotListed() {
        when(incidentTypeRepository.findActiveRuleLevels()).thenReturn(List.of(
                rule("OUT", "A", 100, 5, 7),
                rule("IN", "B", 100, 1, 1)));

        assertEquals(List.of("IN"), catalogService.incidentTypes().stream()
                .map(IncidentTypeSummary::code)
                .toList());
    }

    @Test
    void sameSeverityTakesTheRuleTheEngineWouldChoose() {
        // Highest priority first; with the same priority, the highest id.
        when(incidentTypeRepository.findActiveRuleLevels()).thenReturn(List.of(
                rule("T", "A", 100, 1, 3),
                rule("T", "C", 100, 2, 2),
                rule("T", "B", 100, 2, 2),
                rule("T", "Z", 50, 3, 3)));

        IncidentTypeSummary type = catalogService.incidentTypes().getFirst();

        assertEquals(List.of("Regla A", "Regla C", "Regla A"), rulesOf(type));
    }
}
