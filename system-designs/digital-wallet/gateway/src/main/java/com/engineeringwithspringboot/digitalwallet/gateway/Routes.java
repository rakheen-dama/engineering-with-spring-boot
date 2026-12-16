package com.engineeringwithspringboot.digitalwallet.gateway;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The public API, by owner. Nothing else is routed: every service's {@code /internal/**} and actuator stays off the
 * edge. Timeouts on every proxied call: {@code spring.http.clients.*} in gateway.yaml.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("wallet")
                .route(path("/accounts", "/accounts/*", "/accounts/*/balance", "/accounts/*/entries",
                        "/transfers", "/transfers/*"), http())
                .before(uri(services.wallet()))
                .build()
            .and(route("funding")
                .route(path("/top-ups", "/top-ups/*", "/cash-outs", "/cash-outs/*"), http())
                .before(uri(services.funding()))
                .build())
            .and(route("webhooks")                       // from the payment network: signed, checked by funding-service
                .route(path("/webhooks/payments"), http())
                .before(uri(services.funding()))
                .build())
            .and(route("notifications")
                .route(path("/notifications"), http())
                .before(uri(services.notification()))
                .build());
    }
}
