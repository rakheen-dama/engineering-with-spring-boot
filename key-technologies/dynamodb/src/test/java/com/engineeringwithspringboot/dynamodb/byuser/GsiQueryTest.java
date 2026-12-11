package com.engineeringwithspringboot.dynamodb.byuser;

class GsiQueryTest extends SentMessagesContractTest {

    @Override
    protected String strategy() {
        return "gsi-query";
    }
}
