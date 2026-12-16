package com.engineeringwithspringboot.digitalwallet.wallet.web;

import org.springframework.http.HttpStatus;

/** An answer other than success, with a machine-readable type ({@code insufficient_funds}, ...). */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String type;

    public ApiException(HttpStatus status, String type, String message) {
        super(message);
        this.status = status;
        this.type = type;
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, "not_found", message);
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_request", message);
    }

    public static ApiException unprocessable(String type, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, type, message);
    }

    public static ApiException conflict(String type, String message) {
        return new ApiException(HttpStatus.CONFLICT, type, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String type() {
        return type;
    }
}
