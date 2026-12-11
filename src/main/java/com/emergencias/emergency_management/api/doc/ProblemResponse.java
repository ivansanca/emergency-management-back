package com.emergencias.emergency_management.api.doc;

import io.swagger.v3.oas.annotations.media.Schema;

import java.net.URI;

/**
 * Error body of the API in the OpenAPI contract: the fields that Spring
 * writes for a {@code ProblemDetail} (RFC 9457).
 * <p>
 * It is only documentation. The handlers return {@code ProblemDetail}, whose
 * extra fields are serialized at the top level, while its schema would show
 * them inside a {@code properties} map that never appears in the JSON.
 */
@Schema(name = ProblemResponse.SCHEMA_NAME,
        description = "Error en formato Problem Details (RFC 9457).")
public record ProblemResponse(
        URI type,
        String title,
        int status,
        String detail,
        URI instance
) {

    public static final String SCHEMA_NAME = "Problem";
}
