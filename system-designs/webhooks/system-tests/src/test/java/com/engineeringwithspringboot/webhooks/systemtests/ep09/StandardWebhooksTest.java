package com.engineeringwithspringboot.webhooks.systemtests.ep09;

/** ✅ Standard Webhooks: the id and the timestamp are signed with the body. */
class StandardWebhooksTest extends SigningContract {

    @Override
    protected String signing() {
        return "standard-webhooks";
    }
}
