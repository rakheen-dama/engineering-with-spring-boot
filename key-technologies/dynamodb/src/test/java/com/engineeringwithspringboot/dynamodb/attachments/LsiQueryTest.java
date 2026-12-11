package com.engineeringwithspringboot.dynamodb.attachments;

class LsiQueryTest extends MostAttachedContractTest {

    @Override
    protected String strategy() {
        return "lsi";
    }
}
