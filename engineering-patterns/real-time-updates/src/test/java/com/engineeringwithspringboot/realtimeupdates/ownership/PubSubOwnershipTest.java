package com.engineeringwithspringboot.realtimeupdates.ownership;

import org.junit.jupiter.api.Tag;

/** Episode 7: pub/sub spreads a room's clients over every instance, so each instance's presence is a fraction of the room. Expected to FAIL. */
@Tag("known-broken")
class PubSubOwnershipTest extends OwnershipContractTest {

    @Override
    protected String fanout() {
        return "pubsub";
    }
}
