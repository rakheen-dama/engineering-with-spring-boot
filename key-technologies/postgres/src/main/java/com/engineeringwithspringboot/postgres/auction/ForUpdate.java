package com.engineeringwithspringboot.postgres.auction;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code SELECT ... FOR UPDATE} locks the auction row until COMMIT. A second bidder's SELECT FOR UPDATE waits
 * for it (pg_locks shows the wait), then reads the new maximum. Check and write are one step.
 */
@Component("for-update")
class ForUpdate implements Bidding {

    private final JdbcClient jdbc;

    ForUpdate(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public Outcome bid(long auctionId, long userId, long amount) {
        long max = jdbc.sql("SELECT max_bid FROM auctions WHERE id = ? FOR UPDATE").param(auctionId).query(Long.class).single();
        if (amount <= max) return new Outcome(false, 1);

        jdbc.sql("INSERT INTO bids (auction_id, user_id, amount, outbid) VALUES (?, ?, ?, ?)")
                .params(auctionId, userId, amount, max).update();
        jdbc.sql("UPDATE auctions SET max_bid = ? WHERE id = ?").params(amount, auctionId).update();
        return new Outcome(true, 1);
    }
}
