package com.engineeringwithspringboot.realtimeupdates.delivery;

/** Episode 4: one long response, one event per message. */
class SseDeliveryTest extends DeliveryContractTest {

    @Override
    protected String strategy() {
        return "sse";
    }
}
