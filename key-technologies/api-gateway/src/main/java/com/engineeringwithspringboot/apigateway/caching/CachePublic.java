package com.engineeringwithspringboot.apigateway.caching;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.ResponseCacheFilterFunctions.localResponseCache;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import java.time.Duration;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 8. Only the catalog is cached: the same answer for every caller, and the catalog service says
 * so ({@code Cache-Control: public}). Carts are per caller and always go to the cart service.
 */
@Component("cache-public")
class CachePublic implements GatewayStrategy {

    private final Backends backends;

    CachePublic(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("cache-public.catalog")
                .route(path("/catalog/**"), http())
                .before(uri(backends.uri("catalog")))
                .filter(localResponseCache(Duration.ofMinutes(1)))
                .build()
            .and(route("cache-public.cart")
                .route(path("/cart/**").or(path("/cart")), http())
                .before(uri(backends.uri("cart")))
                .build());
    }
}
