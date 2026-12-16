package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.exception.InvalidRequestException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncidentSortTest {

    @ParameterizedTest
    @EnumSource(IncidentSort.Field.class)
    void everyFieldIsReadInBothDirections(IncidentSort.Field field) {
        IncidentSort ascending = IncidentSort.parse(field.parameter() + ",asc");
        IncidentSort descending = IncidentSort.parse(field.parameter() + ",desc");

        assertEquals(field, ascending.field());
        assertFalse(ascending.descending());
        assertEquals(field, descending.field());
        assertTrue(descending.descending());
        assertEquals(field.name(), descending.fieldKey());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void withoutSortTheLatestDetectionGoesFirst(String value) {
        IncidentSort sort = IncidentSort.parse(value);

        assertEquals(IncidentSort.LATEST_DETECTION, sort);
        assertNull(sort.fieldKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "source,asc", "severity", "severity,", "severity,up", "severity,DESC",
            "SEVERITY,asc", "zone_name,asc", "severity,asc,id", ",asc",
            "severity ,asc", "MATCH (n) DETACH DELETE n,asc"})
    void anythingElseIsRejected(String value) {
        InvalidRequestException exception = assertThrows(InvalidRequestException.class,
                () -> IncidentSort.parse(value));

        assertEquals("Orden no válido. Usa campo,asc o campo,desc con uno de estos campos: "
                        + "severity, zoneName, status, detectionCount, assignedResources, "
                        + "lastDetectedAt, closedAt",
                exception.getMessage());
    }
}
