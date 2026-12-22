package com.engineeringwithspringboot.showcase.strava.gateway;

import com.engineeringwithspringboot.showcase.strava.gateway.web.UpstreamErrors;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.RequestHttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * The identity headers of every forwarded request (contracts/README.md, "Who is calling"): what the client sent under
 * these names is dropped, whatever the route, and the gateway's own are set. The gateway applies it to all routes, so a
 * new one can't forget it, and one that never asked {@link AthleteSwitcher} who is calling fails.
 */
@Component
class OutboundHeaders implements RequestHttpHeadersFilter, Ordered {

    private static final String CALLER_TOKEN = "X-Caller-Token";
    private static final String ATHLETE_ID = "X-Athlete-Id";
    private static final List<String> NEVER_FORWARDED =
            List.of(AthleteSwitcher.HEADER, ATHLETE_ID, CALLER_TOKEN, HttpHeaders.COOKIE, HttpHeaders.AUTHORIZATION);
    private static final String CALLER = OutboundHeaders.class.getName() + ".caller";

    private final GatewayProperties properties;

    OutboundHeaders(GatewayProperties properties) {
        this.properties = properties;
    }

    /** A route's first step: refuses whoever it isn't for, and remembers who it is for. */
    static Function<ServerRequest, ServerRequest> onlyFor(Access access, AthleteSwitcher switcher) {
        return request -> {
            request.servletRequest().setAttribute(CALLER, switcher.caller(request.servletRequest(), access));
            return request;
        };
    }

    @Override
    public HttpHeaders apply(HttpHeaders sent, ServerRequest request) {
        if (!(request.servletRequest().getAttribute(CALLER) instanceof Optional<?> caller)) {
            throw new IllegalStateException("a route was reached without asking who is calling");
        }
        var headers = new HttpHeaders();
        headers.addAll(sent);
        NEVER_FORWARDED.forEach(headers::remove);

        var service = request.servletRequest().getAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR).toString().split(":", 2)[0];
        headers.set(CALLER_TOKEN, properties.services().get(service).token());
        caller.ifPresent(id -> headers.set(ATHLETE_ID, id.toString()));
        // Spring Cloud Gateway drops the length and sends chunks, and a body that breaks off would arrive as a whole, shorter one.
        long length = request.servletRequest().getContentLengthLong();
        if (length > 0) {
            headers.setContentLength(length);
        }
        UpstreamErrors.asking(request.servletRequest());
        return headers;
    }

    /** Last: nothing changes the headers after this. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
