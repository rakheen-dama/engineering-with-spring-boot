package com.engineeringwithspringboot.newsaggregator.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Every page is a Postgres query: fresh, but every reader of every region is a database read.
 */
@Tag("known-broken")
class NoCacheTest extends FeedCacheContract {

    @Override
    protected String cache() {
        return "none";
    }
}
