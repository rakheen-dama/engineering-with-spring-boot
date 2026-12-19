package com.engineeringwithspringboot.strava.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.requestSize;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.method;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.function.HandlerFunction;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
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
                .filter(Routes::sizeKnown).before(requestSize(MAX_BODY)).before(uri(services.live()))
                .build()
            .and(route("leaderboards")
                .route(method(HttpMethod.GET).and(path("/v1/leaderboards/**")), http())
                .before(uri(services.leaderboard()))
                .build())
            .and(route("activities")
                .route(path("/v1/feed", "/v1/athletes/**", "/v1/friendships/**"), http())
                .filter(Routes::sizeKnown).before(requestSize(MAX_BODY)).before(uri(services.activity()))
                .build());
    }

    /**
     * A body sent in chunks doesn't say how long it will be, and requestSize lets it pass: 411 Length Required. The
     * gateway takes bodies into memory ({@link ProxyClient}), so none may be without end.
     */
    private static ServerResponse sizeKnown(ServerRequest request, HandlerFunction<ServerResponse> next)
            throws Exception {
        return request.servletRequest().getHeader(HttpHeaders.TRANSFER_ENCODING) == null ? next.handle(request)
                : ServerResponse.status(HttpStatus.LENGTH_REQUIRED).build();
    }
}
