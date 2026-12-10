package com.engineeringwithspringboot.apigateway.retry;

class RetryIdempotentTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "retry-idempotent";
    }
}
