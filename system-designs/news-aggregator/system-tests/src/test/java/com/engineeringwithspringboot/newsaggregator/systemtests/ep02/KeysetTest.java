package com.engineeringwithspringboot.newsaggregator.systemtests.ep02;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;

/**
 * ✅ The cursor is the last article's (published_at, id): every article once, whatever lands above it.
 */
class KeysetTest extends PaginationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cache", "none").set(Service.FEED, "feed.pagination", "keyset");
    }
}
