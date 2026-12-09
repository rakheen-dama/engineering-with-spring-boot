package com.engineeringwithspringboot.postgres.retention;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DeleteRetentionTest extends RetentionContractTest {

    @Override
    protected String strategy() {
        return "delete-retention";
    }
}
