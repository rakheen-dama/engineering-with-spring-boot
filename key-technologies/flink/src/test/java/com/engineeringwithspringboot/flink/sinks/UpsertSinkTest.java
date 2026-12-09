package com.engineeringwithspringboot.flink.sinks;

class UpsertSinkTest extends PostgresReplayContractTest {

    @Override
    protected String strategy() {
        return "upsert-sink";
    }
}
