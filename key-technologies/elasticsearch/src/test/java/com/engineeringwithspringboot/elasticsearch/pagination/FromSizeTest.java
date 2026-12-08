package com.engineeringwithspringboot.elasticsearch.pagination;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class FromSizeTest extends PagerContractTest {

    @Override
    protected String strategy() {
        return "from-size";
    }
}
