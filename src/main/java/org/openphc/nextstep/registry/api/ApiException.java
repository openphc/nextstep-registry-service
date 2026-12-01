package org.openphc.nextstep.registry.api;

public class ApiException extends RuntimeException {

    public final ApiError error;

    public ApiException(ApiError error) {
        super(error.name());
        this.error = error;
    }
}
