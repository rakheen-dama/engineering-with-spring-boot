package com.engineeringwithspringboot.newsfeed.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ Every follower gets a copy, whether or not they ever come back. */
@Tag("known-broken")
class EveryoneTest extends AbsentReaderContract {

    @Override
    String fanoutTo() {
        return "everyone";
    }
}
