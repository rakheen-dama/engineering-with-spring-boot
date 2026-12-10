package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 10. The shared cache, plus coalescing: of the readers that miss a key at the same moment, one
 * fetches it and the rest wait for its answer. The scaling-reads module's stampede fix, done at the gateway.
 */
@Component("coalesced")
class Coalesced implements GatewayStrategy {

    private final Backends backends;
    private final ResponseCaching caching;

    Coalesced(Backends backends, RedisStore redis, SharedCacheProperties properties) {
        this.backends = backends;
        this.caching = new ResponseCaching(redis, "coalesced", properties, ResponseCaching.Mode.COALESCED);
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return CatalogRoutes.cached("coalesced", backends, caching);
    }
}
