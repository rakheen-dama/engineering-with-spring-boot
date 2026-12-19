package com.engineeringwithspringboot.strava.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/** ❌ Cheap to read, and this morning's run isn't in it until tomorrow. */
@Tag("known-broken")
class NightlyTotalsTest extends LeaderboardReadContract {

    @Override
    String read() {
        return "nightly";
    }
}
