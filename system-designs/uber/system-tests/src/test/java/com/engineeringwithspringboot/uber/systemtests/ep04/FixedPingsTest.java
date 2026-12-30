package com.engineeringwithspringboot.uber.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ Every five seconds: far too often for a parked car, not often enough for a fast one. */
@Tag("known-broken")
class FixedPingsTest extends PingContract {

    @Override
    String pings() {
        return "fixed";
    }
}
