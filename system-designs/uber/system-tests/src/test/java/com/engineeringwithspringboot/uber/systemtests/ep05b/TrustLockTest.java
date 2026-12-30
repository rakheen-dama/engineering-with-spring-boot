package com.engineeringwithspringboot.uber.systemtests.ep05b;

import org.junit.jupiter.api.Tag;

/** ❌ Whoever answers is believed to hold the lock. */
@Tag("known-broken")
class TrustLockTest extends LateYesContract {

    @Override
    String assign() {
        return "trust-lock";
    }
}
