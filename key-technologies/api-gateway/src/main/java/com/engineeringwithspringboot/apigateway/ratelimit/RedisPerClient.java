package com.engineeringwithspringboot.apigateway.ratelimit;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.filter.Bucket4jFilterFunctions.rateLimit;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 5. Spring Cloud Gateway's own {@code rateLimit} filter, buckets in Redis (shared by every
 * instance), one bucket per API key. However many gateways run, a client gets its limit, and only its own
 * requests count against it.
 */
@Component("redis-per-client")
class RedisPerClient implements GatewayStrategy {

    private final Backends backends;
    private final RateLimitProperties limit;

    RedisPerClient(Backends backends, RateLimitProperties limit) {
        this.backends = backends;
        this.limit = limit;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return route("redis-per-client.orders")
                .route(path("/orders/**"), http())
                .before(uri(backends.uri("orders")))
                .filter(rateLimit(c -> c.setCapacity(limit.capacity())
                        .setPeriod(limit.period())
                        .setKeyResolver(Clients.byApiKey())))
                .build();
    }
}
