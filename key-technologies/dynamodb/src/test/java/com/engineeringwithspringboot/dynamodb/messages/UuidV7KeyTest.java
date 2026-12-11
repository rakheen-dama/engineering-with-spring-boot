package com.engineeringwithspringboot.dynamodb.messages;

class UuidV7KeyTest extends ChatMessagesContractTest {

    @Override
    protected String strategy() {
        return "uuidv7-key";
    }
}
