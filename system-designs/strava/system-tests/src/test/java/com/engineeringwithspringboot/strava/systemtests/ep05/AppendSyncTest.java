package com.engineeringwithspringboot.strava.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/**
 * ❌ "Create an activity" and "add these points" are done again when they are sent again: the points are in twice,
 * and the distance with them.
 */
@Tag("known-broken")
class AppendSyncTest extends LostReplyContract {

    @Override
    String sync() {
        return "append";
    }
}
