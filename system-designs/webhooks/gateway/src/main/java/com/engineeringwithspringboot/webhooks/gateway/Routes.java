package com.engineeringwithspringboot.webhooks.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Three routes, one per owner. Everything is under {@code /accounts/{accountId}}; nothing else is routed, so the
 * services' {@code /internal/**} lookups and actuator endpoints stay off the edge. Timeouts:
 * {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("orders")
                .route(path("/accounts/{accountId}/orders/**"), http())
                .before(uri(services.orders()))
                .build()
            .and(route("endpoints")
                .route(path("/accounts/{accountId}/endpoints/**"), http())
                .before(uri(services.subscriptions()))
                .build())
            .and(route("deliveries")
                .route(path("/accounts/{accountId}/deliveries/**"), http())
                .before(uri(services.delivery()))
                .build());
    }
}
