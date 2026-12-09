package com.engineeringwithspringboot.kafka.rebuild;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class DeleteRetentionTest extends RebuildContractTest {

    @Override
    protected String strategy() {
        return "delete-retention";
    }
}
