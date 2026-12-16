package com.emergencias.emergency_management.service;

import com.emergencias.emergency_management.exception.InvalidRequestException;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * The order of the incident list a client asks for, written
 * {@code field,asc} or {@code field,desc}, or no order at all (the latest
 * detection first, which Situación relies on).
 * <p>
 * The field is one of a closed list. The query receives the name of the
 * constant as a parameter and picks a sort key written in it: the text of the
 * client never becomes part of the query.
 *
 * @param field      the field, or {@code null} for the usual order
 * @param descending whether the field goes from the highest value down
 */
public record IncidentSort(Field field, boolean descending) {

    /** The latest detection first, as without a sort parameter. */
    public static final IncidentSort LATEST_DETECTION = new IncidentSort(null, false);

    /** The fields a client can sort by, by their name in the API. */
    public enum Field {
        SEVERITY("severity"),
        ZONE_NAME("zoneName"),
        STATUS("status"),
        DETECTION_COUNT("detectionCount"),
        ASSIGNED_RESOURCES("assignedResources"),
        LAST_DETECTED_AT("lastDetectedAt"),
        CLOSED_AT("closedAt");

        private final String parameter;

        Field(String parameter) {
            this.parameter = parameter;
        }

        public String parameter() {
            return parameter;
        }
    }

    private static final String ALLOWED_FIELDS = Arrays.stream(Field.values())
            .map(Field::parameter)
            .collect(Collectors.joining(", "));

    /**
     * The order of a {@code sort} parameter. Missing or blank, the usual order.
     *
     * @throws InvalidRequestException if the field is not one of the list or
     *                                 the direction is not asc or desc
     */
    public static IncidentSort parse(String value) {
        if (value == null || value.isBlank()) {
            return LATEST_DETECTION;
        }
        String[] parts = value.split(",", -1);
        Field field = parts.length == 2 ? fieldNamed(parts[0]) : null;
        if (field == null || !(parts[1].equals("asc") || parts[1].equals("desc"))) {
            throw new InvalidRequestException(
                    "Orden no válido. Usa campo,asc o campo,desc con uno de estos campos: "
                            + ALLOWED_FIELDS);
        }
        return new IncidentSort(field, parts[1].equals("desc"));
    }

    /** Name of the field for the query, or {@code null} for the usual order. */
    public String fieldKey() {
        return field == null ? null : field.name();
    }

    private static Field fieldNamed(String parameter) {
        return Arrays.stream(Field.values())
                .filter(candidate -> candidate.parameter().equals(parameter))
                .findFirst()
                .orElse(null);
    }
}
