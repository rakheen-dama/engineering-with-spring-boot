package com.engineeringwithspringboot.showcase.paymentsystem.shop.web;

import com.engineeringwithspringboot.showcase.paymentsystem.shop.demo.RequestLog;
import com.engineeringwithspringboot.showcase.paymentsystem.shop.demo.RequestLog.Received;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.Locale;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Keeps every request in the {@link RequestLog}, whole, before anything handles it: also one that is refused later, or
 * whose body nothing reads. Not the gateway's own calls, which carry a caller token and no customer's data.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 6)
class RecordRequests extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RecordRequests.class);

    private final RequestLog requests;

    RecordRequests(RequestLog requests) {
        this.requests = requests;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/demo/") || request.getRequestURI().startsWith("/v3/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        byte[] body;
        try {
            body = request.getInputStream().readAllBytes();
        } catch (BodyLimit.TooLarge e) {
            BodyLimit.refuse(response);
            return;
        }
        var headers = new TreeMap<String, String>();
        for (var name : Collections.list(request.getHeaderNames())) {
            headers.put(name.toLowerCase(Locale.ROOT), String.join(", ", Collections.list(request.getHeaders(name))));
        }
        var query = request.getQueryString() == null ? "" : "?" + request.getQueryString();
        try {
            requests.add(new Received(Instant.now(), request.getMethod(), request.getRequestURI() + query, headers,
                    new String(body, StandardCharsets.UTF_8)));
        } catch (DataAccessException e) {
            log.warn("a request wasn't recorded: {}", e.getClass().getSimpleName());
        }
        chain.doFilter(new Replayed(request, body), response);
    }

    /** The request with the body that has been read already. */
    private static final class Replayed extends HttpServletRequestWrapper {

        private final ByteArrayInputStream body;

        Replayed(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = new ByteArrayInputStream(body);
        }

        @Override
        public ServletInputStream getInputStream() {
            return new ServletInputStream() {
                @Override
                public int read() {
                    return body.read();
                }

                @Override
                public boolean isFinished() {
                    return body.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }
    }
}
