package com.engineeringwithspringboot.realtimeupdates.latency;

/** Episode 5: a WebSocket per client, with heartbeats. */
class WebSocketLatencyTest extends LatencyContractTest {

    @Override
    protected String strategy() {
        return "websocket";
    }
}
