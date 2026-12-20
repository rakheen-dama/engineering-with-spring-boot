package com.engineeringwithspringboot.newsfeed.posts;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("posts")
public record PostsProperties(Publish publish, Cache cache, Expiry cacheExpiry, Duration staleness, Redis redis,
                              String fanoutQueue, URI feedUrl, Duration feedTimeout, Duration relayInterval,
                              int feedReadsAtOnce) {

    /** Episodes 4 and 4b: how a new post gets to feed-service. */
    public enum Publish { INLINE, AFTER_SAVE, STREAM }

    /** Episode 10: what stands between the readers and the posts table. */
    public enum Cache { NONE, SHARDED, REDUNDANT }

    /** Episode 10b: how long a cached post may live: a day, or the {@code staleness} the requirements allow. */
    public enum Expiry { DAY, STALENESS }

    public record Redis(List<URI> nodes, String prefix, Duration timeout, Duration retryAfter) {
    }
}
