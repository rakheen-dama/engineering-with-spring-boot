package com.engineeringwithspringboot.apigateway.auth;

import static com.engineeringwithspringboot.apigateway.auth.BearerToken.USER_HEADER;
import static com.engineeringwithspringboot.apigateway.auth.BearerToken.authenticate;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 3. The token is checked, and the user is <em>added</em> as {@code X-User-Id}. But the gateway
 * forwards every header the client sent, so a client's own {@code X-User-Id: admin} goes first, and a
 * backend reading the first value believes it.
 */
@Component("forward-identity-header")
class ForwardIdentityHeader implements GatewayStrategy {

    private final Backends backends;
    private final IdentityProvider idp;

    ForwardIdentityHeader(Backends backends, IdentityProvider idp) {
        this.backends = backends;
        this.idp = idp;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("forward-identity-header.me")
                .route(path("/me/**"), http())
                .before(uri(backends.uri("users")))
                .filter(authenticate(idp.decoder(),
                        (request, user) -> ServerRequest.from(request).header(USER_HEADER, user).build()))
                .build();
    }
}
