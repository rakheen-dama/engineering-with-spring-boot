package com.engineeringwithspringboot.showcase.webhooks.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.rewritePath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.setPath;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.stripPrefix;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * One route per owner, all under {@code /api} (stripped before forwarding). Nothing else is routed: the services'
 * {@code /actuator} stays off the edge. The demo merchant's admin API is routed only when its address is configured
 * (local runs); it is not part of the platform. Timeouts: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        var routes = route("orders")
                .route(path("/api/accounts/{accountId}/orders/**"), http())
                .before(stripPrefix(1)).before(uri(services.orders()))
                .build()
            .and(route("endpoints")
                .route(path("/api/accounts/{accountId}/endpoints/**"), http())
                .before(stripPrefix(1)).before(uri(services.subscriptions()))
                .build())
            .and(route("deliveries")
                .route(path("/api/accounts/{accountId}/deliveries/**")
                        .or(path("/api/accounts/{accountId}/endpoint-health/**")), http())
                .before(stripPrefix(1)).before(uri(services.delivery()))
                .build())
            .and(docs("orders", services.orders()))
            .and(docs("subscriptions", services.subscriptions()))
            .and(docs("delivery", services.delivery()));
        if (services.demoMerchantUri() != null) {
            routes = routes
                .and(route("demo-merchant")
                    .route(path("/api/demo-merchant/**"), http())
                    .before(rewritePath("/api/demo-merchant/(?<rest>.*)", "/admin/${rest}"))
                    .before(uri(services.demoMerchantUri()))
                    .build())
                .and(docs("demo-merchant", services.demoMerchantUri()));
        }
        return routes;
    }

    /** Each service's OpenAPI document, for the gateway's Swagger UI. */
    private static RouterFunction<ServerResponse> docs(String name, java.net.URI service) {
        return route("docs-" + name)
                .route(path("/api/docs/" + name), http())
                .before(setPath("/v3/api-docs")).before(uri(service))
                .build();
    }
}
