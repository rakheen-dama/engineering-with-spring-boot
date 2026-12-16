package com.engineeringwithspringboot.newsaggregator.systemtests.ep08;

/**
 * ✅ Replica reads, and each instance keeps the pages it served for one second: in a spike Redis sees about one read
 * per page per instance per second, whatever the number of readers.
 */
class NearCacheReadsTest extends RedisReadsContract {

    @Override
    protected String reads() {
        return "near-cache";
    }
}
