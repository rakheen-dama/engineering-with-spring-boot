package com.engineeringwithspringboot.strava.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.requestSize;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Three routes, by owner, the most specific first: an athlete's {@code live} resource belongs to live-service, the
 * rest of the athlete to activity-service. Nothing else is routed: the services' {@code /internal/**} and actuators
 * stay off the edge. Timeouts: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    /** 5,000 points, the most a request may hold, are about half of this. */
    private static final DataSize MAX_BODY = DataSize.ofMegabytes(1);

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("live")
                .route(path("/v1/athletes/*/live", "/v1/athletes/*/live/**", "/demo", "/demo/**"), http())
                .before(requestSize(MAX_BODY)).before(uri(services.live()))
                .build()
            .and(route("leaderboards")
                .route(path("/v1/leaderboards/**"), http())
                .before(uri(services.leaderboard()))
                .build())
            .and(route("activities")
                .route(path("/v1/feed", "/v1/athletes/**", "/v1/friendships/**"), http())
                .before(requestSize(MAX_BODY)).before(uri(services.activity()))
                .build());
    }
}
