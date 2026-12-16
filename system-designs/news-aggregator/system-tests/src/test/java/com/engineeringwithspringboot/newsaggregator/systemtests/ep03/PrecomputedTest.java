package com.engineeringwithspringboot.newsaggregator.systemtests.ep03;

/**
 * ✅ The consumer writes every article into its region's feed in Redis as it arrives: cached and fresh.
 */
class PrecomputedTest extends FeedCacheContract {

    @Override
    protected String cache() {
        return "precomputed";
    }
}
