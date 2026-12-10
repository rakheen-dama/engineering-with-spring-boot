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
 * ✅ Episode 3. The same check, but the gateway <em>sets</em> {@code X-User-Id}, replacing whatever the
 * client sent. Identity headers are the gateway's to write; the backend can trust them only because of
 * that.
 */
@Component("jwt")
class Jwt implements GatewayStrategy {

    private final Backends backends;
    private final IdentityProvider idp;

    Jwt(Backends backends, IdentityProvider idp) {
        this.backends = backends;
        this.idp = idp;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("jwt.me")
                .route(path("/me/**"), http())
                .before(uri(backends.uri("users")))
                .filter(authenticate(idp.decoder(),
                        (request, user) -> ServerRequest.from(request).headers(h -> h.set(USER_HEADER, user)).build()))
                .build();
    }
}
