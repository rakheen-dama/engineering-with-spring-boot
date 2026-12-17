package com.engineeringwithspringboot.topk.reads;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param reads       episode 2: how a read is answered
 * @param cacheTtl    cache-aside: how long a computed top K is kept (the source suggests a couple of hours)
 * @param onStale     episode 3: what happens to a snapshot nobody refreshes
 * @param snapshotTtl with {@code on-stale: expire}, how long a snapshot lives without a newer one
 */
@ConfigurationProperties("topk")
public record TopKProperties(Reads reads, Duration cacheTtl, OnStale onStale, Duration snapshotTtl,
                             Counter counter, Redis redis, Topics topics, String group) {

    public enum Reads { ON_DEMAND, CACHE_ASIDE, PRECOMPUTED }

    public enum OnStale { EXPIRE, SERVE }

    /** counter-service, for on-demand and cache-aside reads: every call has a timeout and is never retried. */
    public record Counter(URI url, Duration connectTimeout, Duration readTimeout) {
    }

    public record Redis(URI uri, String username, String password, String prefix, Duration timeout) {
    }

    public record Topics(String snapshots) {
    }
}
