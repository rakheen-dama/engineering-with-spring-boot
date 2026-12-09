package com.engineeringwithspringboot.postgres.replication;

import com.engineeringwithspringboot.postgres.Replica;
import org.junit.jupiter.api.Tag;
import org.springframework.jdbc.core.simple.JdbcClient;

@Tag("known-broken")
class ReplicaReadsTest extends ProfileReadsContractTest {

    @Override
    protected ProfileReads strategy(PrimaryWrites writes, JdbcClient primary, Replica replica) {
        return new ReplicaReads(writes, replica);
    }
}
