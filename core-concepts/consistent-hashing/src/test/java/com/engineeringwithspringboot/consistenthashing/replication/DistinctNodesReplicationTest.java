package com.engineeringwithspringboot.consistenthashing.replication;

class DistinctNodesReplicationTest extends ReplicationContractTest {

    @Override
    String strategy() {
        return "distinct-nodes";
    }
}
