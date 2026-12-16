package com.engineeringwithspringboot.newsaggregator.systemtests.ep02;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/**
 * ❌ The cursor is the last article's publication time. When a page ends inside a batch that shares one second, the
 * rest of the batch is older than nothing and newer than nothing: it is never shown.
 */
@Tag("known-broken")
class TimestampCursorTest extends PaginationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cache", "none").set(Service.FEED, "feed.pagination", "timestamp");
    }
}
