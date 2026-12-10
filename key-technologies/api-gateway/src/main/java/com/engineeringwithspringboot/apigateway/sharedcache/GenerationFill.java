package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ✅ Episode 9b. The shared cache, with a write generation per item in Redis. A write bumps it (after the
 * catalog confirmed the change) before evicting; a reader notes it before fetching, and a Lua script stores
 * the reader's response only if it has not moved. A read that saw the old price is not stored: at worst one
 * more miss. The same idea as memcache's leases.
 */
@Component("generation-fill")
class GenerationFill implements GatewayStrategy {

    private final Backends backends;
    private final ResponseCaching caching;

    GenerationFill(Backends backends, RedisStore redis, SharedCacheProperties properties) {
        this.backends = backends;
        this.caching = new ResponseCaching(redis, "generation-fill", properties, ResponseCaching.Mode.GENERATION_CHECKED);
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return CatalogRoutes.cached("generation-fill", backends, caching);
    }
}
