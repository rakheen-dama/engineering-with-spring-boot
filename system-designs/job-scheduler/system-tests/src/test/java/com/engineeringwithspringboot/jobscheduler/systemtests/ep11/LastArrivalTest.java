package com.engineeringwithspringboot.jobscheduler.systemtests.ep11;

import org.junit.jupiter.api.Tag;

/** ❌ Whatever comes in last is written down. */
@Tag("known-broken")
class LastArrivalTest extends OutcomesContract {

    @Override
    String outcomes() {
        return "last-arrival";
    }
}
