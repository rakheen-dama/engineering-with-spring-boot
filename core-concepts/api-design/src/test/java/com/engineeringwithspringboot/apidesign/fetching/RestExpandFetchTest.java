package com.engineeringwithspringboot.apidesign.fetching;

class RestExpandFetchTest extends FetchContractTest {

    @Override
    protected String strategy() {
        return "rest-expand";
    }
}
