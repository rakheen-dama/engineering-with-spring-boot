package com.engineeringwithspringboot.vectordatabases.models;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class InPlaceTest extends ModelMigrationContractTest {

    @Override
    protected String strategy() {
        return "in-place";
    }
}
