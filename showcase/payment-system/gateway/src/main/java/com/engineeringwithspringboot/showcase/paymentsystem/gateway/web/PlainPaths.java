package com.engineeringwithspringboot.showcase.paymentsystem.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only plain paths pass. A signature covers the path as it was sent, the login rules and the routes read it decoded,
 * and the service behind may tidy it up once more: a path that could read as two things is refused before any of them
 * sees it. Nowhere dot segments, {@code ;}, {@code //} or an encoded dot; nothing encoded in the first segment, which
 * says whose rules apply; and under {@code /v1} nothing encoded at all. What Spring Security's firewall turns down
 * besides is answered here too. An address with a card number in it goes no further either: every service behind would
 * write it to its traces. Runs after {@link TraceIdFilter}, so a refusal carries {@code X-Trace-Id}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
class PlainPaths extends OncePerRequestFilter implements RequestRejectedHandler {

    static boolean plain(String rawPath) {
        if (rawPath.indexOf(';') >= 0 || rawPath.contains("//") || rawPath.toLowerCase(Locale.ROOT).contains("%2e")) {
            return false;
        }
        var segments = rawPath.split("/", -1);
        for (var segment : segments) {
            if (segment.equals(".") || segment.equals("..")) {
                return false;
            }
        }
        var first = segments.length > 1 ? segments[1] : "";
        return first.equals("v1") ? rawPath.indexOf('%') < 0 : first.indexOf('%') < 0;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var query = request.getQueryString();
        if (CardNumbers.in(request.getRequestURI()) || query != null && CardNumbers.in(query)) {
            Problems.write(response, HttpStatus.BAD_REQUEST, "invalid-request",
                    "a card number must never be part of an address: addresses are written to logs");
        } else if (plain(request.getRequestURI())) {
            chain.doFilter(request, response);
        } else {
            Problems.write(response, HttpStatus.BAD_REQUEST, "path-not-plain",
                    "the path has dot segments, path parameters, empty segments or characters that are encoded");
        }
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, RequestRejectedException rejected)
            throws IOException {
        if (request.getRequestURI().indexOf('%') >= 0) {
            Problems.write(response, HttpStatus.BAD_REQUEST, "path-not-plain",
                    "the path has encoded characters that no path here has");
        } else {
            Problems.write(response, HttpStatus.BAD_REQUEST, "invalid-request",
                    "the method or a header has characters that aren't accepted");
        }
    }
}
