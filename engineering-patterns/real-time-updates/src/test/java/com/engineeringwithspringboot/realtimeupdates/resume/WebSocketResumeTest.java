package com.engineeringwithspringboot.realtimeupdates.resume;

/** Episode 5: a WebSocket per client, with heartbeats. */
class WebSocketResumeTest extends ResumeContractTest {

    @Override
    protected String strategy() {
        return "websocket";
    }
}
