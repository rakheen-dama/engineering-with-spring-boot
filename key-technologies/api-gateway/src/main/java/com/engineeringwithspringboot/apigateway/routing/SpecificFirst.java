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
 * ✅ Episode 1. The same three routes, most specific first: a path with more segments, then a path plus
 * a header, then the catch-all. The route table is the gateway's data model, and its order is part of it.
 */
@Component("specific-first")
class SpecificFirst implements GatewayStrategy {

    private final Backends backends;

    SpecificFirst(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("specific-first.invoice")
                .route(path("/orders/{id}/invoice"), http())
                .before(uri(backends.uri("billing")))
                .build()
            .and(route("specific-first.orders-v2")
                .route(path("/orders/**").and(header("X-Api-Version", "2")), http())
                .before(uri(backends.uri("orders-v2")))
                .build())
            .and(route("specific-first.orders")
                .route(path("/orders/**"), http())
                .before(uri(backends.uri("orders")))
                .build());
    }
}
