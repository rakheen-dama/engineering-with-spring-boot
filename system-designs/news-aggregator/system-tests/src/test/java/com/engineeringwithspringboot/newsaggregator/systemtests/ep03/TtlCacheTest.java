package com.engineeringwithspringboot.newsaggregator.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Cache-aside with a 30-minute TTL: reads come from Redis, and a new article stays invisible until the cached
 * feed expires.
 */
@Tag("known-broken")
class TtlCacheTest extends FeedCacheContract {

    @Override
    protected String cache() {
        return "ttl";
    }
}
