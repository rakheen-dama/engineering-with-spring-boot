package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth.Caller;
import java.util.List;
import java.util.function.Function;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.cloud.gateway.server.mvc.filter.HttpHeadersFilter.RequestHttpHeadersFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;

/**
 * The identity headers of every forwarded request (contracts/README.md, "Who is calling"): what the client sent under
 * these names is dropped, whatever the route, and the gateway's own are set. The gateway applies it to all routes, so a
 * new one can't forget it; one that doesn't say whose requests it forwards fails.
 */
@Component
class OutboundHeaders implements RequestHttpHeadersFilter, Ordered {

    private static final String CALLER_TOKEN = "X-Caller-Token";
    private static final String MERCHANT_ID = "X-Merchant-Id";
    private static final String USER = "X-User";
    private static final List<String> NEVER_FORWARDED = List.of(CALLER_TOKEN, MERCHANT_ID, USER, "Cookie", "Authorization",
            "X-Api-Key", "X-Signature", "X-Nonce", "X-Timestamp");
    private static final String ON_BEHALF_OF = OnBehalfOf.class.getName();

    private final GatewayProperties properties;

    OutboundHeaders(GatewayProperties properties) {
        this.properties = properties;
    }

    static Function<ServerRequest, ServerRequest> onBehalfOf(OnBehalfOf whose) {
        return request -> {
            request.servletRequest().setAttribute(ON_BEHALF_OF, whose);
            return request;
        };
    }

    @Override
    public HttpHeaders apply(HttpHeaders sent, ServerRequest request) {
        var headers = new HttpHeaders();
        headers.addAll(sent);
        NEVER_FORWARDED.forEach(headers::remove);

        var service = request.servletRequest().getAttribute(MvcUtils.GATEWAY_ROUTE_ID_ATTR).toString().split(":", 2)[0];
        headers.set(CALLER_TOKEN, properties.services().get(service).token());
        var caller = caller();
        switch ((OnBehalfOf) request.servletRequest().getAttribute(ON_BEHALF_OF)) {
            case NOBODY -> { }
            case MERCHANT_API -> {
                require(caller != null && caller.username() == null && caller.merchantId() != null);
                headers.set(MERCHANT_ID, caller.merchantId());
            }
            case MERCHANT_STAFF -> {
                require(caller != null && caller.username() != null && caller.merchantId() != null);
                headers.set(USER, caller.username());
                headers.set(MERCHANT_ID, caller.merchantId());
            }
            case STAFF -> {
                require(caller != null && caller.username() != null);
                headers.set(USER, caller.username());
                if (caller.merchantId() != null) {
                    headers.set(MERCHANT_ID, caller.merchantId());
                }
            }
            case OPERATOR_STAFF -> {
                require(operator(caller));
                headers.set(USER, caller.username());
            }
            case OUTSIDE_WORLD -> require(operator(caller));
        }
        return headers;
    }

    private static boolean operator(Caller caller) {
        return caller != null && caller.username() != null && caller.merchantId() == null;
    }

    private static void require(boolean known) {
        if (!known) {
            throw new IllegalStateException("a route was reached without the login it needs");
        }
    }

    private static Caller caller() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Caller caller ? caller : null;
    }

    /** Last: nothing changes the headers after this. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
