package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import java.util.List;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.ResponseHttpHeadersFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * What the gateway says itself ({@link PageHeaders}, {@link TraceIdFilter}) is said once: the same header in a service's
 * answer would be added to it, and the browser would have two.
 */
@Component
class AnswerHeaders implements ResponseHttpHeadersFilter {

    private static final List<String> THE_GATEWAYS = List.of("Content-Security-Policy", "X-Content-Type-Options",
            "X-Frame-Options", "Referrer-Policy", "Permissions-Policy", "Cache-Control", TraceIdFilter.HEADER);

    @Override
    public HttpHeaders apply(HttpHeaders answered, ServerResponse response) {
        var headers = new HttpHeaders();
        headers.addAll(answered);
        THE_GATEWAYS.forEach(headers::remove);
        return headers;
    }
}
