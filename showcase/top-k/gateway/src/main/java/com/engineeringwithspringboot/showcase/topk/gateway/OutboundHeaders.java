package com.engineeringwithspringboot.showcase.topk.gateway;

import com.engineeringwithspringboot.showcase.topk.gateway.support.Route;
import com.engineeringwithspringboot.showcase.topk.gateway.web.UpstreamErrors;
import java.util.List;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.RequestHttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * The headers of every forwarded request (contracts/README.md, "Who owns what"): what the client sent as a caller token, a
 * cookie or a pass is dropped, and the gateway's own token is set. The gateway applies it to all routes, so a new one can't
 * forget it. A desk's pass goes on, unread, on the one route where loan-ingest checks it.
 */
@Component
class OutboundHeaders implements RequestHttpHeadersFilter, Ordered {

    private static final String CALLER_TOKEN = "X-Caller-Token";

    private final GatewayProperties properties;

    OutboundHeaders(GatewayProperties properties) {
        this.properties = properties;
    }

    @Override
    public HttpHeaders apply(HttpHeaders sent, ServerRequest request) {
        var servlet = request.servletRequest();
        var headers = new HttpHeaders();
        headers.addAll(sent);
        List.of(CALLER_TOKEN, HttpHeaders.COOKIE).forEach(headers::remove);
        if (!Routes.HANDING_IN.equals(Route.id(servlet))) {
            headers.remove(HttpHeaders.AUTHORIZATION);
        }
        headers.set(CALLER_TOKEN, properties.services().get(Route.service(servlet)).token());
        // Spring Cloud Gateway drops the length and sends chunks, and a body that breaks off would arrive as a whole, shorter one.
        long length = servlet.getContentLengthLong();
        if (length > 0) {
            headers.setContentLength(length);
        }
        UpstreamErrors.asking(servlet);
        return headers;
    }

    /** Last: nothing changes the headers after this. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
