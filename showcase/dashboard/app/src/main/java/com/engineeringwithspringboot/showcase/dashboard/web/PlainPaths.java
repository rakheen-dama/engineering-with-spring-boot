package com.engineeringwithspringboot.showcase.dashboard.web;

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
 * Only plain paths reach the handlers (showcase/CLAUDE.md, "Production defaults"): a raw path with {@code .} or
 * {@code ..} segments, path parameters ({@code ;x}) or encoded dots ({@code %2e}) is refused with a 400 ProblemDetail.
 * App ids come from the path, so nothing that normalizes into another path may get that far. (An encoded slash is
 * refused earlier, by Tomcat: {@link ProblemReportValve}.)
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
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
        RequestGuard.refuse(response, 400, "Bad Request", "the path has dot segments, path parameters or encoded dots");
    }
}
