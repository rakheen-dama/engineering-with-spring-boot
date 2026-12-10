package com.engineeringwithspringboot.apidesign.booking;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoKeyRetryTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "no-key";
    }
}
