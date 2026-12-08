package com.engineeringwithspringboot.elasticsearch.refresh;

class WaitForRefreshTest extends FreshWritesContractTest {

    @Override
    protected String strategy() {
        return "wait-for";
    }
}
