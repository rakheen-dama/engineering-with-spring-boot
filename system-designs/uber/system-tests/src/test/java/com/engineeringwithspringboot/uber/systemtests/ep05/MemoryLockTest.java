package com.engineeringwithspringboot.uber.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ Each instance has a lock of its own. */
@Tag("known-broken")
class MemoryLockTest extends OfferLockContract {

    @Override
    String lock() {
        return "memory";
    }
}
