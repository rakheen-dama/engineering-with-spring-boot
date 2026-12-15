package com.engineeringwithspringboot.webhooks.systemtests.ep06;

/** ✅ A circuit per endpoint: open after five failures, one probe per cooldown. */
class EndpointBreakerTest extends BreakerContract {

    @Override
    protected String breaker() {
        return "per-endpoint";
    }
}
