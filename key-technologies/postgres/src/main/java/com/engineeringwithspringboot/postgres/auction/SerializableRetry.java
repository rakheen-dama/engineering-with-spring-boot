package com.engineeringwithspringboot.postgres.auction;

import com.engineeringwithspringboot.postgres.db.SqlStates;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The read-check-write code, unchanged, at SERIALIZABLE. Postgres tracks what each transaction read; when
 * two of them could not have run one after the other, it aborts one with SQLSTATE 40001. The app must run
 * the whole transaction again.
 */
@Component("serializable-retry")
class SerializableRetry implements Bidding {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    SerializableRetry(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_SERIALIZABLE);
    }

    @Override
    public Outcome bid(long auctionId, long userId, long amount) {
        for (int attempt = 1; ; attempt++) {
            try {
                int attempts = attempt;
                return tx.execute(_ -> {
                    long max = jdbc.sql("SELECT max_bid FROM auctions WHERE id = ?").param(auctionId).query(Long.class).single();
                    if (amount <= max) return new Outcome(false, attempts);

                    jdbc.sql("INSERT INTO bids (auction_id, user_id, amount, outbid) VALUES (?, ?, ?, ?)")
                            .params(auctionId, userId, amount, max).update();
                    jdbc.sql("UPDATE auctions SET max_bid = ? WHERE id = ?").params(amount, auctionId).update();
                    return new Outcome(true, attempts);
                });
            } catch (DataAccessException e) {
                if (!SqlStates.SERIALIZATION_FAILURE.equals(SqlStates.of(e))) throw e;
            }
        }
    }
}
