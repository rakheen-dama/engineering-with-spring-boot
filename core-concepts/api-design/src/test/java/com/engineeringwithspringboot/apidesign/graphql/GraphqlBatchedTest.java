package com.engineeringwithspringboot.apidesign.graphql;

class GraphqlBatchedTest extends NPlusOneContractTest {

    @Override
    protected String strategy() {
        return "graphql-batched";
    }
}
