package com.engineeringwithspringboot.showcase.digitalwallet.gateway.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only plain paths pass. The rules about who may do what and the routes read a path decoded, and the service behind may
 * tidy it up once more: a path that could read as two things is refused before any of them sees it. Nowhere dot
 * segments, {@code ;}, {@code //} or an encoded dot; nothing encoded in the first segment, which says whose rules apply;
 * and under {@code /api} and {@code /webhooks} nothing encoded at all, because no id or handle needs it. Runs after
 * {@link TraceIdFilter}, so a refusal carries {@code X-Trace-Id}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 3)
class PlainPaths extends OncePerRequestFilter {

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
        var exact = first.equals("api") || first.equals("webhooks");
        return (exact ? rawPath : first).indexOf('%') < 0;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (plain(request.getRequestURI())) {
            chain.doFilter(request, response);
        } else {
            Problems.write(response, HttpStatus.BAD_REQUEST, "path-not-plain",
                    "the path has dot segments, path parameters, empty segments or characters that are encoded");
        }
    }
}
