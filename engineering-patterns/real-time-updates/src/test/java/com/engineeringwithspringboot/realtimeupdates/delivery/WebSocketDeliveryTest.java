package com.engineeringwithspringboot.realtimeupdates.delivery;

/** Episode 5: a WebSocket per client, with heartbeats. */
class WebSocketDeliveryTest extends DeliveryContractTest {

    @Override
    protected String strategy() {
        return "websocket";
    }
}
