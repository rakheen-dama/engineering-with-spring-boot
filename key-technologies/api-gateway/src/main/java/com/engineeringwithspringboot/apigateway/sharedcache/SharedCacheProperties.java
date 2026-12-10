package com.engineeringwithspringboot.apigateway.sharedcache;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param ttl            how long a cached catalog response lives (episodes 9-10)
 * @param coalescingWait how long a reader waits for another reader's fetch of the same key before fetching itself
 */
@ConfigurationProperties("ewsb.cache")
public record SharedCacheProperties(@DefaultValue("1m") Duration ttl, @DefaultValue("10s") Duration coalescingWait) {
}
