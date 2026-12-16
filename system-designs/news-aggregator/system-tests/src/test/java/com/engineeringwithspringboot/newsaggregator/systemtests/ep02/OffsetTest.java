package com.engineeringwithspringboot.newsaggregator.systemtests.ep02;

import com.engineeringwithspringboot.newsaggregator.systemtests.support.Service;
import com.engineeringwithspringboot.newsaggregator.systemtests.support.SystemUnderTest;
import org.junit.jupiter.api.Tag;

/**
 * ❌ Pages by number. The articles that land at the top while the reader scrolls push every later page back, so the
 * next page starts with articles the reader has already seen.
 */
@Tag("known-broken")
class OffsetTest extends PaginationContract {

    @Override
    protected void configure(SystemUnderTest.Builder system) {
        system.set(Service.FEED, "feed.cache", "none").set(Service.FEED, "feed.pagination", "offset");
    }
}
