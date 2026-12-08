package com.engineeringwithspringboot.realtimeupdates.resume;

/** Episode 4: Last-Event-ID = the last seq received; the server replays from there. */
class SseResumeTest extends ResumeContractTest {

    @Override
    protected String strategy() {
        return "sse";
    }
}
