package com.engineeringwithspringboot.apigateway.clientip;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 4. The allowlist checks the first {@code X-Forwarded-For} entry. A client outside the office
 * sends an office address in {@code X-Forwarded-For}, nginx appends the client's real address after it, and the
 * gateway believes the part the client wrote.
 */
@Component("leftmost-xff")
class LeftmostXff implements GatewayStrategy {

    private final Backends backends;
    private final AdminProperties admin;

    LeftmostXff(Backends backends, AdminProperties admin) {
        this.backends = backends;
        this.admin = admin;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("leftmost-xff.admin")
                .route(path("/admin/**"), http())
                .before(uri(backends.uri("admin")))
                .filter(IpAllowlist.allow(admin.allowedNetworks(), ClientIp.leftmostForwardedFor()))
                .build();
    }
}
