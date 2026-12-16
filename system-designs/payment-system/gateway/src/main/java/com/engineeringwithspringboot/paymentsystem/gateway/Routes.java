package com.engineeringwithspringboot.paymentsystem.gateway;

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
 * edge. Authentication happens before routing ({@link MerchantAuth}). Timeouts: {@code spring.http.clients.*}.
 */
@Configuration
class Routes {

    @Bean
    RouterFunction<ServerResponse> apiRoutes(GatewayProperties properties) {
        var services = properties.services();
        return route("balance")                                 // the merchant's balance, from the ledger (episode 10)
                .route(path("/v1/balance"), http())
                .before(uri(services.reconciliation()))
                .build()
            .and(route("history")                               // the audit history (episode 6), from the stream
                .route(path("/v1/payment-intents/{id}/history"), http())
                .before(uri(services.reconciliation()))
                .build())
            .and(route("payments")
                .route(path("/v1/payment-intents", "/v1/payment-intents/**"), http())
                .before(uri(services.payments()))
                .build())
            .and(route("tokens")                                  // from the customer's browser, in the card iframe
                .route(path("/v1/tokens", "/v1/elements/**"), http())
                .before(uri(services.vault()))
                .build())
            .and(route("webhook-endpoints")
                .route(path("/v1/webhook-endpoints", "/v1/webhook-endpoints/**"), http())
                .before(uri(services.webhooks()))
                .build());
    }
}
