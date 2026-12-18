package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only plain paths pass. Filters and routes look at the raw path, the dispatcher at a normalized one; a path with
 * {@code .} or {@code ..} segments, path parameters ({@code ;x=1}) or encoded dots ({@code %2e}) can read as one thing
 * to the first and another to the second. No API path has any of these, so such a request is refused with a 400
 * ProblemDetail before anything else looks at it. Runs after {@link TraceIdFilter}, so the
 * refusal carries {@code X-Trace-Id}. (Signed paths under {@code /v1} are stricter still: contracts/README.md.)
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
class PlainPaths extends OncePerRequestFilter {

    static boolean plain(String rawPath) {
        if (rawPath.indexOf(';') >= 0 || rawPath.toLowerCase(Locale.ROOT).contains("%2e")) {
            return false;
        }
        for (var segment : rawPath.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (plain(request.getRequestURI())) {
            chain.doFilter(request, response);
            return;
        }
        response.setStatus(HttpStatus.BAD_REQUEST.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Bad Request\",\"status\":400,"
                + "\"detail\":\"the path has dot segments, path parameters or encoded dots\",\"code\":\"path-not-plain\"}");
    }
}
