package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only plain paths pass. The routes read a path decoded, and the service behind may
 * tidy it up once more: a path that could read as two things is refused before any of them sees it. Nowhere dot
 * segments, {@code ;}, {@code //} or an encoded dot; nothing encoded in the first segment, which says whose rules apply;
 * and under {@code /v1} and {@code /api} nothing encoded at all, because no id needs it. Runs after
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
        return (api(rawPath) ? rawPath : first(segments)).indexOf('%') < 0;
    }

    /** Whether it is the API's and not the UI's. */
    static boolean api(String rawPath) {
        var first = first(rawPath.split("/", 3));
        return first.equals("api") || first.equals("v1");
    }

    private static String first(String[] segments) {
        return segments.length > 1 ? segments[1] : "";
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (plain(request.getRequestURI())) {
            chain.doFilter(request, response);
        } else {
            Problems.write(response, Code.PATH_NOT_PLAIN);
        }
    }
}
