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
 * ✅ Episode 4. The allowlist checks the entry nginx appended, the only one written by a machine the
 * operator runs, and only on a connection that really comes from nginx. Tomcat's RemoteIpValve
 * ({@code internal-proxies}) does the same; Spring Cloud Gateway WebFlux's
 * {@code XForwardedRemoteAddressResolver.maxTrustedIndex(1)} counts from the right the same way.
 */
@Component("trusted-hops")
class TrustedHops implements GatewayStrategy {

    private final Backends backends;
    private final AdminProperties admin;

    TrustedHops(Backends backends, AdminProperties admin) {
        this.backends = backends;
        this.admin = admin;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("trusted-hops.admin")
                .route(path("/admin/**"), http())
                .before(uri(backends.uri("admin")))
                .filter(IpAllowlist.allow(admin.allowedNetworks(), ClientIp.trustedHops(admin.proxyNetworks(), admin.trustedProxies())))
                .build();
    }
}
