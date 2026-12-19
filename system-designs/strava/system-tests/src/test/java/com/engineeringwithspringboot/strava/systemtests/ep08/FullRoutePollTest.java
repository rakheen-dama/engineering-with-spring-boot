package com.engineeringwithspringboot.strava.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ Every poll brings the whole route so far: n polls bring about n²/2 points. */
@Tag("known-broken")
class FullRoutePollTest extends LivePollContract {

    @Override
    String poll() {
        return "full-route";
    }
}
