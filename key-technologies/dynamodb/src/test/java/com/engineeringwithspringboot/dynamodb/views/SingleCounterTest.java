package com.engineeringwithspringboot.dynamodb.views;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SingleCounterTest extends ViewCounterContractTest {

    @Override
    protected String strategy() {
        return "single-counter";
    }
}
