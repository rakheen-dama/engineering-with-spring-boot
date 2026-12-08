package com.engineeringwithspringboot.elasticsearch.refresh;

class GetByIdTest extends FreshWritesContractTest {

    @Override
    protected String strategy() {
        return "get-by-id";
    }
}
