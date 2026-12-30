package com.engineeringwithspringboot.uber.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ Only when moving: whoever waits for a rider disappears after 30 seconds. */
@Tag("known-broken")
class DistanceOnlyPingsTest extends PingContract {

    @Override
    String pings() {
        return "distance-only";
    }
}
