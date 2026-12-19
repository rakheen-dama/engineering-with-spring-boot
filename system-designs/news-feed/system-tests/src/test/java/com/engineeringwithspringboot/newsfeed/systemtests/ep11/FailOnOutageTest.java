package com.engineeringwithspringboot.newsfeed.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/** ❌ No celebrities, no feed. */
@Tag("known-broken")
class FailOnOutageTest extends OutageContract {

    @Override
    String onOutage() {
        return "fail";
    }
}
