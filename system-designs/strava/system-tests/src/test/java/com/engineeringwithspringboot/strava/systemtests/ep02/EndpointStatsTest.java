package com.engineeringwithspringboot.strava.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ Start to end, and every two neighbouring points joined: the coffee and the bus ride count as running. */
@Tag("known-broken")
class EndpointStatsTest extends PauseContract {

    @Override
    String stats() {
        return "endpoints";
    }
}
