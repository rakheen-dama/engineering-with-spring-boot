package com.engineeringwithspringboot.digitalwallet.funding.web;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;

@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e) {
        return error(e.status(), e.type(), e.getMessage());
    }

    /** The wallet or the network couldn't be reached within the timeout and retries: try again (same key). */
    @ExceptionHandler(RestClientException.class)
    ResponseEntity<Map<String, Object>> downstream(RestClientException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "downstream_unavailable", e.getMessage());
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message) {
        return ResponseEntity.status(status).body(Map.of("error", Map.of("type", type, "message", String.valueOf(message))));
    }
}
