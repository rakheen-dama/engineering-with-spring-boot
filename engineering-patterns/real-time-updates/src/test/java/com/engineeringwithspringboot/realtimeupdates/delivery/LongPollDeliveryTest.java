package com.engineeringwithspringboot.realtimeupdates.delivery;

/** Episode 3: long polling asks with the same cursor, so it delivers everything too. */
class LongPollDeliveryTest extends DeliveryContractTest {

    @Override
    protected String strategy() {
        return "long-poll";
    }
}
