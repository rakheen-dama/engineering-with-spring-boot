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
 * ❌ Episode 8. One response cache for the whole shop API, catalog and carts alike. The gateway's cache key
 * is the route, the URI, {@code Authorization}, cookies and any {@code Vary} headers. A cart is chosen by
 * {@code X-Api-Key}, which is none of those, and the cart service sends no {@code Cache-Control}: the first
 * caller's cart is served to everyone, and nobody sees their own change for a minute.
 */
@Component("cache-route")
class CacheRoute implements GatewayStrategy {

    private final Backends backends;

    CacheRoute(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        var cache = localResponseCache(Duration.ofMinutes(1));
        return route("cache-route.catalog")
                .route(path("/catalog/**"), http())
                .before(uri(backends.uri("catalog")))
                .filter(cache)
                .build()
            .and(route("cache-route.cart")
                .route(path("/cart/**").or(path("/cart")), http())
                .before(uri(backends.uri("cart")))
                .filter(cache)
                .build());
    }
}
