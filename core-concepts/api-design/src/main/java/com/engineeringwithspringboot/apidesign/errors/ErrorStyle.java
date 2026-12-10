package com.engineeringwithspringboot.apidesign.errors;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

/**
 * Episode 6: how failures look to clients. Beans are named by {@code ?errors=} (a separate parameter: errors cut
 * across every endpoint, and {@code ?strategy=} already belongs to each endpoint's own episode).
 */
public interface ErrorStyle {

    String PARAMETER = "errors";
    String DEFAULT = "problem-details";

    ResponseEntity<Object> render(Failure failure, HttpHeaders headers, HttpServletRequest request);
}
