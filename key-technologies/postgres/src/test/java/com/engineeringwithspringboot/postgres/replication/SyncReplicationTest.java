package com.engineeringwithspringboot.postgres.replication;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

class SyncReplicationTest extends LedgerContractTest {

    @Override
    protected Ledger strategy(JdbcClient primary, PlatformTransactionManager transactions) {
        return new SyncReplication(primary, transactions);
    }
}
