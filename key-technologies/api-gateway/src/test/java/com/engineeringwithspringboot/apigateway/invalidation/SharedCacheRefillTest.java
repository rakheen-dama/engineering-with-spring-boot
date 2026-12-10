package com.engineeringwithspringboot.apigateway.invalidation;

import org.junit.jupiter.api.Tag;

/** Episode 9's fix, under episode 9b's race: evicting on write does not stop a slower read refilling. */
@Tag("known-broken")
class SharedCacheRefillTest extends InvalidationRaceContractTest {

    @Override
    protected String strategy() {
        return "shared-cache";
    }
}
