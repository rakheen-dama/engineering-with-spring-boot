package com.engineeringwithspringboot.strava.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/** ❌ Right and fresh, and every reader adds up everybody's activities. */
@Tag("known-broken")
class QueryTotalsTest extends LeaderboardReadContract {

    @Override
    String read() {
        return "query";
    }
}
