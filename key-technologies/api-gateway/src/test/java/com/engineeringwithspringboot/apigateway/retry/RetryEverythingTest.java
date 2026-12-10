package com.engineeringwithspringboot.apigateway.retry;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RetryEverythingTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "retry-everything";
    }
}
