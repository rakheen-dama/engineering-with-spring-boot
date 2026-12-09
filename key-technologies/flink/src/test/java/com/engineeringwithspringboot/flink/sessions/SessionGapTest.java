package com.engineeringwithspringboot.flink.sessions;

class SessionGapTest extends SessionContractTest {

    @Override
    protected String strategy() {
        return "session-gap";
    }
}
