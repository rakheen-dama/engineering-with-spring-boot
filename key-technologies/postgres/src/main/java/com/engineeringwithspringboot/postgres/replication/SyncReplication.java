package com.engineeringwithspringboot.postgres.replication;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code synchronous_commit = on}, with the primary's {@code synchronous_standby_names = 'replica1'}: COMMIT
 * returns only once the standby has flushed the WAL too. With the standby cut off, COMMIT waits (pg_stat_activity
 * shows {@code wait_event = SyncRep}) and the client is told nothing. What it was told, both servers have.
 * Postgres lets each transaction choose: this setting is per transaction, the standby list is per server.
 */
@Component("sync")
class SyncReplication implements Ledger {

    private final JdbcClient primary;
    private final TransactionTemplate tx;

    SyncReplication(JdbcClient primary, PlatformTransactionManager transactions) {
        this.primary = primary;
        this.tx = new TransactionTemplate(transactions);
    }

    @Override
    public long record(long amountCents) {
        return tx.execute(_ -> {
            primary.sql("SET LOCAL synchronous_commit = on").update();
            return primary.sql("INSERT INTO payments (amount_cents) VALUES (?) RETURNING id")
                    .param(amountCents).query(Long.class).single();
        });
    }
}
