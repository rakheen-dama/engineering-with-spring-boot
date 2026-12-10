package com.engineeringwithspringboot.apidesign.fetching;

class GraphqlFetchTest extends FetchContractTest {

    @Override
    protected String strategy() {
        return "graphql";
    }
}
