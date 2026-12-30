package com.engineeringwithspringboot.uber.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.requestSize;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.method;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.util.unit.DataSize;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * Two routes, by owner. Nothing else is routed: the services' {@code /internal/**} and actuators stay off the edge.
 * Timeouts on every proxied call: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    /**
     * The largest request of this API is a fare with two places: under 200 bytes. This looks at the length a request
     * declares; {@link ChunkedBodies} at those that declare none.
     */
    static final DataSize MAX_BODY = DataSize.ofKilobytes(8);

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("driver-location")
                .route(method(HttpMethod.POST).and(path("/v1/drivers/location")), http())
                .before(requestSize(MAX_BODY)).before(uri(services.location()))
                .build()
            .and(route("rides")
                .route(path("/v1/fares", "/v1/rides", "/v1/rides/**"), http())
                .before(requestSize(MAX_BODY)).before(uri(services.ride()))
                .build());
    }
}
