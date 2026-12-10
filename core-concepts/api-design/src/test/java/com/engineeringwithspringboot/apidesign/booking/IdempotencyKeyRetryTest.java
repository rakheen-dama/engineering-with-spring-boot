package com.engineeringwithspringboot.apidesign.booking;

class IdempotencyKeyRetryTest extends RetryContractTest {

    @Override
    protected String strategy() {
        return "idempotency-key";
    }
}
