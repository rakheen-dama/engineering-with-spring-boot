package com.engineeringwithspringboot.uber.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ The timer that would take the status back died with its instance. */
@Tag("known-broken")
class StatusLockTest extends OfferLockContract {

    @Override
    String lock() {
        return "status";
    }
}
