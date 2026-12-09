package com.engineeringwithspringboot.timescaledb.lookup;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NoBloomTest extends LookupContractTest {

    @Override
    protected String strategy() {
        return "no-bloom";
    }
}
