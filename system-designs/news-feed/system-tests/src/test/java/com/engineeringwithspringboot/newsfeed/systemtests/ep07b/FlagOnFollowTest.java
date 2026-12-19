package com.engineeringwithspringboot.newsfeed.systemtests.ep07b;

import org.junit.jupiter.api.Tag;

/** ❌ The flag is on the follow, and the follows made earlier don't have it. */
@Tag("known-broken")
class FlagOnFollowTest extends BecomingACelebrityContract {

    @Override
    String flag() {
        return "on-follow";
    }
}
