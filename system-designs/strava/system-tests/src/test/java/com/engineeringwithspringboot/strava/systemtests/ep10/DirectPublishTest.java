package com.engineeringwithspringboot.strava.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ Save, then tell the leaderboard: nobody remembers the call that failed. */
@Tag("known-broken")
class DirectPublishTest extends LeaderboardDownContract {

    @Override
    String publish() {
        return "direct";
    }
}
