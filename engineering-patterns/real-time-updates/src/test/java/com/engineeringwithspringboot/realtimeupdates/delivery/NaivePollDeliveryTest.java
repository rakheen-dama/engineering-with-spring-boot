package com.engineeringwithspringboot.realtimeupdates.delivery;

import org.junit.jupiter.api.Tag;

/** Episode 1: an id cursor skips a message that commits after a higher id. Expected to FAIL. */
@Tag("known-broken")
class NaivePollDeliveryTest extends DeliveryContractTest {

    @Override
    protected String strategy() {
        return "poll-naive";
    }
}
