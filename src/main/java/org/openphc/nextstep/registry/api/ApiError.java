package org.openphc.nextstep.registry.api;

import org.springframework.http.HttpStatus;

/**
 * Error codes for the SPICE-style error body (OPHC-184), numbered as in user-service:
 * the HTTP class first, then a running number.
 */
public enum ApiError {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, 4001, "The request is not valid."),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, 4013, "Log in again."),
    FORBIDDEN(HttpStatus.FORBIDDEN, 4032, "Not allowed."),
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, 4042, "No such member within your reach."),
    INTERNAL(HttpStatus.INTERNAL_SERVER_ERROR, 5000, "Something went wrong.");

    public final HttpStatus status;
    public final int code;
    public final String message;

    ApiError(HttpStatus status, int code, String message) {
        this.status = status;
        this.code = code;
        this.message = message;
    }
}
