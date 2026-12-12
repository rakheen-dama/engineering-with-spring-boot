package com.engineeringwithspringboot.cassandra.consistency;

class ReadQuorumTest extends ReadRepairContractTest {

    @Override
    protected String strategy() {
        return "read-quorum";
    }
}
