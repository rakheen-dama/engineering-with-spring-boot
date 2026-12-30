package com.engineeringwithspringboot.jobscheduler.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ The partition of this hour and the next. What was due at half past eight is in one that nobody opens again. */
@Tag("known-broken")
class CurrentHourTest extends CatchUpContract {

    @Override
    String catchUp() {
        return "current-hour";
    }
}
