package com.engineeringwithspringboot.jobscheduler.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ A table of what has been sent, written after sending: too late, if the worker dies in between. */
@Tag("known-broken")
class CheckTableTest extends EffectsContract {

    @Override
    String effects() {
        return "check-table";
    }
}
