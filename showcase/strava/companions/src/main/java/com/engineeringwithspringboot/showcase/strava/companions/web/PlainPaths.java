package com.engineeringwithspringboot.showcase.strava.companions.web;

import com.engineeringwithspringboot.showcase.strava.companions.support.Refused.Code;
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
 * Only plain paths pass. Filters and routes look at the raw path, the dispatcher at a normalized one; a path with
 * {@code .} or {@code ..} segments, path parameters ({@code ;x=1}) or encoded dots ({@code %2e}) can read as one thing
 * to the first and another to the second. No API path has any of these, so such a request is refused with a 400
 * ProblemDetail before anything else looks at it. The gateway checks the same; this is for a
 * caller that isn't the gateway.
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
        } else {
            Problems.write(response, Code.PATH_NOT_PLAIN);
        }
    }
}
