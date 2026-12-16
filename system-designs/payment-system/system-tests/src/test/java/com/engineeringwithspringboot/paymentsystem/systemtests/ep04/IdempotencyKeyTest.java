package com.engineeringwithspringboot.paymentsystem.systemtests.ep04;

/**
 * A conditional UPDATE claims the intent (the second request waits on the row lock, then finds it taken), and an
 * idempotency key, claimed in the same transaction, answers a retry with the first request's result.
 */
class IdempotencyKeyTest extends RetryContract {

    @Override
    protected String option() {
        return "key";
    }
}
