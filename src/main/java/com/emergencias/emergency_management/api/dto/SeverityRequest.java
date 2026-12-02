package com.emergencias.emergency_management.api.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Request body to change the severity of an incident. The value is checked
 * by the service, with the same rules and messages as a new incident, so it
 * has no validation annotations.
 */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class SeverityRequest {

    private Integer severity;
}
