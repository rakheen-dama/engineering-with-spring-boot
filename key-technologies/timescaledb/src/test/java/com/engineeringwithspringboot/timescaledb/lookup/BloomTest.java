package com.engineeringwithspringboot.timescaledb.lookup;

class BloomTest extends LookupContractTest {

    @Override
    protected String strategy() {
        return "bloom";
    }
}
