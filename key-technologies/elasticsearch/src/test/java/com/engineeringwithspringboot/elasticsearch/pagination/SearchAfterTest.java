package com.engineeringwithspringboot.elasticsearch.pagination;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SearchAfterTest extends PagerContractTest {

    @Override
    protected String strategy() {
        return "search-after";
    }
}
