package com.engineeringwithspringboot.elasticsearch.mapping;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DynamicMappingTest extends ListingMappingContractTest {

    @Override
    protected String strategy() {
        return "dynamic";
    }
}
