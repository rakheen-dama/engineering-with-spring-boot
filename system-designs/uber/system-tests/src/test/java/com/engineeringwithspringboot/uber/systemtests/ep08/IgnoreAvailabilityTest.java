package com.engineeringwithspringboot.uber.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ The nearest ten are all on a ride, and each has to say so. */
@Tag("known-broken")
class IgnoreAvailabilityTest extends BusyDriversContract {

    @Override
    String availability() {
        return "ignore";
    }
}
