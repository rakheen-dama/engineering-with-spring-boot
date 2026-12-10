package com.engineeringwithspringboot.apidesign.errors;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * One envelope for every failure: RFC 9457 problem details ({@code application/problem+json}) with the right
 * status, plus a {@code code} that clients branch on. 5xx details say nothing about our internals.
 */
@Component("problem-details")
class ProblemDetails implements ErrorStyle {

    @Override
    public ResponseEntity<Object> render(Failure failure, HttpHeaders headers, HttpServletRequest request) {
        var detail = failure.status().is5xxServerError() ? "Something went wrong on our side. It has been logged."
                : failure.detail();
        var problem = ProblemDetail.forStatusAndDetail(failure.status(), detail);
        problem.setType(URI.create("https://api.ewsb.test/problems/" + failure.code().toLowerCase().replace('_', '-')));
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", failure.code());
        failure.extra().forEach(problem::setProperty);
        return ResponseEntity.status(failure.status()).headers(headers).body(problem);
    }
}
