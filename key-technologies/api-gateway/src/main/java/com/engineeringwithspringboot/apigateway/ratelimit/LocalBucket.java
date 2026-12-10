package com.engineeringwithspringboot.apigateway.ratelimit;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.cloud.gateway.server.mvc.predicate.GatewayRequestPredicates.path;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.cloud.gateway.server.mvc.handler.GatewayServerResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 5. The same token bucket per API key, kept in this instance's memory. One gateway enforces
 * the limit exactly. Behind a load balancer with N gateways, each keeps its own bucket for the client, so
 * the client gets N times its limit.
 */
@Component("local-bucket")
class LocalBucket implements GatewayStrategy {

    private final Backends backends;
    private final RateLimitProperties limit;
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    LocalBucket(Backends backends, RateLimitProperties limit) {
        this.backends = backends;
        this.limit = limit;
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        var key = Clients.byApiKey();
        return route("local-bucket.orders")
                .route(path("/orders/**"), http())
                .before(uri(backends.uri("orders")))
                .filter((request, next) -> {
                    var bucket = buckets.computeIfAbsent(key.apply(request), k -> Bucket.builder()
                            .addLimit(Bandwidth.builder().capacity(limit.capacity())
                                    .refillGreedy(limit.capacity(), limit.period()).build())
                            .build());
                    var probe = bucket.tryConsumeAndReturnRemaining(1);
                    if (!probe.isConsumed()) return GatewayServerResponse.status(HttpStatus.TOO_MANY_REQUESTS).build();
                    return next.handle(request);
                })
                .build();
    }
}
