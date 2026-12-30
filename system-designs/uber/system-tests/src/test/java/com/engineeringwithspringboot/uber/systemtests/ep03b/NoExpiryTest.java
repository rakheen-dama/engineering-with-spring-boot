package com.engineeringwithspringboot.uber.systemtests.ep03b;

import org.junit.jupiter.api.Tag;

/** ❌ A GEO key keeps everybody who has ever been there. */
@Tag("known-broken")
class NoExpiryTest extends GhostContract {

    @Override
    String expiry() {
        return "none";
    }
}
