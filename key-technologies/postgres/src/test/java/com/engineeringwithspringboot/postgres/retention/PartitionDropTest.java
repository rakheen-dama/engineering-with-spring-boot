package com.engineeringwithspringboot.postgres.retention;

class PartitionDropTest extends RetentionContractTest {

    @Override
    protected String strategy() {
        return "partition-drop";
    }
}
