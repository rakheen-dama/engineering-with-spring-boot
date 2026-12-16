package com.engineeringwithspringboot.newsaggregator.feed;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Every option of this service. The episodes' options default to the fix; the ❌ ones are chosen by name.
 *
 * @param cacheSize how many articles each region's cached feed keeps; older pages come from Postgres
 * @param ttl how long the {@code ttl} ❌ option's cache lives
 * @param nearCache how long each instance keeps a page it served (episode 8's {@code near-cache} option)
 */
@ConfigurationProperties("feed")
public record FeedProperties(Topics topics, String group, Pagination pagination, Cache cache, int cacheSize,
                             Duration ttl, Duration nearCache, Redis redis) {

    public record Topics(String articles, String thumbnails) {
    }

    /** Episode 2: how a reader's next page is found. */
    public enum Pagination { OFFSET, TIMESTAMP, KEYSET }

    /** Episode 3: where pages come from. */
    public enum Cache { NONE, TTL, PRECOMPUTED }

    /** Episode 8: which Redis nodes serve reads. */
    public enum Reads { PRIMARY, REPLICAS, NEAR_CACHE }

    /**
     * @param nodes the primary first, then its replicas
     * @param prefix put before every key (the system tests run several systems on one Redis)
     * @param timeout every Redis command's timeout
     */
    public record Redis(List<URI> nodes, Reads reads, String prefix, Duration timeout) {
    }
}
