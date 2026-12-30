package com.engineeringwithspringboot.jobscheduler.systemtests.ep02b;

import org.junit.jupiter.api.Tag;

/** ❌ The runs are laid out by time, so everybody's are read to find Ada's. */
@Tag("known-broken")
class ScanTest extends UserRunsContract {

    @Override
    String byUser() {
        return "scan";
    }
}
