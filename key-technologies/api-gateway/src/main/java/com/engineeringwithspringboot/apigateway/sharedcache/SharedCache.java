package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 9 (and ❌ in episodes 9b and 10). One cache in Redis for every gateway: the first fetch warms it
 * for all of them, and the gateway that handles a write evicts the one shared entry. Two holes remain. A read
 * that saw the old price before a write can store it after the write's eviction (9b). And every reader that
 * misses a cold key goes to the catalog: a burst on a new or just-expired item is a stampede (10).
 */
@Component("shared-cache")
class SharedCache implements GatewayStrategy {

    private final Backends backends;
    private final ResponseCaching caching;

    SharedCache(Backends backends, RedisStore redis, SharedCacheProperties properties) {
        this.backends = backends;
        this.caching = new ResponseCaching(redis, "shared-cache", properties, ResponseCaching.Mode.PLAIN);
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return CatalogRoutes.cached("shared-cache", backends, caching);
    }
}
