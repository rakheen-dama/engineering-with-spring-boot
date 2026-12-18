package com.engineeringwithspringboot.showcase.paymentsystem.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The routes, by owner (the table is in contracts/README.md, "Who owns what"). A route's id starts with the name of
 * the service behind it, {@code <service>:<what>}: {@code UpstreamErrors} reads it to say who didn't answer.
 */
@Configuration(proxyBeanMethods = false)
class Routes {

    static final String CALLER_TOKEN = "X-Caller-Token";

    /** Each service's OpenAPI document, for the gateway's Swagger UI. */
    @Bean
    RouterFunction<ServerResponse> docs(GatewayProperties properties) {
        RouterFunction<ServerResponse> routes = null;
        for (var entry : properties.present().entrySet()) {
            var service = entry.getValue();
            var docs = route(entry.getKey() + ":docs")
                    .route(path("/api/docs/" + entry.getKey()), http())
                    .before(request -> ServerRequest.from(request)
                            .headers(h -> h.set(CALLER_TOKEN, service.token())).build())
                    .before(setPath("/v3/api-docs")).before(uri(service.uri()))
                    .build();
            routes = routes == null ? docs : routes.and(docs);
        }
        return routes;
    }
}
