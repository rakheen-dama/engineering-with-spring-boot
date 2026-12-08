package com.engineeringwithspringboot.elasticsearch.concurrency;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class BlindPutTest extends StockContractTest {

    @Override
    protected String strategy() {
        return "blind-put";
    }
}
