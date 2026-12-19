package com.engineeringwithspringboot.newsfeed.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ Fan-out only covers what comes next. */
@Tag("known-broken")
class NoBackfillTest extends NewFollowContract {

    @Override
    String onFollow() {
        return "nothing";
    }
}
