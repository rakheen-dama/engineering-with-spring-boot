package com.engineeringwithspringboot.webhooks.systemtests.ep10;

import org.junit.jupiter.api.Tag;

/** ❌ The URL is checked once, as text, when it is registered. */
@Tag("known-broken")
class RegistrationCheckTest extends EgressContract {

    @Override
    protected String egress() {
        return "registration-check";
    }
}
