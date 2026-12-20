package com.engineeringwithspringboot.showcase.strava.gateway.web;

import com.engineeringwithspringboot.showcase.strava.gateway.support.Refused.Code;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * How large a request may be: 512 KB where points are saved, 64 KB anywhere else. It is judged by the length the request
 * states, before a byte of it is read; one that states none is 411. Bodies are passed on as they come, never held here:
 * whole ones of 512 KB, one per request, would fill the heap.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 4)
class BodyLimit extends OncePerRequestFilter {

    /** PlainPaths ran before: what is compared here can't be read in another way. */
    private static final Pattern POINTS = Pattern.compile("/api/athletes/[^/]+/activities/[^/]+/points/[^/]+");

    private final long limit;
    private final long pointsLimit;

    BodyLimit(@Value("${api.max-body-size}") DataSize limit, @Value("${api.max-points-body-size}") DataSize pointsLimit) {
        this.limit = limit.toBytes();
        this.pointsLimit = pointsLimit.toBytes();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
            Problems.write(response, Code.LENGTH_REQUIRED);
            return;
        }
        var points = request.getMethod().equals("PUT") && POINTS.matcher(request.getRequestURI()).matches();
        if (request.getContentLengthLong() > (points ? pointsLimit : limit)) {
            Problems.write(response, Code.BODY_TOO_LARGE);
            return;
        }
        // Once the stream has been asked for, Tomcat never takes a form's body for parameters: it stays a body.
        request.getInputStream();
        chain.doFilter(request, response);
    }
}
