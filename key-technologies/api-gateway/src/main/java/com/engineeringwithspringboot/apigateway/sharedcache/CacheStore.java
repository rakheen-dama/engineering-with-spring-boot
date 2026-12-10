package com.engineeringwithspringboot.apigateway.sharedcache;

import java.time.Duration;
import java.util.Optional;

/** Where {@link ResponseCaching} keeps responses: this gateway's memory, or Redis shared by every gateway. */
interface CacheStore {

    Optional<Cached> get(String key);

    void put(String key, Cached response, Duration ttl);

    void evict(String key);
}
