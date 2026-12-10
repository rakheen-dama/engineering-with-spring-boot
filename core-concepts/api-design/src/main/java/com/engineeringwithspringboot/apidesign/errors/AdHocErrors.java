package com.engineeringwithspringboot.apidesign.errors;

import jakarta.servlet.http.HttpServletRequest;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * ❌ What grows when nobody decides: our own errors come back as {@code 200 {"success": false, ...}} (a cache or a
 * retrying client takes that as success), unexpected ones as a 500 carrying the exception's text, and whatever
 * Spring rejects keeps Spring Boot's default shape. Three shapes, no stable code, internals on display.
 */
@Component("ad-hoc")
class AdHocErrors implements ErrorStyle {

    @Override
    public ResponseEntity<Object> render(Failure failure, HttpHeaders headers, HttpServletRequest request) {
        if (failure.framework()) {
            var body = new LinkedHashMap<String, Object>();
            body.put("timestamp", OffsetDateTime.now().toString());
            body.put("status", failure.status().value());
            body.put("error", HttpStatus.valueOf(failure.status().value()).getReasonPhrase());
            body.put("path", request.getRequestURI());
            return ResponseEntity.status(failure.status()).headers(headers).body(body);
        }
        if (failure.status().is5xxServerError()) {
            return ResponseEntity.status(failure.status()).body(Map.of("error", String.valueOf(failure.cause())));
        }
        return ResponseEntity.ok(Map.of("success", false, "message", failure.detail()));
    }
}
