package com.engineeringwithspringboot.elasticsearch.mapping;

class ExplicitMappingTest extends ListingMappingContractTest {

    @Override
    protected String strategy() {
        return "explicit";
    }
}
