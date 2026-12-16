package com.engineeringwithspringboot.paymentsystem.payments.web;

import org.springframework.http.HttpStatus;

/** An error the API reports as {@code {"error": {"type": ..., "message": ...}}} with its status. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String type;

    public ApiException(HttpStatus status, String type, String message) {
        super(message);
        this.status = status;
        this.type = type;
    }

    public HttpStatus status() {
        return status;
    }

    public String type() {
        return type;
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "resource_missing", what + " not found");
    }

    public static ApiException conflict(String type, String message) {
        return new ApiException(HttpStatus.CONFLICT, type, message);
    }

    public static ApiException invalid(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", message);
    }
}
