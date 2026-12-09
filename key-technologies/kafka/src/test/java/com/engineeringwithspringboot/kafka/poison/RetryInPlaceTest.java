package com.engineeringwithspringboot.kafka.poison;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RetryInPlaceTest extends PoisonContractTest {

    @Override
    protected String strategy() {
        return "retry-in-place";
    }
}
