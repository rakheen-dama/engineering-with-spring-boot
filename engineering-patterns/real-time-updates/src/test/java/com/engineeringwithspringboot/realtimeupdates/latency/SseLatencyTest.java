package com.engineeringwithspringboot.realtimeupdates.latency;

/** Episode 4: one long response, one event per message. */
class SseLatencyTest extends LatencyContractTest {

    @Override
    protected String strategy() {
        return "sse";
    }
}
