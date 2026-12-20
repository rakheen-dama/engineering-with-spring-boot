package com.engineeringwithspringboot.newsfeed.systemtests.ep10b;

import org.junit.jupiter.api.Tag;

/** ❌ Copies live for a day, and an invalidation that got lost leaves the old text there for as long. */
@Tag("known-broken")
class DayExpiryTest extends EditContract {

    @Override
    String expiry() {
        return "day";
    }
}
