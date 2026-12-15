package com.engineeringwithspringboot.webhooks.systemtests.ep05;

import org.junit.jupiter.api.Tag;

/** ❌ Exponential backoff without jitter. What failed together comes back together. */
@Tag("known-broken")
class UnjitteredBackoffTest extends RetryContract {

    @Override
    protected String retry() {
        return "backoff";
    }
}
