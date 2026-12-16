package com.engineeringwithspringboot.newsaggregator.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Four routes, by owner. Nothing else is routed: the services' {@code /internal/**}, ingestion's publisher
 * registration and the actuators stay off the edge. Timeouts: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("feed")
                .route(path("/feed"), http())
                .before(uri(services.feed()))
                .build()
            .and(route("click")
                .route(path("/articles/{id}"), http())
                .before(uri(services.feed()))
                .build())
            .and(route("websub")
                .route(path("/websub/{publisherId}"), http())
                .before(uri(services.ingestion()))
                .build())
            .and(route("thumbnails-from-database")     // episode 7b's db-blob ❌ option only
                .route(path("/thumbnails/{articleId}/{size}"), http())
                .before(uri(services.media()))
                .build());
    }
}
