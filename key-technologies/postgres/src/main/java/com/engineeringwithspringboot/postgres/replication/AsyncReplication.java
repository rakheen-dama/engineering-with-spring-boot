package com.engineeringwithspringboot.postgres.replication;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ❌ {@code synchronous_commit = local}: COMMIT returns once the primary's own WAL is on disk. The standby
 * receives it a moment later, or, if it is cut off, not at all. Promote that standby, and payments the client
 * was told about are gone.
 */
@Component("async")
class AsyncReplication implements Ledger {

    private final JdbcClient primary;
    private final TransactionTemplate tx;

    AsyncReplication(JdbcClient primary, PlatformTransactionManager transactions) {
        this.primary = primary;
        this.tx = new TransactionTemplate(transactions);
    }

    @Override
    public long record(long amountCents) {
        return tx.execute(_ -> {
            primary.sql("SET LOCAL synchronous_commit = local").update();
            return primary.sql("INSERT INTO payments (amount_cents) VALUES (?) RETURNING id")
                    .param(amountCents).query(Long.class).single();
        });
    }
}
