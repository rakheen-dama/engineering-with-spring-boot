package com.engineeringwithspringboot.apigateway.retry;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.adaptCachedBody;
import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.RetryFilterFunctions.retry;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import java.util.Set;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 6. One route for the whole payments API, retried up to 3 times on any 5xx, whatever the
 * method. A 5xx does not mean nothing happened: when the payments service charged the card and then
 * failed, the retry charges it again.
 */
@Component("retry-everything")
class RetryEverything implements GatewayStrategy {

    private final Backends backends;

    RetryEverything(Backends backends) {
        this.backends = backends;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("retry-everything.payments")
                .route(path("/payments/**").or(path("/payments")), http())
                .before(uri(backends.uri("payments")))
                // cacheBody keeps the request body for the next attempt; adaptCachedBody sends it.
                .filter(retry(c -> c.setRetries(3).setMethods(Set.of(HttpMethod.GET, HttpMethod.POST)).setCacheBody(true)))
                .before(adaptCachedBody())
                .build();
    }
}
