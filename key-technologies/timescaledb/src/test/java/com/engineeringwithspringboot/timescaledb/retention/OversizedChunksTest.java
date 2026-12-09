package com.engineeringwithspringboot.timescaledb.retention;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class OversizedChunksTest extends RetentionContractTest {

    @Override
    protected String strategy() {
        return "oversized-chunks";
    }
}
