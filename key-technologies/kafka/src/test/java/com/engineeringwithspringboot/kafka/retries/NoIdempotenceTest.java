package com.engineeringwithspringboot.kafka.retries;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoIdempotenceTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "no-idempotence";
    }
}
