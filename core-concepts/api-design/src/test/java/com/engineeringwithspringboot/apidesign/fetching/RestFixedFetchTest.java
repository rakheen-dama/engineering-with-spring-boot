package com.engineeringwithspringboot.apidesign.fetching;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RestFixedFetchTest extends FetchContractTest {

    @Override
    protected String strategy() {
        return "rest-fixed";
    }
}
