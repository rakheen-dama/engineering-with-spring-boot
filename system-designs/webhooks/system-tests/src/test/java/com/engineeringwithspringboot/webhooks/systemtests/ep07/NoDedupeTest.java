package com.engineeringwithspringboot.webhooks.systemtests.ep07;

import org.junit.jupiter.api.Tag;

/** ❌ The receiver processes every delivery it gets: a redelivered payment is booked twice. */
@Tag("known-broken")
class NoDedupeTest extends DuplicateContract {

    @Override
    protected String dedupe() {
        return "none";
    }
}
