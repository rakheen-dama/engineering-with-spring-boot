package com.engineeringwithspringboot.dynamodb.messages;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class TimestampKeyTest extends ChatMessagesContractTest {

    @Override
    protected String strategy() {
        return "timestamp-key";
    }
}
