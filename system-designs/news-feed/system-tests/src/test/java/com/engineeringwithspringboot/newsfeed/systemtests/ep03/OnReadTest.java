package com.engineeringwithspringboot.newsfeed.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/** ❌ Ask every followed account for its newest posts, for every page. */
@Tag("known-broken")
class OnReadTest extends PageCostContract {

    @Override
    String build() {
        return "on-read";
    }
}
