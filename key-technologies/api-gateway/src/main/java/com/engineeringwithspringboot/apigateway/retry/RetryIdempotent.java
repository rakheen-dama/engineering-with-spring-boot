package com.engineeringwithspringboot.apigateway.retry;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.RetryFilterFunctions.retry;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 6. Reads and charges get separate routes. Only the read route has a retry filter: asking
 * twice is harmless. A charge is sent once; if it fails the client hears so and decides, ideally by
 * retrying with the same idempotency key so the payments service can spot the repeat.
 */
@Component("retry-idempotent")
class RetryIdempotent implements GatewayStrategy {

    private final Backends backends;

    RetryIdempotent(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("retry-idempotent.read")
                .GET("/payments/**", http())
                .before(uri(backends.uri("payments")))
                .filter(retry(3))
                .build()
            .and(route("retry-idempotent.charge")
                .POST("/payments", http())
                .before(uri(backends.uri("payments")))
                .build());
    }
}
