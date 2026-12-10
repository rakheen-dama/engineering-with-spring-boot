package com.engineeringwithspringboot.apigateway.sharedcache;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/** The catalog's two routes, the same for every caching strategy: reads through the cache, writes evict. */
final class CatalogRoutes {

    private CatalogRoutes() {
    }

    static RouterFunction<ServerResponse> cached(String strategy, Backends backends, ResponseCaching caching) {
        return route(strategy + ".catalog-read")
                .GET("/catalog/items/**", http())
                .before(uri(backends.uri("catalog")))
                .filter(caching.reads())
                .build()
            .and(route(strategy + ".catalog-write")
                .PUT("/catalog/items/**", http())
                .before(uri(backends.uri("catalog")))
                .filter(caching.writes())
                .build());
    }
}
