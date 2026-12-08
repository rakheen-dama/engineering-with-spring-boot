package com.engineeringwithspringboot.elasticsearch.refresh;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SearchAfterWriteTest extends FreshWritesContractTest {

    @Override
    protected String strategy() {
        return "search-after-write";
    }
}
