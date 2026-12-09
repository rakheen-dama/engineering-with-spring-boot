package com.engineeringwithspringboot.postgres.replication;

import org.junit.jupiter.api.Tag;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

@Tag("known-broken")
class AsyncReplicationTest extends LedgerContractTest {

    @Override
    protected Ledger strategy(JdbcClient primary, PlatformTransactionManager transactions) {
        return new AsyncReplication(primary, transactions);
    }
}
