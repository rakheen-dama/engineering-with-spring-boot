package com.engineeringwithspringboot.cassandra.messages;

import org.junit.jupiter.api.Tag;

/** Episode 1 ❌: 50 messages in one millisecond share one primary key; 49 are overwritten without an error. */
@Tag("known-broken")
class TimestampKeyTest extends ChatMessagesContractTest {

    @Override
    protected String strategy() {
        return "timestamp-key";
    }
}
