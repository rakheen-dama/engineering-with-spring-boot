package com.engineeringwithspringboot.kafka.batching;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SendEachTest extends BatchingContractTest {

    @Override
    protected String strategy() {
        return "send-each";
    }
}
