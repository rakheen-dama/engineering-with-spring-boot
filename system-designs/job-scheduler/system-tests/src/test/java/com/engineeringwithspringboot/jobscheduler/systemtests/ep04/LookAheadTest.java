package com.engineeringwithspringboot.jobscheduler.systemtests.ep04;

import org.junit.jupiter.api.Tag;

/** ❌ A poll sends what is due before the next one, with a delay. A job that is created after it is not among them. */
@Tag("known-broken")
class LookAheadTest extends DispatchContract {

    @Override
    String dispatch() {
        return "look-ahead";
    }
}
