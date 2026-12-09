package com.engineeringwithspringboot.temporal.delivery;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class PollCarrierTest extends DeliveryContractTest {

    @Override
    String strategy() {
        return "poll-carrier";
    }
}
