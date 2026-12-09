package com.engineeringwithspringboot.timescaledb.retention;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DeleteRowsTest extends RetentionContractTest {

    @Override
    protected String strategy() {
        return "delete-rows";
    }
}
