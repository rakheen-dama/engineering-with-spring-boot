package com.engineeringwithspringboot.postgres.replication;

import com.engineeringwithspringboot.postgres.Replica;
import org.springframework.jdbc.core.simple.JdbcClient;

class LsnCheckTest extends ProfileReadsContractTest {

    @Override
    protected ProfileReads strategy(PrimaryWrites writes, JdbcClient primary, Replica replica) {
        return new LsnCheck(writes, primary, replica);
    }
}
