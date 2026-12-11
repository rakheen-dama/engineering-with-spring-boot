package com.engineeringwithspringboot.consistenthashing.replication;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class NextPointsReplicationTest extends ReplicationContractTest {

    @Override
    String strategy() {
        return "next-points";
    }
}
