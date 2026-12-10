package com.engineeringwithspringboot.vectordatabases.models;

class VersionedTest extends ModelMigrationContractTest {

    @Override
    protected String strategy() {
        return "versioned";
    }
}
