package com.engineeringwithspringboot.cassandra.jobs;

class CursorTest extends JobQueueContractTest {

    @Override
    protected String strategy() {
        return "cursor";
    }
}
