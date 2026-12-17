package com.engineeringwithspringboot.topk.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.method;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Two routes, by owner: views in, top-K out. Nothing else is routed: counter-service has no public API at all, and
 * the services' {@code /internal/**} and actuators stay off the edge. Timeouts: {@code spring.http.clients.*} in
 * gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("views")
                .route(method(HttpMethod.POST).and(path("/v1/views")), http())
                .before(uri(services.ingest()))
                .build()
            .and(route("top-k")
                .route(method(HttpMethod.GET).and(path("/v1/views/top-k")), http())
                .before(uri(services.topk()))
                .build());
    }
}
