package com.engineeringwithspringboot.paymentsystem.payments.web;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException e) {
        return error(e.status(), e.type(), e.getMessage());
    }

    /** The pool had no connection free within its timeout (episode 5: they were all held across network calls). */
    @ExceptionHandler(CannotGetJdbcConnectionException.class)
    ResponseEntity<Map<String, Object>> noConnection(CannotGetJdbcConnectionException e) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "database_busy", "no database connection available");
    }

    private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String type, String message) {
        return ResponseEntity.status(status).body(Map.of("error", Map.of("type", type, "message", message)));
    }
}
