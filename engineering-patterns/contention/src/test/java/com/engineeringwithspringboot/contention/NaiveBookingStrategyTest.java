package com.engineeringwithspringboot.contention;

import org.junit.jupiter.api.Tag;

/**
 * Expected to FAIL on {@code neverOversellsUnderConcurrentLoad}.
 * Run it with: {@code ./gradlew :engineering-patterns:contention:knownBroken}
 */
@Tag("known-broken")
class NaiveBookingStrategyTest extends BookingStrategyContractTest {

    @Override
    protected String strategy() {
        return "naive";
    }
}
