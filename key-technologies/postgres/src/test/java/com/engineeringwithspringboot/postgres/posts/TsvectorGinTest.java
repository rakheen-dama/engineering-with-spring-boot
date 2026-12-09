package com.engineeringwithspringboot.postgres.posts;

class TsvectorGinTest extends PostSearchContractTest {

    @Override
    protected String strategy() {
        return "tsvector-gin";
    }
}
