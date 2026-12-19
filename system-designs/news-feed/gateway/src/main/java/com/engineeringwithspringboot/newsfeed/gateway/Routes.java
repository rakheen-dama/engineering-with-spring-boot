package com.engineeringwithspringboot.newsfeed.gateway;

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
 * The public API, by owner. Nothing else is routed: every service's {@code /internal/**} and actuator stays off the
 * edge. Timeouts on every proxied call: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    /** A post is at most 2,000 characters, so a body larger than this is not one. */
    private static final DataSize MAX_BODY = DataSize.ofKilobytes(8);

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("posts")
                .route(path("/posts", "/posts/*"), http())
                .filter(Routes::sizeKnown).before(requestSize(MAX_BODY)).before(uri(services.posts()))
                .build()
            .and(route("follows")
                .route(path("/users/*/follow"), http())
                .filter(Routes::sizeKnown).before(requestSize(MAX_BODY)).before(uri(services.follows()))
                .build())
            .and(route("feed")
                .route(method(HttpMethod.GET).and(path("/feed")), http())
                .before(uri(services.feed()))
                .build());
    }

    /**
     * A body sent in chunks doesn't say how long it will be, and requestSize lets it pass: 411 Length Required, so that
     * no service has to read one without end. As in system-designs/strava.
     */
    private static ServerResponse sizeKnown(ServerRequest request, HandlerFunction<ServerResponse> next)
            throws Exception {
        return request.servletRequest().getHeader(HttpHeaders.TRANSFER_ENCODING) == null ? next.handle(request)
                : ServerResponse.status(HttpStatus.LENGTH_REQUIRED).build();
    }
}
