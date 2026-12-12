package com.engineeringwithspringboot.cassandra.messages;

class TimeuuidKeyTest extends ChatMessagesContractTest {

    @Override
    protected String strategy() {
        return "timeuuid-key";
    }
}
