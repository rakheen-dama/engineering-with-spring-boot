package com.engineeringwithspringboot.scalingwrites.writecost;

/** Episode 4b: async commit changes when the WAL is flushed, not how much is written. */
class AsyncCommitWriteCostTest extends WriteCostContractTest {

    @Override
    protected String strategyKey() {
        return "async-commit";
    }
}
