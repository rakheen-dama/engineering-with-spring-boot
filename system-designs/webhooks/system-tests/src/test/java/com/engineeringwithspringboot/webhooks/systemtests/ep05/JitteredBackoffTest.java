package com.engineeringwithspringboot.webhooks.systemtests.ep05;

/** ✅ Capped exponential backoff with full jitter. */
class JitteredBackoffTest extends RetryContract {

    @Override
    protected String retry() {
        return "backoff-jitter";
    }
}
