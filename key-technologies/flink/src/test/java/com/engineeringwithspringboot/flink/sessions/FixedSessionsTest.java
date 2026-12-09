package com.engineeringwithspringboot.flink.sessions;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class FixedSessionsTest extends SessionContractTest {

    @Override
    protected String strategy() {
        return "fixed-sessions";
    }
}
