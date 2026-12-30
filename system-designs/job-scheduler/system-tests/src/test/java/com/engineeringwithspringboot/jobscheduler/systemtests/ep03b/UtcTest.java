package com.engineeringwithspringboot.jobscheduler.systemtests.ep03b;

import org.junit.jupiter.api.Tag;

/** ❌ Everybody's ten o'clock is Greenwich's. */
@Tag("known-broken")
class UtcTest extends ZoneContract {

    @Override
    String zone() {
        return "utc";
    }
}
