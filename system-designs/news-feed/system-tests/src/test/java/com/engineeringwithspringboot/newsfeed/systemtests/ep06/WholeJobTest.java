package com.engineeringwithspringboot.newsfeed.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ One message, all followers: a crash starts it from the first one, and the next author waits. */
@Tag("known-broken")
class WholeJobTest extends LargeFanoutContract {

    @Override
    String jobs() {
        return "whole";
    }
}
