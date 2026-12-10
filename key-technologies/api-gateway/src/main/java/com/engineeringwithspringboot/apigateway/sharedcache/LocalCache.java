package com.engineeringwithspringboot.apigateway.sharedcache;

import com.engineeringwithspringboot.apigateway.backend.Backends;
import com.engineeringwithspringboot.apigateway.gateway.GatewayStrategy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * ❌ Episode 9. Each gateway keeps its own cache. Behind a load balancer with N gateways, a popular item is
 * fetched up to N times, and a price change evicts the entry only in the gateway that handled the write: the
 * others keep serving the old price until their copy expires.
 */
@Component("local-cache")
class LocalCache implements GatewayStrategy {

    private final Backends backends;
    private final ResponseCaching caching;

    LocalCache(Backends backends,  SharedCacheProperties properties) {
        this.backends = backends;
        this.caching = new ResponseCaching(new LocalStore(properties.ttl()), "local-cache", properties, ResponseCaching.Mode.PLAIN);
    }

    @Override
    public RouterFunction<ServerResponse> routes() {
        return CatalogRoutes.cached("local-cache", backends, caching);
    }
}
