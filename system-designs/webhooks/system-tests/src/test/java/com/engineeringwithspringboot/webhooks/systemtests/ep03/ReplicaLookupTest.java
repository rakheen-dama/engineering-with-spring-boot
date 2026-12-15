package com.engineeringwithspringboot.webhooks.systemtests.ep03;

/** ✅ delivery-service's own copy, fed by the endpoint-change topic. */
class ReplicaLookupTest extends SubscriptionLookupContract {

    @Override
    protected String lookup() {
        return "replica";
    }
}
