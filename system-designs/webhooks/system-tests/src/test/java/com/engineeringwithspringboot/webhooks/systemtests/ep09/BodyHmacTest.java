package com.engineeringwithspringboot.webhooks.systemtests.ep09;

import org.junit.jupiter.api.Tag;

/** ❌ An HMAC of the body alone: the id and the time can be replayed or changed. */
@Tag("known-broken")
class BodyHmacTest extends SigningContract {

    @Override
    protected String signing() {
        return "body-hmac";
    }
}
