package com.engineeringwithspringboot.postgres.auction;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Optimistic: no lock while deciding. Read the maximum and the row's version; write only if the version is
 * still the one read ({@code WHERE version = ?}). Zero rows updated means another bid got in first: roll back
 * this bid and try again. Contention module episode 5 compares this with locking under load.
 */
@Component("occ-version")
class OccVersion implements Bidding {

    private record Auction(long maxBid, long version) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    OccVersion(JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
    }

    @Override
    public Outcome bid(long auctionId, long userId, long amount) {
        for (int attempt = 1; ; attempt++) {
            int attempts = attempt;
            var outcome = tx.execute(status -> {
                var auction = jdbc.sql("SELECT max_bid, version FROM auctions WHERE id = ?").param(auctionId)
                        .query(Auction.class).single();
                if (amount <= auction.maxBid()) return new Outcome(false, attempts);

                jdbc.sql("INSERT INTO bids (auction_id, user_id, amount, outbid) VALUES (?, ?, ?, ?)")
                        .params(auctionId, userId, amount, auction.maxBid()).update();
                int updated = jdbc.sql("UPDATE auctions SET max_bid = ?, version = version + 1 WHERE id = ? AND version = ?")
                        .params(amount, auctionId, auction.version()).update();
                if (updated == 1) return new Outcome(true, attempts);

                status.setRollbackOnly(); // someone else changed the auction since we read it
                return null;
            });
            if (outcome != null) return outcome;
        }
    }
}
