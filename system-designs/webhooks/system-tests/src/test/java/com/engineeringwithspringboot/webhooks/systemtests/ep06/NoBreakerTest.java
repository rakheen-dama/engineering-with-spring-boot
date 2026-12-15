package com.engineeringwithspringboot.webhooks.systemtests.ep06;

import org.junit.jupiter.api.Tag;

/** ❌ Every due delivery is attempted, however clearly the endpoint is down. */
@Tag("known-broken")
class NoBreakerTest extends BreakerContract {

    @Override
    protected String breaker() {
        return "none";
    }
}
