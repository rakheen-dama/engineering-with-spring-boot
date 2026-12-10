package com.engineeringwithspringboot.apigateway.routing;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.header;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 1. The broad route is declared first. The gateway tries routes in order and takes the first
 * match, so {@code /orders/**} swallows the invoice route and the version-2 route below it.
 */
@Component("catch-all-first")
class CatchAllFirst implements GatewayStrategy {

    private final Backends backends;

    CatchAllFirst(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("catch-all-first.orders")
                .route(path("/orders/**"), http())
                .before(uri(backends.uri("orders")))
                .build()
            .and(route("catch-all-first.invoice")
                .route(path("/orders/{id}/invoice"), http())
                .before(uri(backends.uri("billing")))
                .build())
            .and(route("catch-all-first.orders-v2")
                .route(path("/orders/**").and(header("X-Api-Version", "2")), http())
                .before(uri(backends.uri("orders-v2")))
                .build());
    }
}
