package com.engineeringwithspringboot.realtimeupdates.latency;

/** Episode 3: answers as soon as a message commits, and a waiting client costs no reads. */
class LongPollLatencyTest extends LatencyContractTest {

    @Override
    protected String strategy() {
        return "long-poll";
    }
}
