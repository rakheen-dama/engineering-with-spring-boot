package com.engineeringwithspringboot.showcase.topk.gateway.web;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.gateway.support.Route;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * How large a request may be ({@code api.max-body-size}). It is judged by the length the request
 * states, before a byte of it is read; one that states none is a 400. Bodies are passed on as they come, never held
 * here.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
class BodyLimit extends OncePerRequestFilter {

    private final long limit;

    BodyLimit(@Value("${api.max-body-size}") DataSize limit) {
        this.limit = limit.toBytes();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null || handingIn(request) && request.getContentLengthLong() < 0) {
            Problems.invalid(response, HttpHeaders.CONTENT_LENGTH, "must say how long the body is");
            return;
        }
        if (request.getContentLengthLong() > limit) {
            Problems.write(response, Code.BODY_TOO_LARGE);
            return;
        }
        // Once the stream has been asked for, Tomcat never takes a form's body for parameters: it stays a body.
        request.getInputStream();
        chain.doFilter(request, response);
    }

    private static boolean handingIn(HttpServletRequest request) {
        return request.getMethod().equals("POST") && request.getRequestURI().equals(Route.LOANS);
    }
}
