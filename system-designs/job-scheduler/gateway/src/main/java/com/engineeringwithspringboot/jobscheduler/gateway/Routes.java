package com.engineeringwithspringboot.jobscheduler.gateway;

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
 * The public API. Nothing else is routed: the services' {@code /internal/**} and actuators stay off the edge. Timeouts
 * on every proxied call: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    /**
     * A job's parameters are at most 4 KB. This looks at the length a request declares; {@link ChunkedBodies} at those
     * that declare none.
     */
    static final DataSize MAX_BODY = DataSize.ofKilobytes(8);

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var schedule = properties.services().schedule();
        return route("jobs")
                .route(path("/v1/jobs", "/v1/jobs/*"), http())
                .before(requestSize(MAX_BODY)).before(uri(schedule))
                .build()
            .and(route("runs")
                .route(method(HttpMethod.GET).and(path("/v1/runs")), http())
                .before(uri(schedule))
                .build());
    }
}
