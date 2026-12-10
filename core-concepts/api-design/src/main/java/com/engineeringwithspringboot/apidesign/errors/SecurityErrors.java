package com.engineeringwithspringboot.apidesign.errors;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * 401 and 403 are decided in the security filters, before Spring MVC: this writes them in the same
 * {@link ErrorStyle} as everything else, with the {@code WWW-Authenticate} challenge RFC 6750 asks for.
 */
@Component
public class SecurityErrors implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final Map<String, ErrorStyle> styles;
    private final JsonMapper json;

    SecurityErrors(Map<String, ErrorStyle> styles, JsonMapper json) {
        this.styles = styles;
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(new Failure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED",
                "Send a bearer token or an API key", e, true, Map.of()), headers, request, response);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException e)
            throws IOException {
        write(new Failure(HttpStatus.FORBIDDEN, "FORBIDDEN", "Your role does not allow this", e, true, Map.of()),
                new HttpHeaders(), request, response);
    }

    /** Episode 9: a 429 in the same format, with the seconds to wait. */
    public void tooManyRequests(HttpServletRequest request, HttpServletResponse response, long retryAfterSeconds)
            throws IOException {
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        write(new Failure(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                "Too many requests; retry after %d s".formatted(retryAfterSeconds), null, false, Map.of()),
                headers, request, response);
    }

    private void write(Failure failure, HttpHeaders headers, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        var entity = ApiErrors.style(request, styles).render(failure, headers, request);
        response.setStatus(entity.getStatusCode().value());
        entity.getHeaders().forEach((name, values) -> values.forEach(v -> response.addHeader(name, v)));
        if (entity.getBody() == null) return;
        response.setContentType(entity.getBody() instanceof ProblemDetail
                ? MediaType.APPLICATION_PROBLEM_JSON_VALUE : MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), entity.getBody());
    }
}
