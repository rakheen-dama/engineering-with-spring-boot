package com.engineeringwithspringboot.webhooks.systemtests.ep03;

import org.junit.jupiter.api.Tag;

/** ❌ A call to subscription-service for every event: when it is down, nothing is delivered. */
@Tag("known-broken")
class SyncLookupTest extends SubscriptionLookupContract {

    @Override
    protected String lookup() {
        return "sync-lookup";
    }
}
