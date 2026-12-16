package com.engineeringwithspringboot.newsaggregator.systemtests.ep03;

import com.engineeringwithspringboot.newsaggregator.systemtests.ep02.PaginationContract;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;

/**
 * ✅ Episode 2's contract against the precomputed feed: the same keyset in Redis ({@code ZRANGE ... BYLEX REV}) and,
 * past the cache, in Postgres. The cache holds 11 articles, so its end falls inside the batch that shares a second:
 * the hand-over from Redis to Postgres happens between two articles with the same publication time.
 */
class PrecomputedPaginationTest extends PaginationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cache", "precomputed").set(Service.FEED, "feed.pagination", "keyset")
                .set(Service.FEED, "feed.cache-size", 11);
    }
}
