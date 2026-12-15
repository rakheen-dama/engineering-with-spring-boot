package com.engineeringwithspringboot.webhooks.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ Retry at once. Ten attempts in milliseconds: dead long before the endpoint is back. */
@Tag("known-broken")
class ImmediateRetryTest extends RetryContract {

    @Override
    protected String retry() {
        return "immediate";
    }
}
