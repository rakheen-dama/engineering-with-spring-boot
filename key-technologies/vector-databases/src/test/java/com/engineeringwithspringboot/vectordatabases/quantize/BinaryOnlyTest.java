package com.engineeringwithspringboot.vectordatabases.quantize;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class BinaryOnlyTest extends QuantizeContractTest {

    @Override
    protected String strategy() {
        return "binary-only";
    }
}
