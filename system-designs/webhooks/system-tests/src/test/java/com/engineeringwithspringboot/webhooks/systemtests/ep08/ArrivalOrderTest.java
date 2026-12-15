package com.engineeringwithspringboot.webhooks.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/** ❌ The last webhook to arrive wins, even when it carries older news. */
@Tag("known-broken")
class ArrivalOrderTest extends OrderingContract {

    @Override
    protected String apply() {
        return "arrival-order";
    }
}
