package com.engineeringwithspringboot.uber.systemtests.ep02;

import org.junit.jupiter.api.Tag;

/** ❌ Every request is a new ride: two drivers set off for the same person. */
@Tag("known-broken")
class InsertRequestTest extends DoubleTapContract {

    @Override
    String request() {
        return "insert";
    }
}
